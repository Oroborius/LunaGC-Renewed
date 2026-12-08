package emu.grasscutter.game.player;

import static emu.grasscutter.config.Configuration.GAME_OPTIONS;

import dev.morphia.annotations.*;
import emu.grasscutter.*;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigLevelEntity;
import emu.grasscutter.data.binout.config.fields.ConfigAbilityData;
import emu.grasscutter.data.excels.avatar.AvatarSkillDepotData;
import emu.grasscutter.data.excels.world.WorldAreaData;
import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.props.*;
import emu.grasscutter.game.world.*;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.*;
import emu.grasscutter.net.proto.EnterTypeOuterClass.EnterType;
import emu.grasscutter.net.proto.MotionStateOuterClass.MotionState;
import emu.grasscutter.net.proto.PlayerDieTypeOuterClass.PlayerDieType;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.GrantReasonOuterClass.GrantReason;
import emu.grasscutter.server.event.entity.EntityCreationEvent;
import emu.grasscutter.server.event.player.*;
import emu.grasscutter.server.packet.send.*;
import emu.grasscutter.utils.Utils;
import it.unimi.dsi.fastutil.ints.*;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.*;
import java.util.stream.Stream;
import lombok.*;

@Entity
public final class TeamManager extends BasePlayerDataManager {
    // Set when a full party wipe was reported to quests; cleared once anyone is up again.
    @lombok.Getter @lombok.Setter private transient boolean teamWipeReported;

    @Transient private final List<EntityAvatar> avatars;
    @Transient @Getter private final Set<EntityBaseGadget> gadgets;
    @Transient @Getter private final IntSet teamResonances;
    @Transient @Getter private final IntSet teamResonancesConfig;
    @Transient private Set<Avatar> resonanceStatAvatars = Set.of();
    @Transient @Getter @Setter private Set<String> teamAbilityEmbryos;

    @Getter private LinkedHashMap<Integer, TeamInfo> teams;
    private int currentTeamIndex;
    @Getter @Setter private int currentCharacterIndex;
    @Transient @Getter @Setter private TeamInfo mpTeam;
    @Transient @Getter @Setter private EntityTeam entity;

    @Transient private int useTemporarilyTeamIndex = -1;
    @Transient private List<TeamInfo> temporaryTeam;
    /** Party forced by a quest (QUEST_EXEC_LOCK_AVATAR_TEAM): the main character only. */
    @Transient private TeamInfo questLockedTeam;
    @Transient @Getter @Setter private boolean usingTrialTeam;
    @Transient @Getter @Setter private TeamInfo trialAvatarTeam;

    @Transient @Getter @Setter private Map<Integer, Avatar> trialAvatars;

    @Transient @Getter @Setter
    private int previousIndex = -1;

	private static final int REL6_MAX_CONFIGURABLE_TEAMS = 20;
	private static final int FIRST_BACKUP_TEAM_ID = GameConstants.DEFAULT_TEAMS + 1;

    public TeamManager() {
        this.mpTeam = new TeamInfo();
        this.avatars = Collections.synchronizedList(new ArrayList<>());
        this.gadgets = new HashSet<>();
        this.teamResonances = new IntOpenHashSet();
        this.teamResonancesConfig = new IntOpenHashSet();
        this.teamAbilityEmbryos = new HashSet<>();
        this.trialAvatars = new HashMap<>();
        this.trialAvatarTeam = new TeamInfo();
    }

    public TeamManager(Player player) {
        this();
        this.setPlayer(player);

        this.teams = new LinkedHashMap<>();
        this.currentTeamIndex = 1;
        for (int i = 1; i <= GameConstants.DEFAULT_TEAMS; i++) {
            this.teams.put(i, new TeamInfo());
        }
    }

public AbilityControlBlockOuterClass.AbilityControlBlock getAbilityControlBlock() {
        AbilityControlBlockOuterClass.AbilityControlBlock.Builder abilityControlBlock =
            AbilityControlBlockOuterClass.AbilityControlBlock.newBuilder();
        int embryoId = 0;

        if (Arrays.stream(GameConstants.DEFAULT_TEAM_ABILITY_STRINGS).count() > 0) {
            boolean inNatlan = isInNatlan();
            List<String> teamAbilties =
                Arrays.stream(GameConstants.DEFAULT_TEAM_ABILITY_STRINGS).toList();
            for (String skill : teamAbilties) {
                if ("DynamicAbility_Phlogiston".equals(skill) && !inNatlan) continue;
                AbilityEmbryoOuterClass.AbilityEmbryo emb =
                    AbilityEmbryoOuterClass.AbilityEmbryo.newBuilder()
                        .setAbilityId(++embryoId)
                        .setAbilityNameHash(Utils.abilityHash(skill))
                        .setAbilityOverrideNameHash(GameConstants.DEFAULT_ABILITY_NAME)
                        .build();
                abilityControlBlock.addAbilityEmbryoList(emb);
            }
        }

        var scene = player.getScene();
        if (scene != null) {
            String configName = scene.getSceneData().getLevelEntityConfig();
            if (configName != null && !configName.isEmpty()) {
                ConfigLevelEntity levelConfig = GameData.getConfigLevelEntityDataMap().get(configName);
                if (levelConfig != null && levelConfig.getTeamAbilities() != null) {
                    for (ConfigAbilityData ability : levelConfig.getTeamAbilities()) {
                        String skill = ability.getAbilityName();
                        if (skill == null || skill.isEmpty()) {
                            Grasscutter.getLogger().warn("{} 中存在空能力名称", configName);
                            continue;
                        }
                        AbilityEmbryoOuterClass.AbilityEmbryo emb =
                            AbilityEmbryoOuterClass.AbilityEmbryo.newBuilder()
                                .setAbilityId(++embryoId)
                                .setAbilityNameHash(Utils.abilityHash(skill))
                                .setAbilityOverrideNameHash(GameConstants.DEFAULT_ABILITY_NAME)
                                .build();
                        abilityControlBlock.addAbilityEmbryoList(emb);
                    }
                }
            }
        }

        return abilityControlBlock.build();
    }

    public boolean isInNatlan() {
        WorldAreaData worldAreaData = WorldAreaData.getByAreaId(player.getAreaId(), player.getAreaType());
        return worldAreaData != null && worldAreaData.getElementType() == ElementType.Fire;
    }

    public World getWorld() {
        return this.getPlayer().getWorld();
    }

    public int getTeamId(TeamInfo team) {
        if (team == null || this.teams == null || this.teams.isEmpty()) {
			return -1;
		}

		for (Map.Entry<Integer, TeamInfo> entry : this.teams.entrySet()) {
			TeamInfo teamInfo = entry.getValue();

			if (teamInfo != null && teamInfo.equals(team)) {
				return entry.getKey();
			}
		}

		return -1;
	}

    public int getCurrentTeamId() {

        return currentTeamIndex;
    }

    private void setCurrentTeamId(int currentTeamIndex) {
        this.currentTeamIndex = currentTeamIndex;
    }

    public long getCurrentCharacterGuid() {
        var currentAvatarEntity = this.getCurrentAvatarEntity();
        if (currentAvatarEntity == null){

            Avatar mainCharacter = new Avatar(this.getPlayer().getMainCharacterId());
            return mainCharacter.getGuid();
        }

        return currentAvatarEntity.getAvatar().getGuid();
    }

    public TeamInfo getCurrentTeamInfo() {
        // The index and the list are both transient and set by different packets - the abyss picks
        // teams in TowerTeamSelectReq and uses one in TowerEnterLevelReq - so a client that enters
        // without selecting first, or that restarts a floor, can leave the index set with no list
        // behind it. Falling through to the normal team is the right answer there; dereferencing is
        // not.
        if (temporaryTeam != null
                && useTemporarilyTeamIndex >= 0
                && useTemporarilyTeamIndex < temporaryTeam.size()) {
            return temporaryTeam.get(useTemporarilyTeamIndex);
        }
        if (this.getPlayer().isInMultiplayer()) {
            return this.getMpTeam();
        }
        if (this.questLockedTeam != null) {
            return this.questLockedTeam;
        }
        return this.getTeams().get(this.currentTeamIndex);
    }

    public boolean isQuestTeamLocked() {
        return this.questLockedTeam != null;
    }

    /**
     * Drops avatar ids the player does not own from every saved team. A trial avatar left in a saved
     * team (e.g. logging out inside a trial dungeon) has no owned avatar to build an entity from.
     * Ported from AstaPS (MeChen618/AstaPS, GPL-3.0), commit 290b6c05
     *
     * @return whether anything was removed.
     */
    public boolean removeUnownedAvatarsFromTeams() {
        var avatars = this.getPlayer().getAvatars();
        boolean changed = false;
        for (TeamInfo team : this.getTeams().values()) {
            changed |= team.getAvatars().removeIf(id -> avatars.getAvatarById(id) == null);
            if (team.getAvatars().isEmpty() && team == this.getTeams().get(this.currentTeamIndex)) {
                var main = avatars.getAvatarById(this.getPlayer().getMainCharacterId());
                if (main != null) team.getAvatars().add(main.getAvatarId());
            }
        }
        return changed;
    }

    /**
     * Quest lock: the party becomes the main character alone until unlocked. The saved teams are
     * untouched, so unlocking (or a relog, which re-runs the quest step) restores them.
     */
    public synchronized boolean lockToMainCharacter() {
        if (this.questLockedTeam != null) return true;
        var player = this.getPlayer();
        int mainId = player.getMainCharacterId();
        if (player.getAvatars().getAvatarById(mainId) == null) return false;

        var avatars = new ArrayList<Integer>();
        avatars.add(mainId);
        this.questLockedTeam = new TeamInfo(avatars);
        this.applyQuestTeamChange();
        return true;
    }

    public synchronized boolean unlockQuestTeam() {
        if (this.questLockedTeam == null) return false;
        this.questLockedTeam = null;
        this.applyQuestTeamChange();
        return true;
    }

    private void applyQuestTeamChange() {
        // Before the login packets the team is built later by onPlayerLogin.
        if (!this.getPlayer().hasSentLoginPackets() || this.getPlayer().getScene() == null) return;
        if (this.isUsingTrialTeam()) return;
        this.updateTeamEntities(null);
        this.getPlayer().sendPacket(new PacketAvatarTeamAllDataNotify(this.getPlayer()));
        this.getPlayer().sendPacket(new PacketAvatarTeamUpdateNotify(this.getPlayer()));
    }

    public TeamInfo getCurrentSinglePlayerTeamInfo() {
        return this.getTeams().get(this.currentTeamIndex);
    }

    public List<EntityAvatar> getActiveTeam() {
        return avatars;
    }

    public List<EntityAvatar> getActiveTeam(boolean fix) {
        if (!fix) return this.getActiveTeam();

        var avatars = this.getActiveTeam();
        var avatarIds = new HashSet<Long>();
        for (var entityAvatar : new ArrayList<>(avatars)) {
            if (avatarIds.contains(entityAvatar.getAvatar().getGuid())) {
                avatars.remove(entityAvatar);
            } else {
                avatarIds.add(entityAvatar.getAvatar().getGuid());
            }
        }

        return avatars;
    }

    public EntityAvatar getCurrentAvatarEntity() {

        if (this.getActiveTeam().isEmpty()) {

            this.currentCharacterIndex = 0;
            // Ported from AstaPS (MeChen618/AstaPS, GPL-3.0), commit 44647a51
            // An empty team gets the player's own main character; a fresh unowned Avatar has no
            // entity, which used to leave a null in the team.
            var mainCharacter = this.player.getAvatars().getAvatarById(this.player.getMainCharacterId());
            var scene = this.player.getScene();
            if (mainCharacter == null || scene == null) return null;
            var entity =
                    EntityCreationEvent.call(
                            EntityAvatar.class,
                            new Class<?>[] {Scene.class, Avatar.class},
                            new Object[] {scene, mainCharacter});
            if (entity != null) this.avatars.add(entity);
            return entity;
        }

        if (this.currentCharacterIndex >= this.getActiveTeam().size()) {
            this.currentCharacterIndex = 0;
        }

        EntityAvatar currentCharacter;

        try {
            currentCharacter = this.getActiveTeam().get(this.currentCharacterIndex);
        } catch (Exception e) {
            currentCharacter = this.getActiveTeam().get(0);
        }

        return currentCharacter;
    }

    public boolean isSpawned() {
        return this.getPlayer().getScene() != null
            && this.getPlayer()
            .getScene()
            .getEntities()
            .containsKey(this.getCurrentAvatarEntity().getId());
    }

    public int getMaxTeamSize() {
        if (this.getPlayer().isInMultiplayer()) {
            if (GAME_OPTIONS.questing.fullTeams && this.getPlayer().getQuestManager().isCoopQuesting()) {
                return GAME_OPTIONS.avatarLimits.singlePlayerTeam;
            }
            int max = GAME_OPTIONS.avatarLimits.multiplayerTeam;
            if (this.getPlayer().getWorld().getHost() == this.getPlayer()) {
                return Math.max(1, (int) Math.ceil(max / (double) this.getWorld().getPlayerCount()));
            }
            return Math.max(1, (int) Math.floor(max / (double) this.getWorld().getPlayerCount()));
        }

        return GAME_OPTIONS.avatarLimits.singlePlayerTeam;
    }

    public boolean canAddAvatarsToTeam(TeamInfo team, int avatars) {
        return team.size() + avatars <= this.getMaxTeamSize();
    }

    public boolean canAddAvatarToTeam(TeamInfo team) {
        return this.canAddAvatarsToTeam(team, 1);
    }

    public boolean canAddAvatarsToCurrentTeam(int avatars) {
        if (this.useTemporarilyTeamIndex != -1) {
            return false;
        }
        return this.canAddAvatarsToTeam(this.getCurrentTeamInfo(), avatars);
    }

    public boolean canAddAvatarToCurrentTeam() {
        return this.canAddAvatarsToCurrentTeam(1);
    }

    public boolean addAvatarsToTeam(TeamInfo team, Collection<Avatar> avatars) {
        if (!this.canAddAvatarsToTeam(team, avatars.size())) {
            return false;
        }

        team.getAvatars().addAll(avatars.stream().map(a -> a.getAvatarId()).toList());

        if (this.getPlayer().isInMultiplayer()) {
            if (team.equals(this.getMpTeam())) {

                this.updateTeamEntities(new PacketChangeMpTeamAvatarRsp(this.getPlayer(), team));
            }
        } else {

            this.getPlayer().sendPacket(new PacketAvatarTeamUpdateNotify(this.getPlayer()));

            int teamId = this.getTeamId(team);
            if (teamId != -1) {

                if (teamId == this.getCurrentTeamId()) {
                    this.updateTeamEntities(new PacketSetUpAvatarTeamRsp(this.getPlayer(), teamId, team));
                } else {
                    this.getPlayer().sendPacket(new PacketSetUpAvatarTeamRsp(this.getPlayer(), teamId, team));
                }
            }
        }

        return true;
    }

    public boolean addAvatarToTeam(TeamInfo team, Avatar avatar) {
        return this.addAvatarsToTeam(team, Collections.singleton(avatar));
    }

    public boolean addAvatarsToCurrentTeam(Collection<Avatar> avatars) {
        if (this.useTemporarilyTeamIndex != -1) {
            return false;
        }
        return this.addAvatarsToTeam(this.getCurrentTeamInfo(), avatars);
    }

    public boolean addAvatarToCurrentTeam(Avatar avatar) {
        return this.addAvatarsToCurrentTeam(Collections.singleton(avatar));
    }

    private void updateTeamResonances() {
        this.getTeamResonances().clear();
        this.getTeamResonancesConfig().clear();

        if (this.avatars.size() < 4) return;

        var elementCounts = new Object2IntOpenHashMap<ElementType>();
        this.getActiveTeam().stream()
            .map(EntityAvatar::getAvatar)
            .filter(Objects::nonNull)
            .map(Avatar::getSkillDepot)
            .filter(Objects::nonNull)
            .map(AvatarSkillDepotData::getElementType)
            .filter(Objects::nonNull)
            .forEach(elementType -> elementCounts.addTo(elementType, 1));

        elementCounts.object2IntEntrySet().stream()
            .filter(e -> e.getIntValue() >= 2)
            .map(e -> e.getKey())
            .filter(elementType -> elementType.getTeamResonanceId() != 0)
            .forEach(
                elementType -> {
                    this.teamResonances.add(elementType.getTeamResonanceId());
                    this.teamResonancesConfig.add(elementType.getConfigHash());
                });

        if (elementCounts.size() >= 4) {
            this.teamResonances.add(ElementType.Default.getTeamResonanceId());
            this.teamResonancesConfig.add(ElementType.Default.getConfigHash());
        }
    }

    public void applyResonanceStats(Avatar avatar) {
        if (!this.resonanceStatAvatars.contains(avatar)) {
            return;
        }

        applyResonanceStat(avatar, ElementType.Fire, FightProperty.FIGHT_PROP_ATTACK_PERCENT);
        applyResonanceStat(avatar, ElementType.Water, FightProperty.FIGHT_PROP_HP_PERCENT);
    }

    private void applyResonanceStat(Avatar avatar, ElementType element, FightProperty property) {
        int resonanceId = element.getTeamResonanceId();
        if (!this.teamResonances.contains(resonanceId)) {
            return;
        }

        var resonance = GameData.getTeamResonanceDataMap().get(resonanceId);
        if (resonance != null) {
            avatar.addFightProperty(property, resonance.getPrimaryBonus());
        }
    }

    public void updateTeamProperties() {
        this.updateTeamResonances();
        var affectedAvatars = new HashSet<>(this.resonanceStatAvatars);
        var currentAvatars = new HashSet<Avatar>();
        if (this.teamResonances.contains(ElementType.Fire.getTeamResonanceId())
                || this.teamResonances.contains(ElementType.Water.getTeamResonanceId())) {
            this.getActiveTeam().forEach(entity -> currentAvatars.add(entity.getAvatar()));
        }
        this.resonanceStatAvatars = currentAvatars;
        affectedAvatars.addAll(currentAvatars);
        affectedAvatars.forEach(Avatar::recalcStats);

        this.getWorld()
            .broadcastPacket(
                new PacketSceneTeamUpdateNotify(
                    this.getPlayer()));

        this.getActiveTeam().stream()
            .map(EntityAvatar::getAvatar)
            .forEach(Avatar::sendSkillExtraChargeMap);

        long moonPhaseCount = this.getActiveTeam().stream()
            .filter(e -> PacketPlayerEnterSceneInfoNotify.getMoonphaseIds().contains(e.getAvatar().getAvatarId()))
            .count();
        this.getPlayer().sendPacket(new PacketServerGlobalValueChangeNotify(
            this.getEntity().getId(), "SGV_MoonPhaseLevel", (float) moonPhaseCount));

        if (moonPhaseCount > 0) {
            this.getPlayer().sendPacket(new PacketServerGlobalValueChangeNotify(
                this.getEntity().getId(), "MoonOvergrowPoint_All", 100f));
        }

        this.getPlayer().sendPacket(new PacketTeamMoonPhaseChangeNotify((int) moonPhaseCount));

        long hexenzirkelCount = this.getActiveTeam().stream()
            .filter(e -> PacketPlayerEnterSceneInfoNotify.getHexenzirkelIds().contains(e.getAvatar().getAvatarId()))
            .count();
        this.getPlayer().sendPacket(new PacketServerGlobalValueChangeNotify(
            this.getEntity().getId(), "SGV_HexenzirkelLevel", (float) hexenzirkelCount));
        this.getPlayer().sendPacket(new PacketTeamHexenzirkelChangeNotify((int) hexenzirkelCount));
    }

    public void updateTeamEntities(BasePacket responsePacket) {

        if (this.getCurrentTeamInfo().getAvatars().size() <= 0) {
            return;
        }

        var currentEntity = this.getCurrentAvatarEntity();
        var existingAvatars = new Int2ObjectOpenHashMap<EntityAvatar>();
        var prevSelectedAvatarIndex = -1;

        for (EntityAvatar entity : this.getActiveTeam()) {
            existingAvatars.put(entity.getAvatar().getAvatarId(), entity);
        }

        this.getActiveTeam().clear();

        for (int i = 0; i < this.getCurrentTeamInfo().getAvatars().size(); i++) {
            var avatarId = (int) this.getCurrentTeamInfo().getAvatars().get(i);
            EntityAvatar entity;
            if (existingAvatars.containsKey(avatarId)) {
                entity = existingAvatars.get(avatarId);
                existingAvatars.remove(avatarId);
                if (entity == currentEntity) {
                    prevSelectedAvatarIndex = i;
                }
            } else {
                var player = this.getPlayer();
                entity =
                    EntityCreationEvent.call(
                        EntityAvatar.class,
                        new Class<?>[] {Scene.class, Avatar.class},
                        new Object[] {player.getScene(), player.getAvatars().getAvatarById(avatarId)});
            }

            this.getActiveTeam().add(entity);
        }

        for (var entity : existingAvatars.values()) {
            if (entity == currentEntity) {
                entity.getAvatar().save();
                continue;
            }
            this.getPlayer().getScene().removeEntity(entity);
            entity.getAvatar().save();
        }

        if (prevSelectedAvatarIndex == -1) {

            prevSelectedAvatarIndex =
                Math.min(this.currentCharacterIndex, this.getActiveTeam().size() - 1);
        }
        this.currentCharacterIndex = prevSelectedAvatarIndex;

        this.updateTeamProperties();

        if (responsePacket != null) {
            this.getPlayer().sendPacket(responsePacket);
        }

        checkCurrentAvatarIsAlive(currentEntity);
    }

    public void checkCurrentAvatarIsAlive(EntityAvatar currentEntity) {
        if (currentEntity == null) {
            currentEntity = this.getCurrentAvatarEntity();
        }

        if (!this.getActiveTeam().get(this.currentCharacterIndex).isAlive()) {

            int replaceIndex = getDeadAvatarReplacement();
            if (0 <= replaceIndex && replaceIndex < this.getActiveTeam().size()) {
                this.currentCharacterIndex = replaceIndex;
            } else {

                this.currentCharacterIndex = 0;
                this.reviveAvatar(this.getCurrentAvatarEntity().getAvatar());
            }
        }

        var newAvatarEntity = this.getCurrentAvatarEntity();
        if (currentEntity != null && newAvatarEntity != null && currentEntity != newAvatarEntity) {

            var event =
                new PlayerSwitchAvatarEvent(
                    this.getPlayer(), currentEntity.getAvatar(), newAvatarEntity.getAvatar());
            if (!event.call()) return;

            this.getPlayer().getScene().replaceEntity(currentEntity, newAvatarEntity);
        }
    }

    /**
     * In Seamless Co-Op the client manages its party as if it were alone, so the saved team is edited
     * and as much of it as fits is brought into the shared world.
     */
    private void deploySavedTeamInCoop() {
        this.getMpTeam()
            .copyFrom(this.getCurrentSinglePlayerTeamInfo(), this.getMaxTeamSize());
    }

    private synchronized void setupAvatarTeamInCoop(int teamId, List<Long> list) {
        TeamInfo teamInfo = this.getTeams().get(teamId);
        if (teamInfo == null) {
            teamId = this.getCurrentTeamId();
            teamInfo = this.getTeams().get(teamId);
        } else {
            boolean isCurrentTeam = teamId == this.getCurrentTeamId();
            var avatars = new LinkedHashSet<Integer>();
            for (long guid : list) {
                var avatar = this.getPlayer().getAvatars().getAvatarByGuid(guid);
                if (avatar != null) avatars.add(avatar.getAvatarId());
            }
            if (avatars.size() == list.size()
                && avatars.size() <= GAME_OPTIONS.avatarLimits.singlePlayerTeam
                && !(avatars.isEmpty() && isCurrentTeam)) {
                teamInfo.getAvatars().clear();
                teamInfo.getAvatars().addAll(avatars);
                this.getPlayer().sendPacket(new PacketAvatarTeamUpdateNotify(this.getPlayer()));
                if (isCurrentTeam) {
                    this.deploySavedTeamInCoop();
                    this.updateTeamEntities(null);
                }
                this.getPlayer().save();
            }
        }
        // Always answer, also when nothing changed: the client waits for it.
        this.getPlayer().sendPacket(new PacketSetUpAvatarTeamRsp(this.getPlayer(), teamId, teamInfo));
    }

    public synchronized void setupAvatarTeam(int teamId, List<Long> list) {
		if (list != null && this.getPlayer().isInMultiplayer()) {
			this.setupAvatarTeamInCoop(teamId, list);
			return;
		}

		if (list == null
				|| list.size() > this.getMaxTeamSize()
				|| this.getPlayer().isInMultiplayer()) {
			return;
		}

		TeamInfo teamInfo = this.getTeams().get(teamId);
		if (teamInfo == null) {
			Grasscutter.getLogger()
					.warn("Invalid teamId {} in SetUpAvatarTeamReq. Existing teams: {}", teamId, this.getTeams().keySet());
			return;
		}

		boolean isCurrentTeam = teamId == this.getCurrentTeamId();

		// The deployed/current team must never be empty.
		// Inactive/default/backup teams are allowed to be empty.
		if (list.isEmpty()) {
			if (isCurrentTeam) {
				Grasscutter.getLogger()
						.warn("Rejected attempt to empty currently deployed teamId={}", teamId);
				return;
			}

			teamInfo.getAvatars().clear();

			this.getPlayer().sendPacket(new PacketAvatarTeamAllDataNotify(this.getPlayer()));
			this.getPlayer().sendPacket(new PacketSetUpAvatarTeamRsp(this.getPlayer(), teamId, teamInfo));

			if (this.getPlayer() != null) {
				this.getPlayer().save();
			}

			return;
		}

		LinkedHashSet<Avatar> newTeam = new LinkedHashSet<>();
		for (Long guid : list) {
			Avatar avatar = this.getPlayer().getAvatars().getAvatarByGuid(guid);
			if (avatar == null || newTeam.contains(avatar)) {
				return;
			}

			newTeam.add(avatar);
		}

		teamInfo.getAvatars().clear();
		this.addAvatarsToTeam(teamInfo, newTeam);

		if (this.getPlayer() != null) {
			this.getPlayer().save();
		}
	}

    public void setupMpTeam(List<Long> list) {

        if (list.size() == 0
            || list.size() > this.getMaxTeamSize()
            || !this.getPlayer().isInMultiplayer()) {
            if (this.getPlayer().isInMultiplayer()) {
                this.getPlayer()
                    .sendPacket(new PacketChangeMpTeamAvatarRsp(this.getPlayer(), this.getMpTeam()));
            }
            return;
        }

        TeamInfo teamInfo = this.getMpTeam();

        LinkedHashSet<Avatar> newTeam = new LinkedHashSet<>();
        for (Long aLong : list) {
            Avatar avatar = this.getPlayer().getAvatars().getAvatarByGuid(aLong);
            if (avatar == null || newTeam.contains(avatar)) {
                this.getPlayer()
                    .sendPacket(new PacketChangeMpTeamAvatarRsp(this.getPlayer(), teamInfo));
                return;
            }
            newTeam.add(avatar);
        }

        teamInfo.getAvatars().clear();
        this.addAvatarsToTeam(teamInfo, newTeam);

		this.sanitizeAvatarTeams();
        if (this.getPlayer() != null) {
            this.getPlayer().save();
        }
    }

    public void setupTrialAvatars(boolean save) {
        if (!this.isUsingTrialTeam()) {
            this.setPreviousIndex(this.getCurrentCharacterIndex());
            if (save) {
                var regular = this.getCurrentTeamInfo();
                this.getTrialAvatarTeam().copyFrom(regular, regular.size());
            }
        }

        if (!save) {
            this.getTrialAvatarTeam().getAvatars().clear();
            this.getActiveTeam().clear();
            this.getTrialAvatars().clear();
        }

        this.usingTrialTeam = true;
    }

    public void trialAvatarTeamPostUpdate(int newCharacterIndex) {
        this.setCurrentCharacterIndex(Math.min(newCharacterIndex, this.getActiveTeam().size() - 1));

        this.updateTeamProperties();
        if (this.getPlayer().getScene() != null)
            this.getPlayer().getScene().addEntity(this.getCurrentAvatarEntity());
    }

    public void addAvatarToTrialTeam(Avatar trialAvatar) {

        this.getActiveTeam()
            .forEach(
                x ->
                    this.getPlayer()
                        .getScene()
                        .removeEntity(x, VisionTypeOuterClass.VisionType.VisionType_VISION_REMOVE));

        this.getActiveTeam().removeIf(x -> x.getAvatar().getAvatarId() == trialAvatar.getAvatarId());
        this.getTrialAvatarTeam().getAvatars().removeIf(id -> id == trialAvatar.getAvatarId());

        this.getActiveTeam()
            .add(
                EntityCreationEvent.call(
                    EntityAvatar.class,
                    new Class<?>[] {Scene.class, Avatar.class},
                    new Object[] {player.getScene(), trialAvatar}));
        this.getTrialAvatars().put(trialAvatar.getAvatarId(), trialAvatar);
        this.getTrialAvatarTeam().addAvatar(trialAvatar);
    }

    public long getTrialAvatarGuid(int trialAvatarId) {
        return this.getTrialAvatars().values().stream()
            .filter(avatar -> avatar.getTrialAvatarId() == trialAvatarId)
            .map(Avatar::getGuid)
            .findFirst()
            .orElse(0L);
    }

    public void unsetTrialAvatarTeam() {

        var index = this.getPreviousIndex();
        if (index < 0) index = 0;

        this.trialAvatarTeamPostUpdate(index);

        this.setPreviousIndex(-1);
    }

    public void removeTrialAvatarTeam() {
        this.removeTrialAvatarTeam(
            this.getActiveTeam().stream().map(avatar -> avatar.getAvatar().getAvatarId()).toList());
    }

    public void removeTrialAvatarTeam(int avatarId) {
        this.removeTrialAvatarTeam(List.of(avatarId));
    }

    public void removeTrialAvatarTeam(List<Integer> trialAvatarIds) {
        var removed = this.getTrialAvatars().values().removeIf(
            avatar -> trialAvatarIds.contains(avatar.getTrialAvatarId()));
        if (!removed) return;

        var scene = this.getPlayer().getScene();
        var active = this.getActiveTeam();
        var previousAvatar = this.getCurrentAvatarEntity();
        active.forEach(entity -> scene.removeEntity(
            entity, VisionTypeOuterClass.VisionType.VisionType_VISION_REMOVE));

        // Reuse any existing entities so their state survives the team change.
        var entities = new Int2ObjectOpenHashMap<EntityAvatar>();
        active.forEach(entity -> entities.put(entity.getAvatar().getAvatarId(), entity));
        active.clear();
        for (int id : this.getCurrentTeamInfo().getAvatars()) {
            var avatar = this.getTrialAvatars().get(id);
            if (avatar == null) avatar = this.getPlayer().getAvatars().getAvatarById(id);
            if (avatar == null) continue;
            var entity = entities.remove(id);
            active.add(entity != null && entity.getAvatar() == avatar
                ? entity
                : EntityCreationEvent.call(EntityAvatar.class,
                    new Class<?>[] {Scene.class, Avatar.class}, new Object[] {scene, avatar}));
        }
        entities.values().stream()
            .filter(entity -> this.getTrialAvatars().containsKey(entity.getAvatar().getAvatarId()))
            .forEach(active::add);

        if (this.getTrialAvatars().isEmpty()) {
            this.usingTrialTeam = false;
            this.getTrialAvatarTeam().getAvatars().clear();
            this.unsetTrialAvatarTeam();
        } else {
            var trialRoster = this.getTrialAvatarTeam().getAvatars();
            trialRoster.clear();
            active.forEach(entity -> trialRoster.add(entity.getAvatar().getAvatarId()));
            this.trialAvatarTeamPostUpdate(Math.max(0, active.indexOf(previousAvatar)));
        }
    }

    public void enterTheaterTeam(List<Avatar> cast) {
        if (cast.stream().noneMatch(avatar -> avatar.getTrialAvatarId() != 0)) {
            this.setupTemporaryTeam(List.of(cast.stream().map(Avatar::getGuid).toList()));
            this.useTemporaryTeam(0);
            return;
        }

        var scene = this.getPlayer().getScene();
        this.getActiveTeam().forEach(scene::removeEntity);
        this.setupTrialAvatars(false);
        for (var avatar : cast) {
            if (avatar.getTrialAvatarId() != 0) {
                this.getTrialAvatars().put(avatar.getAvatarId(), avatar);
            }
            this.getActiveTeam().add(EntityCreationEvent.call(EntityAvatar.class,
                    new Class<?>[] {Scene.class, Avatar.class}, new Object[] {scene, avatar}));
            this.getTrialAvatarTeam().addAvatar(avatar);
        }
        this.trialAvatarTeamPostUpdate(0);
    }

    public void leaveTheaterTeam() {
        if (this.isUsingTrialTeam()) {
            this.removeTrialAvatar();
        } else {
            this.cleanTemporaryTeam();
        }
    }

    public void setupTemporaryTeam(List<List<Long>> guidList) {
        var teams = new ArrayList<TeamInfo>(guidList.size());

        for (int i = 0; i < guidList.size(); i++) {
            var guids = guidList.get(i);
            String rejected = null;
            List<Integer> avatarIds = null;

            if (guids.isEmpty()) {
                rejected = "it is empty";
            } else if (guids.size() > this.getMaxTeamSize()) {
                rejected = guids.size() + " avatars, over the limit of " + this.getMaxTeamSize();
            } else {
                var newTeam = new LinkedHashSet<Avatar>();
                for (Long guid : guids) {
                    Avatar avatar = this.getPlayer().getAvatars().getAvatarByGuid(guid);
                    if (avatar == null) {
                        rejected = "no avatar with guid " + guid;
                        break;
                    }
                    if (!newTeam.add(avatar)) {
                        rejected = "avatar " + avatar.getAvatarId() + " is listed twice";
                        break;
                    }
                }
                if (rejected == null) {
                    avatarIds = newTeam.stream().map(Avatar::getAvatarId).toList();
                }
            }

            if (rejected != null) {
                // Keep the slot rather than dropping it. The abyss picks its second half by INDEX,
                // so removing a rejected team renumbers the ones behind it and seats the wrong half
                // - and an empty result falls back to the overworld team with nothing said. An
                // empty slot leaves the previous team in place, same as before, but aligned.
                Grasscutter.getLogger().warn("Temporary team {} rejected: {}", i + 1, rejected);
                teams.add(new TeamInfo());
            } else {
                teams.add(new TeamInfo(avatarIds));
            }
        }

        this.temporaryTeam = teams;
    }

    public void useTemporaryTeam(int index) {
        int available = this.temporaryTeam == null ? 0 : this.temporaryTeam.size();
        if (index < 0 || index >= available) {
            // getCurrentTeamInfo falls back to the overworld team here, which is exactly what the
            // abyss looks like when the selection never landed. Do not let that happen quietly.
            Grasscutter.getLogger()
                    .warn(
                            "Asked to use temporary team {} but only {} are set up; the current team stays",
                            index + 1,
                            available);
        }
        this.useTemporarilyTeamIndex = index;
        this.updateTeamEntities(null);
    }

    public boolean cleanTemporaryTeam() {

        if (useTemporarilyTeamIndex < 0) {
            return false;
        }

        this.useTemporarilyTeamIndex = -1;
        this.temporaryTeam = null;
        this.updateTeamEntities(null);
        return true;
    }

    public synchronized void setCurrentTeam(int teamId) {

        TeamInfo teamInfo = this.getTeams().get(teamId);
        if (teamInfo == null || teamInfo.getAvatars().size() == 0) {
            // Still answer, or the client waits forever.
            this.getPlayer().sendPacket(new PacketChooseCurAvatarTeamRsp(this.getCurrentTeamId()));
            return;
        }

        this.setCurrentTeamId(teamId);
        if (this.getPlayer().isInMultiplayer()) this.deploySavedTeamInCoop();
        this.updateTeamEntities(new PacketChooseCurAvatarTeamRsp(teamId));
    }

    /**
     * Party setup reorder: the team at fromTeamId moves to toTeamId's slot and the teams in
     * between shift by one. Team ids stay fixed slots, so the contents move between them; the
     * active team keeps being the active team.
     */
    public synchronized void moveTeam(int fromTeamId, int toTeamId) {
        Grasscutter.getLogger().debug("MoveTeamReq uid={} from={} to={}",
                this.getPlayer().getUid(), fromTeamId, toTeamId);
        // Backup slots use the order sent in AvatarTeamAllDataNotify, including reused IDs.
        var ids = new ArrayList<>(this.teams.keySet());
        int fromPos = ids.indexOf(fromTeamId), toPos = ids.indexOf(toTeamId);
        if (fromPos < 0 || toPos < 0) {
            this.getPlayer().sendPacket(new PacketMoveTeamRsp(Retcode.RET_FAIL, fromTeamId, toTeamId));
            return;
        }
        if (fromPos != toPos) {
            TeamInfo current = this.teams.get(this.currentTeamIndex);
            var order = new ArrayList<TeamInfo>();
            ids.forEach(id -> order.add(this.teams.get(id)));
            order.add(toPos, order.remove(fromPos));
            // Overwrite each slot in place (same keys, same order): readers that don't take
            // this lock never see a missing team, unlike clear() + refill.
            int newCurrent = this.currentTeamIndex;
            for (int i = 0; i < ids.size(); i++) {
                this.teams.put(ids.get(i), order.get(i));
                if (order.get(i) == current) newCurrent = ids.get(i);
            }
            this.currentTeamIndex = newCurrent;
            this.getPlayer().sendPacket(new PacketAvatarTeamAllDataNotify(this.getPlayer()));
        }
        this.getPlayer().sendPacket(new PacketMoveTeamRsp(Retcode.RET_SUCC, fromTeamId, toTeamId));
        this.getPlayer().save();
    }

    public synchronized void setTeamName(int teamId, String teamName) {

        TeamInfo teamInfo = this.getTeams().get(teamId);
        if (teamInfo == null) {
            return;
        }

        teamInfo.setName(teamName);

        this.getPlayer().sendPacket(new PacketChangeTeamNameRsp(teamId, teamName));

		if (this.getPlayer() != null) {
            this.getPlayer().save();
        }
    }

    public synchronized void changeAvatar(long guid) {
        this.changeAvatar(guid, true);
    }

    /**
     * Switches the active avatar to the one with the given guid.
     *
     * @param guid guid of the avatar to switch to
     * @param sendRsp whether to send ChangeAvatarRsp (suppressed for internal switches, e.g. fishing)
     */
    public synchronized void changeAvatar(long guid, boolean sendRsp) {
        EntityAvatar oldEntity = this.getCurrentAvatarEntity();
        if (oldEntity == null || guid == oldEntity.getAvatar().getGuid()) {
            return;
        }

        EntityAvatar newEntity = null;
        int index = -1;
        for (int i = 0; i < this.getActiveTeam().size(); i++) {
            if (guid == this.getActiveTeam().get(i).getAvatar().getGuid()) {
                index = i;
                newEntity = this.getActiveTeam().get(i);
            }
        }

        if (index < 0 || newEntity == oldEntity) {
            return;
        }

        var event =
            new PlayerSwitchAvatarEvent(this.getPlayer(), oldEntity.getAvatar(), newEntity.getAvatar());
        if (!event.call()) return;

        newEntity = event.getNewAvatarEntity();

        this.setCurrentCharacterIndex(index);

        oldEntity.setMotionState(MotionState.MotionState_MOTION_STANDBY);

        this.getPlayer().getScene().replaceEntity(oldEntity, newEntity);
        if (sendRsp) {
            this.getPlayer().sendPacket(new PacketChangeAvatarRsp(guid));
        }
    }

    public void applyVoidDamage() {
        this.getActiveTeam()
            .forEach(
                entity -> {
                    entity.damage(entity.getFightProperty(FightProperty.FIGHT_PROP_MAX_HP) * .1f);
                    player.sendPacket(new PacketAvatarLifeStateChangeNotify(entity.getAvatar()));
                });
    }

    public void onAvatarDie(long dieGuid) {
        EntityAvatar deadAvatar = this.getCurrentAvatarEntity();
        if (deadAvatar == null || deadAvatar.getId() != dieGuid) return;

        PlayerDieType dieType = deadAvatar.getKilledType();
        if (dieType == null) return;
        int killedBy = deadAvatar.getKilledBy();

        var scene = this.getPlayer().getScene();
        var dungeon = scene.getDungeonManager();
        if (dungeon != null && scene.getPlayers().stream().allMatch(
                member -> member.getTeamManager().getActiveTeam().stream().noneMatch(EntityAvatar::isAlive))) {
            this.getPlayer().sendPacket(new PacketAvatarDieAnimationEndRsp(deadAvatar.getId(), 0));
            // The domain stays open while players can choose Retry or Abandon.
            this.getPlayer().sendPacket(new PacketDungeonPlayerDieNotify(
                dieType, killedBy, dungeon.getDungeonData().getId(), 0, 0,
                scene.getEntityById(killedBy)));
            new PlayerTeamDeathEvent(this.getPlayer(), deadAvatar).call();
            return;
        }

        if (dieType == PlayerDieType.PlayerDieType_PLAYER_DIE_DRAWN) {

            this.getPlayer().sendPacket(new PacketWorldPlayerDieNotify(dieType, killedBy));
        } else {

            int replaceIndex = getDeadAvatarReplacement();
            if (0 <= replaceIndex && replaceIndex < this.getActiveTeam().size()) {

                this.setCurrentCharacterIndex(replaceIndex);
                this.getPlayer().getScene().addEntity(this.getActiveTeam().get(replaceIndex));
            } else {

                this.getPlayer().sendPacket(new PacketWorldPlayerDieNotify(dieType, killedBy));

                PlayerTeamDeathEvent event =
                    new PlayerTeamDeathEvent(
                        this.getPlayer(), this.getActiveTeam().get(this.getCurrentCharacterIndex()));
                event.call();
            }
        }

        this.getPlayer().sendPacket(new PacketAvatarDieAnimationEndRsp(deadAvatar.getId(), 0));
    }

    public int getDeadAvatarReplacement() {
        int replaceIndex = -1;

        for (int i = 0; i < this.getActiveTeam().size(); i++) {
            EntityAvatar entity = this.getActiveTeam().get(i);
            if (entity.isAlive()) {
                replaceIndex = i;
                break;
            }
        }

        return replaceIndex;
    }

    public boolean reviveAvatar(Avatar avatar) {
        for (EntityAvatar entity : this.getActiveTeam()) {
            if (entity.getAvatar() == avatar) {
                if (entity.isAlive()) {
                    return false;
                }

                entity.revive();
                this.setTeamWipeReported(false);

                player.getSatiationManager().removeSatiationDirectly(entity.getAvatar(), 15000);
                this.getPlayer()
                    .sendPacket(
                        new PacketAvatarFightPropUpdateNotify(
                            entity.getAvatar(), FightProperty.FIGHT_PROP_CUR_HP));
                this.getPlayer().sendPacket(new PacketAvatarLifeStateChangeNotify(entity.getAvatar()));
                return true;
            }
        }

        return false;
    }

    public boolean healAvatar(Avatar avatar, int healRate, int healAmount) {
        for (EntityAvatar entity : this.getActiveTeam()) {
            if (entity.getAvatar() == avatar) {
                if (!entity.isAlive()) {
                    return false;
                }

                entity.setFightProperty(
                    FightProperty.FIGHT_PROP_CUR_HP,
                    (float)
                        Math.min(
                            (entity.getFightProperty(FightProperty.FIGHT_PROP_CUR_HP)
                                + entity.getFightProperty(FightProperty.FIGHT_PROP_MAX_HP)
                                * (float) healRate
                                / 100.0
                                + (float) healAmount / 100.0),
                            entity.getFightProperty(FightProperty.FIGHT_PROP_MAX_HP)));
                this.getPlayer()
                    .sendPacket(
                        new PacketAvatarFightPropUpdateNotify(
                            entity.getAvatar(), FightProperty.FIGHT_PROP_CUR_HP));
                this.getPlayer().sendPacket(new PacketAvatarLifeStateChangeNotify(entity.getAvatar()));
                return true;
            }
        }
        return false;
    }

    public void respawnTeam() {

        this.getPlayer()
            .getStaminaManager()
            .stopSustainedStaminaHandler();

        // The whole team is standing again: a later wipe is a new one.
        this.setTeamWipeReported(false);
        for (EntityAvatar entity : this.getActiveTeam()) {
            entity.setFightProperty(
                FightProperty.FIGHT_PROP_CUR_HP,
                entity.getFightProperty(FightProperty.FIGHT_PROP_MAX_HP) * .4f);
            // Back alive, so the life state sent below is "alive" and the next death counts.
            entity.setAliveAgain();
            this.getPlayer().getSatiationManager().removeSatiationDirectly(entity.getAvatar(), 15000);
            this.getPlayer()
                .sendPacket(
                    new PacketAvatarFightPropUpdateNotify(
                        entity.getAvatar(), FightProperty.FIGHT_PROP_CUR_HP));
            this.getPlayer().sendPacket(new PacketAvatarLifeStateChangeNotify(entity.getAvatar()));
        }

        try {
            this.getPlayer()
                .sendPacket(
                    new PacketPlayerEnterSceneNotify(
                        this.getPlayer(),
                        EnterType.EnterType_ENTER_SELF,
                        EnterReason.Revival,
                        this.getPlayer().getSceneId(),
                        this.getRespawnPosition()));
            this.getPlayer().sendPacket(new PacketEnterScenePeerNotify(this.getPlayer()));
            this.getPlayer().getPosition().set(this.getRespawnPosition());
        } catch (Exception ignored) {
            this.getPlayer()
                .sendPacket(
                    new PacketPlayerEnterSceneNotify(
                        this.getPlayer(),
                        EnterType.EnterType_ENTER_SELF,
                        EnterReason.Revival,
                        3,
                        GameConstants.START_POSITION));
            this.getPlayer().sendPacket(new PacketEnterScenePeerNotify(this.getPlayer()));
            this.getPlayer()
                .getPosition()
                .set(GameConstants.START_POSITION);
        }

        // WorldPlayerReviveRsp is sent once, by the request handler.
    }

    public Position getRespawnPosition() {
        var deathPos = this.getPlayer().getPosition();
        int sceneId = this.getPlayer().getSceneId();

        var respawnPoint =
            this.getPlayer().getUnlockedScenePoints(sceneId).stream()
                .map(pointId -> GameData.getScenePointEntryById(sceneId, pointId))
                .filter(TeamManager::isRevivePoint)
                .min(
                    (Comparator.comparingDouble(
                        pos -> Utils.getDist(pos.getPointData().getTranPos(), deathPos))));

        return respawnPoint.get().getPointData().getTranPos();
    }

    /**
     * The party revives at the closest unlocked Teleport Waypoint or Statue of The Seven. Current
     * point data names these "TransPointNormal" (older data: "SceneTransPoint").
     */
    private static boolean isRevivePoint(emu.grasscutter.data.binout.ScenePointEntry point) {
        if (point == null || point.getPointData() == null) return false;
        var data = point.getPointData();
        var type = data.getType();
        return type != null
                && type.toLowerCase(java.util.Locale.ROOT).contains("transpoint")
                && data.getTranPos() != null;
    }

    public void saveAvatars() {

        for (EntityAvatar entity : this.getActiveTeam()) {
            entity.getAvatar().save();
        }
    }

    public void onPlayerLogin() {
        this.sanitizeAvatarTeams();
        this.ensureSafeCurrentTeam();

        this.updateTeamEntities(null);

		if (this.getPlayer() != null) {
            this.getPlayer().sendPacket(new PacketAvatarTeamAllDataNotify(this.getPlayer()));
            this.getPlayer().sendPacket(new PacketAvatarTeamUpdateNotify(this.getPlayer()));
            this.getPlayer().save();
        }
    }

    public synchronized void addNewCustomTeam() {

        this.sanitizeAvatarTeams();

        int id = -1;
        for (int i = FIRST_BACKUP_TEAM_ID; i <= REL6_MAX_CONFIGURABLE_TEAMS; i++) {
            if (!this.teams.containsKey(i)) {
                id = i;
                break;
            }
        }

        if (id == -1) {
            player.sendPacket(new PacketAddBackupAvatarTeamRsp(Retcode.RET_FAIL));
            return;
        }

        TeamInfo sourceTeam = this.getFallbackTeamForNewBackup();
        TeamInfo newTeam = new TeamInfo();

        if (sourceTeam != null) {
            newTeam.copyFrom(sourceTeam);
        }

        // If something still went wrong, do not create an empty backup team.
        if (newTeam.size() == 0) {
            player.sendPacket(new PacketAddBackupAvatarTeamRsp(Retcode.RET_FAIL));
            return;
        }

        this.teams.put(id, newTeam);

        player.sendPacket(new PacketAvatarTeamAllDataNotify(player));
        player.sendPacket(new PacketAddBackupAvatarTeamRsp());

		if (this.getPlayer() != null) {
            this.getPlayer().save();
        }
    }

    public synchronized void removeCustomTeam(int id) {

		this.sanitizeAvatarTeams();

        if (!this.teams.containsKey(id)) {
            player.sendPacket(new PacketDelBackupAvatarTeamRsp(Retcode.RET_FAIL, id));
			return;
        }

        if (id <= GameConstants.DEFAULT_TEAMS) {
            player.sendPacket(new PacketDelBackupAvatarTeamRsp(Retcode.RET_FAIL, id));
            return;
        }

        this.teams.remove(id);

		if (this.currentTeamIndex == id) {
            this.currentTeamIndex = this.getFirstUsableTeamId();
            this.currentCharacterIndex = 0;
            this.updateTeamEntities(null);
        }

        player.sendPacket(new PacketAvatarTeamAllDataNotify(player));
        player.sendPacket(new PacketDelBackupAvatarTeamRsp(id));

		if (this.getPlayer() != null) {
            this.getPlayer().save();
        }
    }

    public void applyAbilities(Scene scene) {
        try {
            var levelEntityConfig = scene.getSceneData().getLevelEntityConfig();
            var config = GameData.getConfigLevelEntityDataMap().get(levelEntityConfig);
            if (config == null) return;

            var avatars = this.getPlayer().getAvatars();
            var avatarIds = scene.getSceneData().getSpecifiedAvatarList();
            var specifiedAvatarList = this.getActiveTeam();

            if (avatarIds != null && avatarIds.size() > 0) {

                specifiedAvatarList.clear();
                for (int id : avatarIds) {
                    var avatar = avatars.getAvatarById(id);
                    if (avatar == null) continue;

                    specifiedAvatarList.add(
                        EntityCreationEvent.call(
                            EntityAvatar.class,
                            new Class<?>[] {Scene.class, Avatar.class},
                            new Object[] {scene, avatar}));
                }
            }

            for (var entityAvatar : specifiedAvatarList) {
                var avatarData = entityAvatar.getAvatar().getAvatarData();
                if (avatarData == null) {
                    continue;
                }

                avatarData.buildEmbryo();
                if (config.getAvatarAbilities() == null) {
                    continue;

                }

                for (var abilities : config.getAvatarAbilities()) {
                    avatarData.getAbilities().add(Utils.abilityHash(abilities.getAbilityName()));
                }
            }
        } catch (Exception e) {
            Grasscutter.getLogger()
                .error(
                    "Error applying level entity config for scene {}", scene.getSceneData().getId(), e);
        }
    }

    public List<Integer> getTrialAvatarParam(int trialAvatarId) {
        if (GameData.getTrialAvatarCustomData()
            .isEmpty()) {
            if (GameData.getTrialAvatarDataMap().get(trialAvatarId) == null) return List.of();

            return GameData.getTrialAvatarDataMap().get(trialAvatarId).getTrialAvatarParamList();
        }

        if (GameData.getTrialAvatarCustomData().get(trialAvatarId) == null) return List.of();

        val trialCustomParams =
            GameData.getTrialAvatarCustomData().get(trialAvatarId).getTrialAvatarParamList();
        return trialCustomParams.isEmpty()
            ? List.of()
            : Stream.of(trialCustomParams.get(0).split(";")).map(Integer::parseInt).toList();
    }

    public Avatar createTrialAvatar(int trialId, int questMainId, GrantReason reason) {
        List<Integer> trialAvatarBasicParam = getTrialAvatarParam(trialId);
        if (trialAvatarBasicParam.size() < 2) return null;

        var avatar = new Avatar(trialAvatarBasicParam.get(0));
        if (avatar.getAvatarData() == null || !this.getPlayer().hasSentLoginPackets()) return null;

        avatar.setOwner(this.getPlayer());

        avatar.setTrialAvatarInfo(trialAvatarBasicParam.get(1), trialId, reason, questMainId);
        avatar.equipTrialItems();

        avatar.recalcStats();
        return avatar;
    }

    public boolean addTrialAvatar(int avatarId, int questMainId, GrantReason reason) {
        var avatar = this.createTrialAvatar(avatarId, questMainId, reason);
        if (avatar == null) return false;
        this.getPlayer().sendPacket(new PacketAvatarAddNotify(avatar, false));

        this.addAvatarToTrialTeam(avatar);
        return true;
    }

    public void addTrialAvatar(int avatarId, int questMainId) {
        this.addTrialAvatars(List.of(avatarId), questMainId, true);

        this.getPlayer().sendPacket(new PacketAvatarTeamUpdateNotify(this.getPlayer()));
    }

    public void addTrialAvatars(List<Integer> avatarIds) {
        this.addTrialAvatars(avatarIds, 0, false);
    }

    public void addTrialAvatars(List<Integer> avatarIds, boolean save) {
        this.addTrialAvatars(avatarIds, 0, save);
    }

    public void addTrialAvatars(List<Integer> trialAvatarIds, int questId, boolean save) {
        this.setupTrialAvatars(save);

        trialAvatarIds.forEach(
            trialAvatarId -> {
                var result =
                    this.addTrialAvatar(
                        trialAvatarId,
                        questId,
                        questId != 0
                            ? GrantReason.GRANT_REASON_BY_QUEST
                            : GrantReason.GRANT_REASON_BY_TRIAL_AVATAR_ACTIVITY);

                if (!result) throw new RuntimeException("Unable to add trial avatar to team.");
            });

        this.trialAvatarTeamPostUpdate(questId != 0 ? this.getActiveTeam().size() - 1 : 0);
    }

    public void removeTrialAvatar() {
        this.removeTrialAvatar(
            this.getTrialAvatars().values().stream()
                .map(Avatar::getTrialAvatarId)
                .toList());
    }

    public void removeTrialAvatar(int trialAvatarId) {
        this.removeTrialAvatar(List.of(trialAvatarId));
    }

    public void removeTrialAvatar(List<Integer> trialAvatarIds) {

        if (!this.isUsingTrialTeam()) return;

        var guids = trialAvatarIds.stream()
            .map(this::getTrialAvatarGuid)
            .filter(guid -> guid != 0)
            .toList();
        if (guids.isEmpty()) return;
        this.getPlayer().sendPacket(new PacketAvatarDelNotify(guids));
        this.removeTrialAvatarTeam(trialAvatarIds);
        this.getPlayer().sendPacket(new PacketAvatarTeamUpdateNotify(this.getPlayer()));
    }

	private boolean isUsableTeam(TeamInfo teamInfo) {
        return this.hasAnyValidAvatar(teamInfo);
    }

    private int getFirstUsableTeamId() {
        for (int i = 1; i <= GameConstants.DEFAULT_TEAMS; i++) {
            TeamInfo teamInfo = this.teams.get(i);
            if (this.isUsableTeam(teamInfo)) {
                return i;
            }
        }

        for (var entry : this.teams.entrySet()) {
            if (this.isUsableTeam(entry.getValue())) {
                return entry.getKey();
            }
        }

        return 1;
    }

    private TeamInfo getFallbackTeamForNewBackup() {
        TeamInfo currentTeam = this.teams.get(this.currentTeamIndex);
        if (this.isUsableTeam(currentTeam)) {
            return currentTeam;
        }

        int fallbackId = this.getFirstUsableTeamId();
        return this.teams.get(fallbackId);
    }

    public synchronized boolean sanitizeAvatarTeams() {
        if (this.teams == null) {
            this.teams = new LinkedHashMap<>();
        }

        boolean changed = false;
        int maxTeamSize = GAME_OPTIONS.avatarLimits.singlePlayerTeam;

        // Ensure the four default teams always exist.
        for (int i = 1; i <= GameConstants.DEFAULT_TEAMS; i++) {
            if (!this.teams.containsKey(i) || this.teams.get(i) == null) {
                this.teams.put(i, new TeamInfo());
                changed = true;
            }
        }

        Iterator<Map.Entry<Integer, TeamInfo>> iterator = this.teams.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<Integer, TeamInfo> entry = iterator.next();

            int teamId = entry.getKey();
            TeamInfo teamInfo = entry.getValue();

            if (teamId < 1 || teamId > REL6_MAX_CONFIGURABLE_TEAMS) {
                iterator.remove();
                changed = true;
                continue;
            }

            if (teamInfo == null) {
                if (teamId > GameConstants.DEFAULT_TEAMS) {
                    iterator.remove();
                } else {
                    entry.setValue(new TeamInfo());
                }

                changed = true;
                continue;
            }

            if (teamInfo.sanitize(this.getPlayer(), maxTeamSize)) {
                changed = true;
            }
        }

        if (!this.teams.containsKey(this.currentTeamIndex)
                || !this.hasAnyValidAvatar(this.teams.get(this.currentTeamIndex))) {
            this.currentTeamIndex = this.getFirstUsableTeamId();
            this.currentCharacterIndex = 0;
            changed = true;
        }

        TeamInfo currentTeam = this.teams.get(this.currentTeamIndex);
        if (currentTeam != null
                && currentTeam.getAvatars() != null
                && (this.currentCharacterIndex < 0
                        || this.currentCharacterIndex >= currentTeam.getAvatars().size())) {
            this.currentCharacterIndex = 0;
            changed = true;
        }

        if (changed && this.getPlayer() != null) {
            this.getPlayer().save();
        }

        return changed;
    }

    private boolean hasAnyValidAvatar(TeamInfo teamInfo) {
        if (teamInfo == null || teamInfo.getAvatars() == null || teamInfo.getAvatars().isEmpty()) {
            return false;
        }

        if (this.getPlayer() == null || this.getPlayer().getAvatars() == null) {
            return false;
        }

        for (Integer avatarId : new ArrayList<>(teamInfo.getAvatars())) {
            if (avatarId != null && this.getPlayer().getAvatars().getAvatarById(avatarId) != null) {
                return true;
            }
        }

        return false;
    }

    private void ensureSafeCurrentTeam() {
        if (this.teams == null || this.teams.isEmpty()) {
            this.teams = new LinkedHashMap<>();

            for (int i = 1; i <= GameConstants.DEFAULT_TEAMS; i++) {
                this.teams.put(i, new TeamInfo());
            }
        }

        if (!this.teams.containsKey(this.currentTeamIndex)
                || !this.hasAnyValidAvatar(this.teams.get(this.currentTeamIndex))) {
            this.currentTeamIndex = this.getFirstUsableTeamId();
            this.currentCharacterIndex = 0;
        }

        TeamInfo currentTeam = this.teams.get(this.currentTeamIndex);
        if (currentTeam != null
                && currentTeam.getAvatars() != null
                && (this.currentCharacterIndex < 0
                        || this.currentCharacterIndex >= currentTeam.getAvatars().size())) {
            this.currentCharacterIndex = 0;
        }
    }

	public boolean isUsingTemporaryTeam() {
		return this.useTemporarilyTeamIndex >= 0 || this.questLockedTeam != null;
	}
}
