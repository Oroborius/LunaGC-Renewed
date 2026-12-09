package emu.grasscutter.game.player;

import dev.morphia.annotations.*;
import emu.grasscutter.*;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.PlayerLevelData;
import emu.grasscutter.data.excels.PlayerLevelLockData;
import emu.grasscutter.data.excels.world.WeatherData;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.*;
import emu.grasscutter.game.ability.AbilityManager;
import emu.grasscutter.game.achievement.Achievements;
import emu.grasscutter.game.activity.ActivityManager;
import emu.grasscutter.game.avatar.*;
import emu.grasscutter.game.battlepass.BattlePassManager;
import emu.grasscutter.game.dailytask.DailyTaskManager;
import emu.grasscutter.game.city.CityInfoData;
import emu.grasscutter.game.hunting.HuntingManager;
import emu.grasscutter.game.hunting.HuntingProgress;
import emu.grasscutter.game.entity.GameEntity;
import emu.grasscutter.game.expedition.ExpeditionInfo;
import emu.grasscutter.game.friends.*;
import emu.grasscutter.game.gacha.PlayerGachaInfo;
import emu.grasscutter.game.home.*;
import emu.grasscutter.game.hunting.CityReputation;
import emu.grasscutter.game.inventory.*;
import emu.grasscutter.game.investigation.*;
import emu.grasscutter.game.mail.*;
import emu.grasscutter.game.managers.*;
import emu.grasscutter.game.managers.cooking.*;
import emu.grasscutter.game.managers.deforestation.DeforestationManager;
import emu.grasscutter.game.managers.energy.EnergyManager;
import emu.grasscutter.game.managers.forging.*;
import emu.grasscutter.game.managers.mapmark.*;
import emu.grasscutter.game.managers.stamina.StaminaManager;
import emu.grasscutter.game.props.*;
import emu.grasscutter.game.quest.QuestManager;
import emu.grasscutter.game.quest.enums.*;
import emu.grasscutter.game.managers.fishing.FishingManager;
import emu.grasscutter.game.shop.ShopLimit;
import emu.grasscutter.game.systems.DailyCheckInSystem;
import emu.grasscutter.game.talk.TalkManager;
import emu.grasscutter.game.tower.*;
import emu.grasscutter.game.world.*;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.proto.AbilityInvokeEntryOuterClass.AbilityInvokeEntry;
import emu.grasscutter.net.proto.AttackResultOuterClass.AttackResult;
import emu.grasscutter.net.proto.CombatInvokeEntryOuterClass.CombatInvokeEntry;
import emu.grasscutter.net.proto.AbilityScalarValueEntryOuterClass.AbilityScalarValueEntry;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.MpSettingTypeOuterClass.MpSettingType;
import emu.grasscutter.net.proto.OnlinePlayerInfoOuterClass.OnlinePlayerInfo;
import emu.grasscutter.net.proto.*;
import emu.grasscutter.net.proto.PlayerLocationInfoOuterClass.PlayerLocationInfo;
import emu.grasscutter.net.proto.ProfilePictureOuterClass.ProfilePicture;
import emu.grasscutter.net.proto.PropChangeReasonOuterClass.PropChangeReason;
import emu.grasscutter.net.proto.SocialDetailOuterClass.SocialDetail;
import emu.grasscutter.plugin.api.PlayerHook;
import emu.grasscutter.scripts.ScriptLoader;
import emu.grasscutter.scripts.data.SceneRegion;
import emu.grasscutter.server.event.player.*;
import emu.grasscutter.server.game.*;
import emu.grasscutter.server.game.GameSession.SessionState;
import emu.grasscutter.net.proto.AbilityScalarTypeOuterClass.AbilityScalarType;
import emu.grasscutter.server.packet.send.*;
import emu.grasscutter.utils.*;
import emu.grasscutter.utils.helpers.DateHelper;
import emu.grasscutter.utils.objects.FieldFetch;
import emu.grasscutter.utils.ProfilePictureUtils;
import it.unimi.dsi.fastutil.ints.*;

import lombok.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static emu.grasscutter.config.Configuration.GAME_OPTIONS;

@Entity(value = "players", useDiscriminator = false)
public class Player implements PlayerHook, FieldFetch {
    @Id private int id;
    @Indexed(options = @IndexOptions(unique = true))
    @Getter private String accountId;
    @Setter private transient Account account;
    @Getter @Setter private transient GameSession session;
    @Transient private String sessionKey;

    @Getter private String nickname;
    @Getter private String signature;
    @Getter private int headImage;
    @Getter private Map<Integer, Set<Integer>> sceneTags;
    @Getter private int nameCardId = 210001;
    @Getter private Position position;
    @Getter @Setter private Position prevPos;
    @Getter @Setter private Position prevPosForHome;
    @Getter @Setter private int prevScene;
    // Last spot the active character stood on, used to log back in on solid ground.
    @Getter private Position lastSafePosition;
    @Getter private int lastSafeSceneId;
    @Getter private StuckRecovery stuckRecovery = new StuckRecovery();
    @Getter private Position rotation;
    @Getter private PlayerBirthday birthday;
    @Getter private PlayerCodex codex;
    @Getter @Setter private emu.grasscutter.game.systems.ArtifactTransmuterSystem.State transmuterState;
    @Getter @Setter private boolean showAvatars;
    @Getter @Setter private boolean showConstellationNum;
    @Getter @Setter private List<Integer> showAvatarList;
    @Getter @Setter private List<Integer> showNameCardList;
    @Getter private Map<Integer, Integer> properties;
    @Getter @Setter private int currentRealmId;
    @Getter @Setter private transient boolean isInEditMode;
    @Getter @Setter private int widgetId;
    @Getter private emu.grasscutter.game.widget.ParametricTransformer parametricTransformer =
            new emu.grasscutter.game.widget.ParametricTransformer();
    @Getter private final transient DamageTracker damageTracker = new DamageTracker(this);
    @Getter private emu.grasscutter.game.widget.PortableWaypoint portableWaypoint =
            new emu.grasscutter.game.widget.PortableWaypoint();
	@Getter @Setter private List<Integer> widgetQuickSlotList = new ArrayList<>();
	@Getter @Setter private int widgetQuickSlotCurrentSlotNum;
	@Getter @Setter
	private Map<Integer, Integer> lunchBoxSlotMaterialMap = new HashMap<>();
    @Getter @Setter private int sceneId;
    @Getter @Setter private int regionId;
    @Getter private int mainCharacterId;
    @Getter @Setter private boolean inGodMode;
    @Getter @Setter private boolean unlimitedStamina;

    private static final int MAX_RECENT_COOP_PLAYERS = 50;
    private List<Integer> recentCoopPlayerIds = new ArrayList<>();
    private Set<Integer> metNpcIds = new HashSet<>();
    private Set<Integer> seenMonsterIds = new HashSet<>();
    @Getter private Set<Integer> nameCardList;
    @Getter private Set<Integer> flyCloakList;
    @Getter private Set<Integer> traceEffectList;
    @Getter private Set<Integer> costumeList;
    @Getter private Set<Integer> personalLineList;
    @Getter @Setter private Set<Integer> rewardedLevels;
    @Getter @Setter private Set<Integer> homeRewardedLevels;
    @Getter @Setter private Set<Integer> realmList;
    @Getter @Setter private Set<Integer> seenRealmList;
    @Getter private Set<Integer> unlockedForgingBlueprints;
    @Getter private Set<Integer> unlockedCombines;
    @Getter private Set<Integer> unlockedFurniture;
    @Getter private Set<Integer> unlockedFurnitureSuite;
    @Getter private Map<Long, ExpeditionInfo> expeditionInfo;
    @Getter private Map<Integer, Integer> unlockedRecipies;
    @Getter private List<ActiveForgeData> activeForges;
    @Getter private Map<Integer, ActiveCookCompoundData> activeCookCompounds;
    @Getter private Map<Integer, Integer> questGlobalVariables;
    /** Levels of permissions such as the ones for King Deshret's consoles, by chain ID. */
    @Getter private Map<Integer, Integer> gadgetChainLevels = new HashMap<>();
    @Getter private Map<Integer, Integer> openStates;
    @Getter @Setter private Map<Integer, Set<Integer>> unlockedSceneAreas;
    /** Map area states a quest changed with QUEST_EXEC_CHANGE_MAP_AREA_STATE, by map area id. */
    private Map<Integer, Boolean> mapAreaStates;
    @Getter @Setter private Map<Integer, Set<Integer>> unlockedScenePoints;
    // Points a quest locked again (scene id -> point ids); unlocking the point clears it.
    private Map<Integer, Set<Integer>> forceLockedScenePoints;
    // Map visibility set by quests (scene id -> point id -> visible).
    private Map<Integer, Map<Integer, Boolean>> scenePointVisibility;
    @Getter @Setter private List<Integer> chatEmojiIdList;
    @Getter private Map<Integer, PlayerInvestigation> investigations;
    @Getter private Map<Integer, PlayerInvestigationTarget> investigationTargets;

    @Transient private long nextGuid = 0;
    @Transient @Getter @Setter private int peerId;
    @Transient private World world;
    @Transient @Getter @Setter private HomeWorld curHomeWorld;
    @Transient @Getter @Setter private boolean hasSentInitPacketInHome;
    @Transient private Scene scene;
    @Transient @Getter private int weatherId = 0;
    /** Weather area last set by a quest or scene script; survives relog and restart. */
    @Getter private int persistentWeatherId = 0;
    @Getter private ClimateType persistentClimate = ClimateType.CLIMATE_SUNNY;
    @Transient @Getter private ClimateType climate = ClimateType.CLIMATE_SUNNY;
    @Transient @Getter private int areaId = 0;
    @Transient @Getter private AreaType areaType = AreaType.NONE;

    @Getter private transient AvatarStorage avatars;
    @Getter private transient Inventory inventory;
    @Getter private transient FriendsList friendsList;
    @Getter private transient MailHandler mailHandler;
    @Getter private transient AbilityManager abilityManager;
    @Getter private transient QuestManager questManager;
    @Getter private transient TowerManager towerManager;
    @Getter private transient SotSManager sotsManager;
    @Getter private transient MapMarksManager mapMarksManager;
    @Getter private transient StaminaManager staminaManager;
    @Getter private transient EnergyManager energyManager;
    @Getter private transient ResinManager resinManager;
    @Getter private transient ForgingManager forgingManager;
    @Getter private transient DeforestationManager deforestationManager;
    @Getter private transient FurnitureManager furnitureManager;
    @Getter private transient BattlePassManager battlePassManager;
	@Getter private transient DailyTaskManager dailyTaskManager;
    @Getter private transient CookingManager cookingManager;
    @Getter private transient CookingCompoundManager cookingCompoundManager;
    @Getter private transient ActivityManager activityManager;
    @Getter private transient PlayerBuffManager buffManager;
    @Getter private transient PlayerProgressManager progressManager;
    @Getter private final transient Int2LongMap itemCooldowns = new Int2LongOpenHashMap();
    @Getter private transient SatiationManager satiationManager;
    @Getter private transient TalkManager talkManager;
    @Getter private transient InvestigationManager investigationManager;
    @Getter private transient FishingManager fishingManager;
    @Getter private transient emu.grasscutter.game.stygian.StygianOnslaughtManager
            stygianOnslaughtManager;

    @Getter @Setter private transient Position lastCheckedPosition = null;

    @Getter private transient Achievements achievements;
    private PlayerProfile playerProfile;
    @Getter private TeamManager teamManager;
    private TowerData towerData;
    @Getter private PlayerGachaInfo gachaInfo;
    private PlayerCollectionRecords collectionRecordStore;
    @Getter private ArrayList<ShopLimit> shopLimit;

    @Getter private transient GameHome home;

    @Setter private boolean moonCard;
    @Getter @Setter private Date moonCardStartTime;
    @Getter @Setter private int moonCardDuration;
    @Getter @Setter private Set<Date> moonCardGetTimes;

    @Transient @Getter private boolean paused;
    @Transient @Getter @Setter private Future<?> queuedTeleport;
    @Transient @Getter @Setter private int enterSceneToken;
    @Transient @Getter @Setter private SceneLoadState sceneLoadState = SceneLoadState.NONE;
    @Transient private boolean hasSentLoginPackets;
    /** Set once the login quest list went out: earlier quest updates are part of that list. */
    @Getter @Setter @Transient private boolean questListSent;
    @Transient private long nextSendPlayerLocTime = 0;
    @Getter private transient final Int2ObjectMap<EnterHomeRequest> enterHomeRequests;

    private transient final Int2ObjectMap<CoopRequest> coopRequests;
    @Getter private transient final Queue<AttackResult> attackResults;
    @Getter private transient final InvokeHandler<CombatInvokeEntry> combatInvokeHandler;
    @Getter private transient final InvokeHandler<AbilityInvokeEntry> abilityInvokeHandler;
    @Getter private transient final InvokeHandler<AbilityInvokeEntry> clientAbilityInitFinishHandler;

    @Getter @Setter private long springLastUsed;
    private HashMap<String, MapMark> mapMarks;
    @Getter @Setter private int nextResinRefresh;
    @Getter @Setter private int resinBuyCount;
    private WeeklyBossClaimState weeklyBossClaimState;

    // Adapted from AstaPS (MeChen618/AstaPS, GPL-3.0), commit f0cbdb25
    public synchronized WeeklyBossClaimState getWeeklyBossClaimState() {
        if (weeklyBossClaimState == null) weeklyBossClaimState = new WeeklyBossClaimState();
        return weeklyBossClaimState;
    }

    @Getter @Setter private int lastDailyReset;
	@Getter @Setter private int lastBirthdayMailYear;

	@Getter private Map<Integer, Integer> blossomConsumedCamps = new HashMap<>();
    @Getter private transient MpSettingType mpSetting = MpSettingType.MpSettingType_MP_SETTING_ENTER_AFTER_APPLY;

	@Getter @Setter private int lastDailyCheckInDate;
	@Getter @Setter private int dailyCheckInDay;

    @Getter private long playerGameTime = 540000;

    @Getter private PlayerProgress playerProgress;
    @Getter private Set<Integer> activeQuestTimers;

    @Getter @Setter private ElementType mainCharacterElement = ElementType.None;

    @Getter @Setter private Map<Integer, CityInfoData> cityInfoData;
    private Map<Integer, Integer> cityReputationExp = new HashMap<>();
    /** offering id -> level (Frostbearing Tree etc.). */
    private Map<Integer, Integer> offeringLevels = new HashMap<>();
    private Set<Integer> frostbearingRewardsClaimed;
    private Map<Integer, Set<Integer>> cityReputationRewardedLevels = new HashMap<>();
    @Getter private HuntingProgress huntingProgress = new HuntingProgress();
    @Transient @Getter private HuntingManager huntingManager = new HuntingManager(this);
    @Getter @Setter private float phlogistonValue;

    @Deprecated
    @SuppressWarnings({"rawtypes", "unchecked"})
    public Player() {
        this.inventory = new Inventory(this);
        this.avatars = new AvatarStorage(this);
        this.friendsList = new FriendsList(this);
        this.mailHandler = new MailHandler(this);
        this.towerManager = new TowerManager(this);
        this.abilityManager = new AbilityManager(this);
        this.deforestationManager = new DeforestationManager(this);
        this.questManager = new QuestManager(this);
        this.buffManager = new PlayerBuffManager(this);
        this.position = new Position(GameConstants.START_POSITION);
        this.prevPos = new Position();
        this.prevPosForHome = Position.ZERO;
        this.rotation = new Position(0, 307, 0);
        this.sceneId = 3;
        this.regionId = 1;
        this.properties = new HashMap<>();
        for (PlayerProperty prop : PlayerProperty.values()) {
            if (prop.getId() < 10000) {
                continue;
            }
            this.properties.put(prop.getId(), 0);
        }

        this.gachaInfo = new PlayerGachaInfo();
        this.nameCardList = new HashSet<>();
        this.flyCloakList = new HashSet<>();
        this.traceEffectList = new HashSet<>();
        this.costumeList = new HashSet<>();
        this.personalLineList = new HashSet<>();
        this.towerData = new TowerData();
        this.collectionRecordStore = new PlayerCollectionRecords();
        this.unlockedForgingBlueprints = new HashSet<>();
        this.unlockedCombines = new HashSet<>();
        this.unlockedFurniture = new HashSet<>();
        this.unlockedFurnitureSuite = new HashSet<>();
        this.activeCookCompounds = new HashMap<>();
        this.activeForges = new ArrayList<>();
        this.unlockedRecipies = new HashMap<>();
        this.questGlobalVariables = new HashMap<>();
        this.openStates = new HashMap<>();
        this.sceneTags = new HashMap<>();
        this.unlockedSceneAreas = new HashMap<>();
        this.unlockedScenePoints = new HashMap<>();
        this.chatEmojiIdList = new ArrayList<>();
        this.playerProgress = new PlayerProgress();
        this.activeQuestTimers = new HashSet<>();
        this.cityInfoData = new HashMap<>();

        this.attackResults = new LinkedBlockingQueue<>();
        this.coopRequests = new Int2ObjectOpenHashMap<>();
        this.enterHomeRequests = new Int2ObjectOpenHashMap<>();
        this.combatInvokeHandler = new InvokeHandler(PacketCombatInvocationsNotify.class);
        this.abilityInvokeHandler = new InvokeHandler(PacketAbilityInvocationsNotify.class);
        this.clientAbilityInitFinishHandler = new InvokeHandler(PacketClientAbilityInitFinishNotify.class);

        this.birthday = new PlayerBirthday();
        this.rewardedLevels = new HashSet<>();
        this.homeRewardedLevels = new HashSet<>();
        this.seenRealmList = new HashSet<>();
        this.moonCardGetTimes = new HashSet<>();
        this.codex = new PlayerCodex(this);
        this.progressManager = new PlayerProgressManager(this);
        this.shopLimit = new ArrayList<>();
        this.expeditionInfo = new HashMap<>();
        this.mapMarksManager = new MapMarksManager(this);
        this.staminaManager = new StaminaManager(this);
        this.sotsManager = new SotSManager(this);
        this.energyManager = new EnergyManager(this);
        this.resinManager = new ResinManager(this);
        this.forgingManager = new ForgingManager(this);
        this.progressManager = new PlayerProgressManager(this);
        this.furnitureManager = new FurnitureManager(this);
        this.cookingManager = new CookingManager(this);
        this.cookingCompoundManager = new CookingCompoundManager(this);
        this.satiationManager = new SatiationManager(this);
        this.talkManager = new TalkManager(this);
        this.investigations = new HashMap<>();
        this.investigationTargets = new HashMap<>();
        this.investigationManager = new InvestigationManager(this);
	this.fishingManager = new FishingManager(this);
        this.stygianOnslaughtManager =
                new emu.grasscutter.game.stygian.StygianOnslaughtManager(this);
        setPhlogistonValue(100);
    }

    public Player(GameSession session) {
        this();

        this.account = session.getAccount();
        this.accountId = this.getAccount().getId();
        this.session = session;
        this.nickname = "Traveler";
        this.signature = "";
        this.teamManager = new TeamManager(this);
        this.birthday = new PlayerBirthday();
        this.codex = new PlayerCodex(this);

        this.applyProperties();
        this.applyStartingSceneTags();
        this.getFlyCloakList().add(140001);
        this.getNameCardList().add(210001);
        setPhlogistonValue(100);
        for(int t=0; t < 20; t++){
            this.getTraceEffectList().add(215001+t);
        }
        this.mapMarksManager = new MapMarksManager(this);
        this.staminaManager = new StaminaManager(this);
        this.sotsManager = new SotSManager(this);
        this.energyManager = new EnergyManager(this);
        this.resinManager = new ResinManager(this);
        this.deforestationManager = new DeforestationManager(this);
        this.forgingManager = new ForgingManager(this);
        this.progressManager = new PlayerProgressManager(this);
        this.furnitureManager = new FurnitureManager(this);
        this.cookingManager = new CookingManager(this);
        this.cookingCompoundManager = new CookingCompoundManager(this);
        this.satiationManager = new SatiationManager(this);
        this.investigationManager = new InvestigationManager(this);
	this.fishingManager = new FishingManager(this);
    }

    @Override
    public Player getPlayer() {
        return this;
    }
    public synchronized float addPhlogistonValue(float amount) {
        float updated = Math.max(0f, Math.min(100f, this.phlogistonValue + amount));
        if (updated != this.phlogistonValue) {
            this.phlogistonValue = updated;
            this.sendPacket(new PacketServerGlobalValueChangeNotify(this.getTeamManager().getEntity(),
                    "SGV_PlayerTeam_Phlogiston", updated));
        }
        return updated;
    }

    public void updatePlayerGameTime(long gameTime) {
        if (this.playerGameTime == gameTime) return;

        this.playerGameTime = gameTime;

        var world = this.getWorld();
        if (world != null && world.getHost() == this) {
            world.changeTime(gameTime);
        }

        this.save();
    }

    public int getUid() {
        return id;
    }

    public void setUid(int id) {
        this.id = id;
    }

    public long getNextGameGuid() {
        long nextId = ++this.nextGuid;
        return ((long) this.getUid() << 32) + nextId;
    }

    public Account getAccount() {
        if (this.account == null)
            this.account = DatabaseHelper.getAccountById(this.accountId);
        return this.account;
    }

    public String getSessionKey() {
        if (this.sessionKey == null) {

            if (this.account == null) {
                this.account = DispatchUtils.getAccountById(this.getAccountId());
            }
            if (this.account == null) return "";

            this.sessionKey = this.getAccount().getSessionKey();
        }

        return this.sessionKey;
    }

    public boolean isOnline() {
        return this.getSession() != null && this.getSession().isActive();
    }

    public GameServer getServer() {
        return this.getSession().getServer();
    }

    public synchronized World getWorld() {
        return this.world;
    }

    public synchronized void setWorld(World world) {
        this.world = world;
    }

    public synchronized Scene getScene() {
        return scene;
    }

    public synchronized void setScene(Scene scene) {
        this.scene = scene;
    }

    synchronized public void setClimate(ClimateType climate) {
        this.climate = climate;
        this.session.send(new PacketSceneAreaWeatherNotify(this));
    }

    public synchronized void setWeather(int weather) {
        this.setWeather(weather, ClimateType.CLIMATE_NONE);
    }

    public synchronized void setWeather(int weatherId, ClimateType climate) {

        if (climate == ClimateType.CLIMATE_NONE) {
            WeatherData w = GameData.getWeatherDataMap().get(weatherId);
            if (w != null) {
                climate = w.getDefaultClimate();
            }
        }
        this.weatherId = weatherId;
        this.climate = climate;
        this.session.send(new PacketSceneAreaWeatherNotify(this));
    }

    /**
     * Sets weather the way a quest or scene script does, and remembers it so the area keeps its
     * state across relog and server restart. Server-side per-scene defaults use setWeather().
     */
    public synchronized void setPersistentWeather(int weatherId, ClimateType climate) {
        this.setWeather(weatherId, climate);
        this.persistentWeatherId = this.weatherId;
        this.persistentClimate = this.climate;
    }

    /** Restores the remembered quest/script weather after login, before the weather packet. */
    public synchronized void restorePersistentWeather() {
        if (this.weatherId == 0 && this.persistentWeatherId != 0) {
            this.weatherId = this.persistentWeatherId;
            this.climate = this.persistentClimate;
        }
    }

    public void setArea(int areaId, AreaType areaType) {
        this.areaId = areaId;
        this.areaType = areaType;

        var event = new PlayerEnterAreaEvent(this);
        event.call();
    }

    public void setNickname(String nickName) {
        this.nickname = nickName;
        this.updateProfile();
    }

    public void setHeadImage(int picture) {
        this.headImage = picture;
        this.updateProfile();
        this.save();
    }

    public void setSignature(String signature) {
        this.signature = signature;
        this.updateProfile();
    }

    public void addRealmList(int realmId) {
        if (this.realmList == null) {
            this.realmList = new HashSet<>();
        } else if (this.realmList.contains(realmId)) {
            return;
        }
        this.realmList.add(realmId);

        if (realmId > 3) {
            this.sendPacket(new PacketHomeModuleUnlockNotify(realmId));
            this.getHome().onClaimReward(this);
        }
    }

    public void addSeenRealmList(int seenId) {
        if (this.seenRealmList == null) {
            this.seenRealmList = new HashSet<>();
        } else if (this.seenRealmList.contains(seenId)) {
            return;
        }
        this.seenRealmList.add(seenId);
    }

    public Optional<GameHome> tryGetHome() {
        if (this.isOnline()) {
            return Optional.ofNullable(this.home);
        }

        if (GameHome.doesHomeExist(this.getUid())) {
            this.home = GameHome.getByUid(this.getUid());
        }

        return Optional.ofNullable(this.home);
    }

    public int getExpeditionLimit() {
        final int CONST_VALUE_EXPEDITION_INIT_LIMIT = 2;
        int expeditionLimit = CONST_VALUE_EXPEDITION_INIT_LIMIT;
        var levelMap = GameData.getPlayerLevelDataMap();
        for (int i = 1; i <= this.getLevel(); i++) {
            var data = levelMap.get(i);
            if (data != null)
                expeditionLimit += data.getExpeditionLimitAdd();
        }
        return expeditionLimit;
    }

    public synchronized void rememberCoopPlayer(int uid) {
        var recent = new ArrayList<>(getRecentCoopPlayerIds());
        recent.remove(Integer.valueOf(uid));
        recent.add(0, uid);
        if (recent.size() > MAX_RECENT_COOP_PLAYERS) {
            recent.subList(MAX_RECENT_COOP_PLAYERS, recent.size()).clear();
        }
        recentCoopPlayerIds = recent;
    }

    public synchronized List<Integer> getRecentCoopPlayerIds() {
        return recentCoopPlayerIds == null ? List.of() : List.copyOf(recentCoopPlayerIds);
    }

    public synchronized boolean meetNpc(int npcId) {
        if (metNpcIds != null && metNpcIds.contains(npcId)) {
            return false;
        }
        var updatedIds = new HashSet<>(metNpcIds == null ? Set.<Integer>of() : metNpcIds);
        updatedIds.add(npcId);
        metNpcIds = updatedIds;
        return true;
    }

    public synchronized Set<Integer> getMetNpcIds() {
        return metNpcIds == null ? Set.of() : Set.copyOf(metNpcIds);
    }

    public synchronized boolean seeMonster(int monsterId) {
        if (seenMonsterIds != null && seenMonsterIds.contains(monsterId)) {
            return false;
        }
        var updatedIds = new HashSet<>(seenMonsterIds == null ? Set.<Integer>of() : seenMonsterIds);
        updatedIds.add(monsterId);
        seenMonsterIds = updatedIds;
        // Ported from AstaPS (MeChen618/AstaPS, GPL-3.0), commit ab8b7327
        try {
            PushTipsManager.of(this).onNewMonster(monsterId);
        } catch (Throwable t) {
            Grasscutter.getLogger()
                    .warn("[PushTips] new monster {} hook failed: {}", monsterId, t.toString());
        }
        return true;
    }

    public synchronized Set<Integer> getSeenMonsterIds() {
        return seenMonsterIds == null ? Set.of() : Set.copyOf(seenMonsterIds);
    }

    public Set<Integer> getUnlockedSceneAreas(int sceneId) {
        return this.unlockedSceneAreas.computeIfAbsent(sceneId, i -> new CopyOnWriteArraySet<>());
    }

    public Map<Integer, Boolean> getMapAreaStates() {
        if (this.mapAreaStates == null) this.mapAreaStates = new java.util.concurrent.ConcurrentHashMap<>();
        return this.mapAreaStates;
    }

    public Set<Integer> getUnlockedScenePoints(int sceneId) {
        return this.unlockedScenePoints.computeIfAbsent(sceneId, i -> new CopyOnWriteArraySet<>());
    }

    public synchronized Set<Integer> getForceLockedScenePoints(int sceneId) {
        if (this.forceLockedScenePoints == null) this.forceLockedScenePoints = new HashMap<>();
        return this.forceLockedScenePoints.computeIfAbsent(sceneId, i -> new CopyOnWriteArraySet<>());
    }

    public boolean isScenePointForceLocked(int sceneId, int pointId) {
        var map = this.forceLockedScenePoints;
        var locked = map == null ? null : map.get(sceneId);
        return locked != null && locked.contains(pointId);
    }

    public synchronized Map<Integer, Boolean> getScenePointVisibility(int sceneId) {
        if (this.scenePointVisibility == null) this.scenePointVisibility = new HashMap<>();
        return this.scenePointVisibility.computeIfAbsent(
                sceneId, i -> new java.util.concurrent.ConcurrentHashMap<>());
    }

    public boolean isScenePointHidden(int sceneId, int pointId) {
        var map = this.scenePointVisibility;
        var states = map == null ? null : map.get(sceneId);
        return states != null && Boolean.FALSE.equals(states.get(pointId));
    }

    public int getLevel() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_LEVEL);
    }

    public boolean setLevel(int level) {
        if (this.getLevel() == level) {
            return true;
        }

        if (this.setProperty(PlayerProperty.PROP_PLAYER_LEVEL, level)) {

            this.updateWorldLevel();
            this.updateProfile();

            this.getProgressManager().tryUnlockOpenStates();
            this.getQuestManager().onAdventureRankChanged();
            ProgressTriggers.onStateChanged(this);

            return true;
        }
        return false;
    }

    public int getExp() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_EXP);
    }

    public int getWorldLevel() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_WORLD_LEVEL);
    }

    public boolean setWorldLevel(int level) {
        if (this.setProperty(PlayerProperty.PROP_PLAYER_WORLD_LEVEL, level)) {
            if (this.world != null && this.world.getHost() == this)
                this.world.setWorldLevel(level);
            this.updateProfile();
            return true;
        }
        return false;
    }

    public int getWorldLevelLimit() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_WORLD_LEVEL_LIMIT);
    }

    public int getWorldLevelAdjustmentEndTime() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_WORLD_LEVEL_ADJUST_CD);
    }

    public int getForgePoints() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_FORGE_POINT);
    }

    public boolean setForgePoints(int value) {
        if (value == this.getForgePoints()) {
            return true;
        }

        return this.setProperty(PlayerProperty.PROP_PLAYER_FORGE_POINT, value);
    }

    private void applyProperties() {
        var withQuesting = GAME_OPTIONS.questing.enabled;

        this.setOrFetch(PlayerProperty.PROP_PLAYER_LEVEL, 1);
        this.setOrFetch(PlayerProperty.PROP_IS_SPRING_AUTO_USE, 1);
        this.setOrFetch(PlayerProperty.PROP_SPRING_AUTO_USE_PERCENT, 50);
        this.setOrFetch(PlayerProperty.PROP_IS_FLYABLE,
            withQuesting ? 0 : 1);
        this.setOrFetch(PlayerProperty.PROP_PLAYER_CAN_DIVE,
                withQuesting ? 0 : 1);
        this.setOrFetch(PlayerProperty.PROP_IS_TRANSFERABLE, 1);
        this.setOrFetch(PlayerProperty.PROP_MAX_STAMINA,
            withQuesting ? 10000 : 24000);
        this.setOrFetch(PlayerProperty.PROP_DIVE_MAX_STAMINA,
                withQuesting ? 10000 : 0);
        this.setOrFetch(PlayerProperty.PROP_PLAYER_RESIN, 200);

        this.setProperty(PlayerProperty.PROP_CUR_PERSIST_STAMINA,
            this.getProperty(PlayerProperty.PROP_MAX_STAMINA));
        this.setProperty(PlayerProperty.PROP_DIVE_CUR_STAMINA,
                this.getProperty(PlayerProperty.PROP_DIVE_MAX_STAMINA));
    }

    private void applyStartingSceneTags() {
        GameData.getSceneTagDataMap().values().stream()
                .filter(sceneTag -> sceneTag.isDefaultValid())
                .forEach(sceneTag -> {
                    if (this.getSceneTags().get(sceneTag.getSceneId()) == null) {
                        this.getSceneTags().put(sceneTag.getSceneId(), new HashSet<>());
                    }
                    this.getSceneTags().get(sceneTag.getSceneId()).add(sceneTag.getId());
                });
    }

    private void setOrFetch(PlayerProperty property, int defaultValue) {
        var exists = this.properties.containsKey(property.getId());
        if (exists) exists = this.getProperty(property) != 0;
        this.setProperty(property, exists ? this.getProperty(property)
            : defaultValue, false);
    }

    public int getPrimogems() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_HCOIN);
    }

    public boolean setPrimogems(int primogem) {
        return this.setProperty(PlayerProperty.PROP_PLAYER_HCOIN, primogem);
    }

    public int getMora() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_SCOIN);
    }

    public boolean setMora(int mora) {
        return this.setProperty(PlayerProperty.PROP_PLAYER_SCOIN, mora);
    }

    public int getCrystals() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_MCOIN);
    }

    public boolean setCrystals(int crystals) {
        return this.setProperty(PlayerProperty.PROP_PLAYER_MCOIN, crystals);
    }

    public int getHomeCoin() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_HOME_COIN);
    }

    public boolean setHomeCoin(int coin) {
        return this.setProperty(PlayerProperty.PROP_PLAYER_HOME_COIN, coin);
    }

    private int getExpRequired(int level) {
        PlayerLevelData levelData = GameData.getPlayerLevelDataMap().get(level);
        return levelData != null ? levelData.getExp() : 0;
    }

    private float getExpModifier() {
        return GAME_OPTIONS.rates.adventureExp;
    }

    public void earnExp(int exp) {
        addExpDirectly((int) (exp * getExpModifier()));
    }

    public void addExpDirectly(int gain) {
        int currentExp = getExp();
        int exp = (int) Math.min((long) currentExp + gain, Integer.MAX_VALUE);
        int level = getLevel();
        int reqExp = getExpRequired(level);

        var changeReason =
            PropChangeReason.PropChangeReason_PROP_CHANGE_PLAYER_ADD_EXP;

        while (exp >= reqExp && reqExp > 0 && level < this.getAdventureRankLimit()) {
            exp -= reqExp;
            level += 1;
            reqExp = getExpRequired(level);

            // Set level each time to allow level-up specific logic to run.
            if (!this.setLevel(level)) return;

            // This ensures the number of gained exp is correct
            // when the remaining exp is lower than the previous exp.
            this.sendPacket(
                new PacketPlayerPropChangeReasonNotify(
                        this,
                        PlayerProperty.PROP_PLAYER_LEVEL,
                        level - 1,
                        level,
                        changeReason));

            changeReason =
                    PropChangeReason.PropChangeReason_PROP_CHANGE_AVATAR_UPGRADE;
        }

        if (this.setProperty(PlayerProperty.PROP_PLAYER_EXP, exp)) {
            this.sendPacket(
                    new PacketPlayerPropChangeReasonNotify(
                            this,
                            PlayerProperty.PROP_PLAYER_EXP,
                            currentExp,
                            exp,
                            changeReason));
        }
    }

    private void updateWorldLevel() {
        int currentWorldLevel = this.getWorldLevel();
        int currentLevel = this.getLevel();

        var lock = this.getUnlockedPlayerLevelLock();
        int newWorldLevel = lock == null ? getWorldLevelByRank(currentLevel) : lock.getWorldLevel();

        int previousLimit = this.getWorldLevelLimit();
        boolean lowered = previousLimit >= 3 && currentWorldLevel == previousLimit - 1;
        if (previousLimit != newWorldLevel) {
            this.setProperty(PlayerProperty.PROP_PLAYER_WORLD_LEVEL_LIMIT, newWorldLevel);
        }
        int effectiveLevel = lowered && newWorldLevel >= 3 ? newWorldLevel - 1 : newWorldLevel;
        if (effectiveLevel != currentWorldLevel) {
            this.setWorldLevel(effectiveLevel);
        }
    }

    private static int getWorldLevelByRank(int level) {
        return (level >= 58) ? 9 :
                (level >= 55) ? 8 :
                    (level >= 50) ? 7 :
                        (level >= 45) ? 6 :
                            (level >= 40) ? 5 :
                                (level >= 35) ? 4 :
                                    (level >= 30) ? 3 :
                                        (level >= 25) ? 2 :
                                            (level >= 20) ? 1 :
                                                0;

    }

    private PlayerLevelLockData getUnlockedPlayerLevelLock() {
        var locks = GameData.getPlayerLevelLockDataMap();
        var unlocked = locks.get(0);
        if (unlocked == null) {
            return null;
        }

        int rank = this.getLevel();
        for (int worldLevel = 1; worldLevel <= PlayerProperty.PROP_PLAYER_WORLD_LEVEL.getMax(); worldLevel++) {
            var next = locks.get(worldLevel);
            if (next == null || rank < next.getUnlockPlayerLevel()) {
                break;
            }
            if (next.getUnlockMainQuestId() != 0) {
                int questRank = next.getUnlockPlayerLevel() > 0
                        ? next.getUnlockPlayerLevel()
                        : unlocked.getPlayerLevelUpperLimit();
                var quest = this.getQuestManager().getMainQuestById(next.getUnlockMainQuestId());
                // Preserve ranks that already exceeded a previously unenforced rank cap.
                boolean passedLegacyCap = next.getUnlockPlayerLevel() == 0 && rank > questRank;
                if (rank < questRank || (!passedLegacyCap && (quest == null || !quest.isFinished()))) {
                    break;
                }
            }
            unlocked = next;
        }
        return unlocked;
    }

    private int getAdventureRankLimit() {
        var lock = this.getUnlockedPlayerLevelLock();
        return lock == null || lock.getPlayerLevelUpperLimit() <= 0
                ? PlayerProperty.PROP_PLAYER_LEVEL.getMax()
                : lock.getPlayerLevelUpperLimit();
    }

    public void onAscensionQuestFinished(int questId) {
        if (GameData.getPlayerLevelLockDataMap().values().stream()
                .noneMatch(lock -> lock.getUnlockMainQuestId() == questId)) {
            return;
        }
        this.updateWorldLevel();
        this.addExpDirectly(0);
        this.save();
    }

    private void updateProfile() {
        getProfile().syncWithCharacter(this);
    }

    public boolean isFirstLoginEnterScene() {
        return !this.hasSentLoginPackets;
    }

    public TowerData getTowerData() {
        if (towerData == null) {

            towerData = new TowerData();
        }
        return towerData;
    }

    public void onEnterRegion(SceneRegion region) {
        var enterRegionName = "ENTER_REGION_" + region.config_id;
        this.getQuestManager().forEachActiveQuest(quest -> {
            if (quest.getTriggerData() != null &&
                quest.getTriggers().containsKey(enterRegionName) &&
                region.getGroupId() == quest.getTriggerData().get(enterRegionName).getGroupId()) {

                if (!Boolean.TRUE.equals(quest.getTriggers().put(enterRegionName, true))) {
                    this.getSession().send(new PacketServerCondMeetQuestListUpdateNotify());
                    this.getQuestManager().queueEvent(QuestContent.QUEST_CONTENT_TRIGGER_FIRE,
                        quest.getTriggerData().get(enterRegionName).getId(), 0);
                }
            }
        });

    }

    public void onLeaveRegion(SceneRegion region) {
        var leaveRegionName = "LEAVE_REGION_" + region.config_id;
        this.getQuestManager().forEachActiveQuest(quest -> {
            if (quest.getTriggers().containsKey(leaveRegionName) &&
                region.getGroupId() == quest.getTriggerData().get(leaveRegionName).getGroupId()) {

                if (!Boolean.TRUE.equals(quest.getTriggers().put(leaveRegionName, true))) {
                    this.getSession().send(new PacketServerCondMeetQuestListUpdateNotify());
                    this.getQuestManager().queueEvent(QuestContent.QUEST_CONTENT_TRIGGER_FIRE,
                        quest.getTriggerData().get(leaveRegionName).getId(), 0);
                }
            }
        });
    }

    public PlayerProfile getProfile() {
        if (this.playerProfile == null) {
            this.playerProfile = new PlayerProfile(this);
        }
        return playerProfile;
    }

    public boolean setProperty(PlayerProperty prop, boolean value) {
        return setPropertyWithSanityCheck(prop, value ? 1 : 0, true);
    }

    public boolean setProperty(PlayerProperty prop, int value) {
        return setPropertyWithSanityCheck(prop, value, true);
    }

    public boolean setProperty(PlayerProperty prop, int value, boolean sendPacket) {
        return setPropertyWithSanityCheck(prop, value, sendPacket);
    }

    public int getProperty(PlayerProperty prop) {
        return getProperties().get(prop.getId());
    }

    public synchronized Int2ObjectMap<CoopRequest> getCoopRequests() {
        return coopRequests;
    }

    public void setNameCardId(int nameCardId) {
        this.nameCardId = nameCardId;
        this.updateProfile();
    }

    public void setMainCharacterId(int mainCharacterId) {
        if (this.mainCharacterId != 0) {
            return;
        }
        this.mainCharacterId = mainCharacterId;
    }

    public int getClientTime() {
        return session.getClientTime();
    }

    public long getLastPingTime() {
        return session.getLastPingTime();
    }

    public void setPaused(boolean newPauseState) {
        var oldPauseState = this.paused;
        this.paused = newPauseState;

        if (newPauseState && !oldPauseState) {
            this.onPause();
        } else if (oldPauseState && !newPauseState) {
            this.onUnpause();
        }
    }

    public boolean isInMultiplayer() {
        return this.getWorld() != null && this.getWorld().isMultiplayer();
    }

    public boolean inMoonCard() {
        return moonCard;
    }

    public void addMoonCardDays(int days) {
        this.moonCardDuration += days;
    }

    public int getMoonCardRemainDays() {
        Calendar remainCalendar = Calendar.getInstance();
        remainCalendar.setTime(moonCardStartTime);
        remainCalendar.add(Calendar.DATE, moonCardDuration);
        Date theLastDay = remainCalendar.getTime();
        Date now = DateHelper.onlyYearMonthDay(new Date());
        return (int) ((theLastDay.getTime() - now.getTime()) / (24 * 60 * 60 * 1000));
    }

    public boolean rechargeMoonCard() {
        if (this.moonCardDuration > 150) return false;
        inventory.addItem(new GameItem(203, 300));
        if (!moonCard) {
            moonCard = true;
            Date now = new Date();
            moonCardStartTime = DateHelper.onlyYearMonthDay(now);
            moonCardDuration = 30;
        } else {
            moonCardDuration += 30;
        }
        moonCardGetTimes.add(moonCardStartTime);
        return true;
    }

    public void getTodayMoonCard() {
        if (!moonCard) {
            return;
        }
        Date now = DateHelper.onlyYearMonthDay(new Date());
        if (moonCardGetTimes.contains(now)) {
            return;
        }
        Date stopTime = new Date();
        Calendar stopCalendar = Calendar.getInstance();
        stopCalendar.setTime(stopTime);
        stopCalendar.add(Calendar.DATE, moonCardDuration);
        stopTime = stopCalendar.getTime();
        if (now.after(stopTime)) {
            moonCard = false;
            return;
        }
        moonCardGetTimes.add(now);
        addMoonCardDays(1);
        GameItem item = new GameItem(201, 90);
        getInventory().addItem(item, ActionReason.BlessingRedeemReward);
        session.send(new PacketCardProductRewardNotify(getMoonCardRemainDays()));
    }

    public ExpeditionInfo addExpeditionInfo(long avatarGuid, int expId, int hourTime, int startTime) {
        ExpeditionInfo exp = new ExpeditionInfo();
        exp.setExpId(expId);
        exp.setHourTime(hourTime);
        exp.setState(1);
        exp.setStartTime(startTime);
        this.getServer().getExpeditionSystem().applyPassives(this.getAvatars().getAvatarByGuid(avatarGuid), exp);
        expeditionInfo.put(avatarGuid, exp);
        return exp;
    }

    public void removeExpeditionInfo(long avatarGuid) {
        expeditionInfo.remove(avatarGuid);
    }

    public ExpeditionInfo getExpeditionInfo(long avatarGuid) {
        return expeditionInfo.get(avatarGuid);
    }

    public ShopLimit getGoodsLimit(int goodsId) {
        Optional<ShopLimit> shopLimit = this.shopLimit.stream().filter(x -> x.getShopGoodId() == goodsId).findFirst();
        if (shopLimit.isEmpty())
            return null;
        return shopLimit.get();
    }

    public void addShopLimit(int goodsId, int boughtCount, int nextRefreshTime, int now) {
        ShopLimit target = getGoodsLimit(goodsId);
        if (target != null) {
            target.setHasBoughtInPeriod(target.getBoughtInCurrentPeriod(now) + boughtCount);
            target.setHasBought(target.getHasBought() + boughtCount);
            target.setNextRefreshTime(nextRefreshTime);
        } else {
            ShopLimit sl = new ShopLimit();
            sl.setShopGoodId(goodsId);
            sl.setHasBought(boughtCount);
            sl.setHasBoughtInPeriod(boughtCount);
            sl.setNextRefreshTime(nextRefreshTime);
            getShopLimit().add(sl);
        }
        this.save();
    }

    public boolean hasSentLoginPackets() {
        return hasSentLoginPackets;
    }

    public void addAvatar(Avatar avatar, boolean addToCurrentTeam) {
        boolean result = getAvatars().addAvatar(avatar);

        if (result) {

            getAvatars().addStartingWeapon(avatar);

            if (hasSentLoginPackets()) {

                avatar.recalcStats();

                boolean addedToTeam = addToCurrentTeam && this.getTeamManager().canAddAvatarToCurrentTeam();
                sendPacket(new PacketAvatarAddNotify(avatar, addedToTeam));
                if (addedToTeam) {
                    // SB-25: only add when the team has room, so a quest grant cannot push it past the cap
                    this.getTeamManager().addAvatarToCurrentTeam(avatar);
                }
            }

            new PlayerObtainAvatarEvent(this.getPlayer(), avatar).call();
        } else {

        }
    }

    public void addAvatar(Avatar avatar) {
        addAvatar(avatar, true);
    }

    public void addAvatar(int avatarId) {

        addAvatar(new Avatar(avatarId), true);
    }

    public void addFlycloak(int flycloakId) {
        this.getFlyCloakList().add(flycloakId);
        this.sendPacket(new PacketAvatarGainFlycloakNotify(flycloakId));
    }

    public void addCostume(int costumeId) {
        this.getCostumeList().add(costumeId);
        this.sendPacket(new PacketAvatarGainCostumeNotify(costumeId));
    }

    public void addTraceEffect(int traceEffectId) {
        this.getTraceEffectList().add(traceEffectId);
        this.sendPacket(new PacketAvatarGainTraceEffectNotify(traceEffectId));
        this.save();
    }

    public int getCostumeFrom(int avatarId) {
        var avatars = this.getAvatars();
        avatars.loadFromDatabase();
        var avatar = avatars.getAvatarById(avatarId);
        return avatar == null ? 0 : avatar.getCostume();
    }

    public void addPersonalLine(int personalLineId) {
        this.getPersonalLineList().add(personalLineId);
        session.getPlayer().getQuestManager().queueEvent(QuestCond.QUEST_COND_PERSONAL_LINE_UNLOCK, personalLineId);
    }

    public void addNameCard(int nameCardId) {
        this.getNameCardList().add(nameCardId);
        this.sendPacket(new PacketUnlockNameCardNotify(nameCardId));
    }

    public void setNameCard(int nameCardId) {
        if (!this.getNameCardList().contains(nameCardId)) {
            return;
        }

        this.setNameCardId(nameCardId);

        this.sendPacket(new PacketSetNameCardRsp(nameCardId));
    }

    public void dropMessage(Object message) {
        this.getServer().getChatSystem().sendPrivateMessageFromServer(getUid(), message.toString());
    }

    public void sendMessage(Player sender, Object message) {
        this.getServer().getChatSystem().sendPrivateMessage(sender, this.getUid(), message.toString());
    }

    public List<Mail> getAllMail() {
        return this.getMailHandler().getMail();
    }

    public void sendMail(Mail message) {
        this.getMailHandler().sendMail(message);
    }

    public boolean deleteMail(int mailId) {
        return this.getMailHandler().deleteMail(mailId);
    }

    public Mail getMail(int index) {
        return this.getMailHandler().getMailById(index);
    }

    public int getMailId(Mail message) {
        return this.getMailHandler().getMailIndex(message);
    }

    public boolean replaceMailByIndex(int index, Mail message) {
        return this.getMailHandler().replaceMailByIndex(index, message);
    }

    public void interactWith(int gadgetEntityId, GadgetInteractReq interactReq) {
        GameEntity target = getScene().getEntityById(gadgetEntityId);

        if (target == null) {
            // Entity already gone (e.g. picked up twice): reply with a failure instead of
            // silence so the client releases its interact lock right away.
            this.sendPacket(
                    new PacketGadgetInteractRsp(
                            gadgetEntityId,
                            interactReq.getGadgetId(),
                            emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType.InteractType_INTERACT_NONE,
                            emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.RET_ENTITY_NOT_EXIST_VALUE));
            // Also take it off this player's screen, or it stays there and can't be picked up.
            this.sendPacket(
                    new emu.grasscutter.server.packet.send.PacketSceneEntityDisappearNotify(
                            gadgetEntityId,
                            emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType.VisionType_VISION_REMOVE));
            return;
        }

        // Diagnostics: what was interacted with, and where (to find objects again from the log).
        Grasscutter.getLogger()
                .info(
                        "Interact: {} {} (config {}, group {}) at {} - player {} at {} in scene {}",
                        target.getClass().getSimpleName(),
                        target instanceof emu.grasscutter.game.entity.EntityGadget g
                                ? g.getGadgetId()
                                : target instanceof emu.grasscutter.game.entity.EntityItem drop
                                        ? drop.getItemData().getId()
                                        : 0,
                        target.getConfigId(),
                        target.getGroupId(),
                        target.getPosition(),
                        this.getUid(),
                        this.getPosition(),
                        this.getSceneId());

        var host = this.getScene().getWorld().getHost();
        if (host != null && host.getHuntingManager().isClueGadget(target)) {
            if (host == this && this.getPosition().computeDistance(target.getPosition()) <= 8) {
                target.onInteract(this, interactReq);
                if (this.getScene().getEntityById(gadgetEntityId) == null) {
                    this.getHuntingManager().onEntityFinished(target);
                }
            } else {
                this.sendPacket(new PacketGadgetInteractRsp(gadgetEntityId, interactReq.getGadgetId(),
                        emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType.InteractType_INTERACT_NONE,
                        emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.RET_FAIL_VALUE));
            }
            return;
        }

        target.onInteract(this, interactReq);
    }

    public void onPause() {
        getStaminaManager().stopSustainedStaminaHandler();
    }

    public void onUnpause() {
        getStaminaManager().startSustainedStaminaHandler();
    }

    /**
     * Tells the client which Adventure Rank rewards are taken: exactly the ones the player claimed,
     * as the official server does. (Katheryne stays closed until the Guild introduction is done,
     * see HandlerNpcTalkReq; marking unclaimed rewards as taken stuck in the client afterwards.)
     */
    public void sendLevelRewardState() {
        this.sendPacket(new PacketPlayerLevelRewardUpdateNotify(rewardedLevels));
    }

    public void sendPacket(BasePacket packet) {
        this.getSession().send(packet);
    }

    public OnlinePlayerInfo getOnlinePlayerInfo() {
        OnlinePlayerInfo.Builder onlineInfo = OnlinePlayerInfo.newBuilder()
            .setUid(this.getUid())
            .setNickname(this.getNickname())
            .setPlayerLevel(this.getLevel())
            .setMpSettingType(this.getMpSetting())
            .setNameCardId(this.getNameCardId())
            .setSignature(this.getSignature())
            .setProfilePicture(ProfilePictureUtils.buildProfilePicture(this));

        if (this.getWorld() != null) {
            onlineInfo.setCurPlayerNumInWorld(getWorld().getPlayerCount());
        } else {
            onlineInfo.setCurPlayerNumInWorld(1);
        }

        return onlineInfo.build();
    }

    public void setBirthday(int d, int m) {
        this.birthday = new PlayerBirthday(d, m);
        this.updateProfile();
    }

    public boolean hasBirthday() {
        return this.birthday.getDay() > 0;
    }

    public SocialDetail.Builder getSocialDetail() {
        List<SocialShowAvatarInfoOuterClass.SocialShowAvatarInfo> socialShowAvatarInfoList = new ArrayList<>();
        if (this.isOnline()) {
            if (this.getShowAvatarList() != null) {
                for (int avatarId : this.getShowAvatarList()) {
                    socialShowAvatarInfoList.add(
                        socialShowAvatarInfoList.size(),
                        SocialShowAvatarInfoOuterClass.SocialShowAvatarInfo.newBuilder()
                            .setAvatarId(avatarId)
                            .setLevel(getAvatars().getAvatarById(avatarId).getLevel())
                            .setCostumeId(getAvatars().getAvatarById(avatarId).getCostume())
                            .setTalentLevel(getAvatars().getAvatarById(avatarId).getTalentIdList().size())
                            .build()
                    );
                }
            }
        } else {
            List<Integer> showAvatarList = DatabaseHelper.getPlayerByUid(id).getShowAvatarList();
            AvatarStorage avatars = DatabaseHelper.getPlayerByUid(id).getAvatars();
            avatars.loadFromDatabase();
            if (showAvatarList != null) {
                for (int avatarId : showAvatarList) {
                    socialShowAvatarInfoList.add(
                        socialShowAvatarInfoList.size(),
                        SocialShowAvatarInfoOuterClass.SocialShowAvatarInfo.newBuilder()
                            .setAvatarId(avatarId)
                            .setLevel(avatars.getAvatarById(avatarId).getLevel())
                            .setCostumeId(avatars.getAvatarById(avatarId).getCostume())
                            .setTalentLevel(avatars.getAvatarById(avatarId).getTalentIdList().size())
                            .build()
                    );
                }
            }
        }

        return SocialDetail.newBuilder()
            .setUid(this.getUid())
            .setProfilePicture(ProfilePictureUtils.buildProfilePicture(this))
            .setNickname(this.getNickname())
            .setSignature(this.getSignature())
            .setLevel(this.getLevel())
            .setBirthday(this.getBirthday().getFilledProtoWhenNotEmpty())
            .setWorldLevel(this.getWorldLevel())
            .setNameCardId(this.getNameCardId())
            .setIsShowAvatar(this.isShowAvatars())
            .setIsShowConstellationNum(this.isShowConstellationNum())
            .addAllShowAvatarInfoList(socialShowAvatarInfoList)
            .addAllShowNameCardIdList(this.getShowNameCardInfoList())
            .setFinishAchievementNum(this.getFinishedAchievementNum())
            .setFriendEnterHomeOptionValue(this.getHome() == null ? 0 : this.getHome().getEnterHomeOption());
    }

    public int getFinishedAchievementNum() {
        return Achievements.getByPlayer(this).getFinishedAchievementNum();
    }

    public List<ShowAvatarInfoOuterClass.ShowAvatarInfo> getShowAvatarInfoList() {
        List<ShowAvatarInfoOuterClass.ShowAvatarInfo> showAvatarInfoList = new ArrayList<>();

        Player player;
        boolean shouldRecalc;
        if (this.isOnline()) {
            player = this;
            shouldRecalc = false;
        } else {
            player = DatabaseHelper.getPlayerByUid(id);
            player.getAvatars().loadFromDatabase();
            player.getInventory().loadFromDatabase();
            shouldRecalc = true;
        }

        List<Integer> showAvatarList = player.getShowAvatarList();
        AvatarStorage avatars = player.getAvatars();
        if (showAvatarList != null) {
            for (int avatarId : showAvatarList) {
                Avatar avatar = avatars.getAvatarById(avatarId);
                if (shouldRecalc) {
                    avatar.recalcStats();
                }
                showAvatarInfoList.add(avatar.toShowAvatarInfoProto());
            }
        }
        return showAvatarInfoList;
    }

    public List<Integer> getShowNameCardInfoList() {
        List<Integer> info = this.getShowNameCardList();
        return info == null ? new ArrayList<>() : info;
    }

    public PlayerWorldLocationInfoOuterClass.PlayerWorldLocationInfo getWorldPlayerLocationInfo() {
        return PlayerWorldLocationInfoOuterClass.PlayerWorldLocationInfo.newBuilder()
            .setSceneId(this.getSceneId())
            .setPlayerLoc(this.getPlayerLocationInfo())
            .build();
    }

    public PlayerLocationInfo getPlayerLocationInfo() {
        return PlayerLocationInfo.newBuilder()
            .setUid(this.getUid())
            .setPos(this.getPosition().toProto())
            .setRot(this.getRotation().toProto())
            .build();
    }

    public void loadBattlePassManager() {
        if (this.battlePassManager != null) return;
        this.battlePassManager = DatabaseHelper.loadBattlePass(this);
        this.battlePassManager.getMissions().values().removeIf(mission -> mission.getData() == null);
    }

	public void loadDailyTaskManager() {
		if (this.dailyTaskManager != null) {
			return;
		}

		this.dailyTaskManager = DatabaseHelper.loadDailyTaskManager(this);
	}

    public PlayerCollectionRecords getCollectionRecordStore() {
        if (this.collectionRecordStore == null) {
            this.collectionRecordStore = new PlayerCollectionRecords();
        }
        return collectionRecordStore;
    }

    public Map<String, MapMark> getMapMarks() {
        if (this.mapMarks == null) {
            this.mapMarks = new HashMap<String, MapMark>();
        }
        return mapMarks;
    }

    private boolean expireCoopRequest(CoopRequest req) {
        if (!req.isExpired()) return false;
        req.getRequester().sendPacket(new PacketPlayerApplyEnterMpResultNotify(
            this,
            false,
            ReasonOuterClass.Reason.Reason_SYSTEM_JUDGE));
        return true;
    }

    private boolean expireEnterHomeRequest(EnterHomeRequest req) {
        return this.expireEnterHomeRequest(req, false);
    }

    private boolean expireEnterHomeRequest(EnterHomeRequest req, boolean force) {
        if (!req.isExpired() && !force) return false;
        req.getRequester().sendPacket(new PacketPlayerApplyEnterHomeResultNotify(
            this.getUid(),
            this.getNickname(),
            false,
            PlayerApplyEnterHomeResultNotifyOuterClass.PlayerApplyEnterHomeResultNotify.Reason.SYSTEM_JUDGE));
        req.getRequester().sendPacket(new PacketTryEnterHomeRsp());
        return true;
    }

    public synchronized void onTick() {
        this.portableWaypoint.expire(this);
        this.damageTracker.onTick();

	// Process any queued attack results
        while (!this.getAttackResults().isEmpty()) {
            AttackResult result = this.getAttackResults().poll();
            if (this.getScene() != null && result != null) {
                this.getScene().handleAttack(result);
            }
        }

        long pingAge = System.currentTimeMillis() - this.getLastPingTime();
        if (pingAge > 60000) {
            this.getSession().drop();
            return;
        }

        this.getCoopRequests().values().removeIf(this::expireCoopRequest);

        this.getEnterHomeRequests().values().removeIf(this::expireEnterHomeRequest);

        this.getBuffManager().onTick();
        this.getHuntingManager().tick();

        if (this.getWorld() != null) {

            this.sendPacket(new PacketWorldPlayerRTTNotify(this.getWorld()));

            long time = System.currentTimeMillis();
            if (this.getWorld().isMultiplayer() && this.getScene() != null && time > nextSendPlayerLocTime) {
                this.sendPacket(new PacketWorldPlayerLocationNotify(this.getWorld()));
                this.sendPacket(new PacketScenePlayerLocationNotify(this.getScene()));
                this.resetSendPlayerLocTime();
            }
        }

        this.doDailyReset();
        this.getDailyTaskManager().resetDailyTasksForNewDay();

        var timeNow = Utils.getCurrentSeconds();
        var needNotify = false;
        for (ExpeditionInfo e : expeditionInfo.values()) {
            if (e.getState() == 1) {
                if (timeNow - e.getStartTime() >= e.getDurationSeconds()) {
                    e.setState(2);
                    needNotify = true;
                }
            }
        }
        if (needNotify) {
            this.save();
            this.sendPacket(new PacketAvatarExpeditionDataNotify(this.getExpeditionInfo()));
        }

        this.getForgingManager().sendPlayerForgingUpdate();

        this.getResinManager().rechargeResin();

        this.getSatiationManager().reduceSatiation();

        this.getHome().updateHourlyResources(this);

        this.getQuestManager().onTick();
    }

    private synchronized void doDailyReset() {

        int currentTime = Utils.getCurrentSeconds();
        this.getBattlePassManager().refreshMissions(currentTime);

        var currentDate = LocalDate.ofInstant(Instant.ofEpochSecond(currentTime), ZoneId.systemDefault());
        var lastResetDate = LocalDate.ofInstant(Instant.ofEpochSecond(this.getLastDailyReset()), ZoneId.systemDefault());

        if (!currentDate.isAfter(lastResetDate)) {
            return;
        }

        this.setForgePoints(PlayerProperty.PROP_PLAYER_FORGE_POINT.getMax());

        this.setResinBuyCount(0);

		BirthdayMailSystem.checkAndSend(this, currentDate);

		this.setLastDailyReset(currentTime);

		this.save();
    }

    public void resetSendPlayerLocTime() {
        this.nextSendPlayerLocTime = System.currentTimeMillis() + 5000;
    }

	@PostLoad
	private void onLoad() {
		// Players saved before NRE persistence was added will not have this field.
		if (this.lunchBoxSlotMaterialMap == null) {
			this.lunchBoxSlotMaterialMap = new HashMap<>();
		}
		// Players saved before the ley line outcrop reset existed will not have this one either.
		if (this.blossomConsumedCamps == null) {
			this.blossomConsumedCamps = new HashMap<>();
		}
		this.getCodex().setPlayer(this);
		this.getProgressManager().setPlayer(this);
		this.getTeamManager().setPlayer(this);
	}

    public void save() {
        DatabaseHelper.savePlayer(this);
    }

    public int getOfferingLevel(int offeringId) {
        // Level 1 is the free base level in OfferingLevelUpExcelConfigData, so an offering starts there.
        int base = GameData.getOfferingLevelUpData(offeringId, 1) != null ? 1 : 0;
        return this.offeringLevels == null ? base : this.offeringLevels.getOrDefault(offeringId, base);
    }

    public void setOfferingLevel(int offeringId, int level) {
        if (offeringId == FrostbearingTree.OFFERING_ID) getFrostbearingRewardsClaimed();
        if (this.offeringLevels == null) this.offeringLevels = new HashMap<>();
        this.offeringLevels.put(offeringId, level);
    }

    public Map<Integer, Integer> getOfferingLevels() {
        if (this.offeringLevels == null) this.offeringLevels = new HashMap<>();
        return this.offeringLevels;
    }

    public Set<Integer> getFrostbearingRewardsClaimed() {
        if (this.frostbearingRewardsClaimed == null) {
            this.frostbearingRewardsClaimed = new TreeSet<>();
            // Older saves got each upgrade's reward as soon as they offered. Level 1 was free
            // and its reward was never granted by the upgrade handler.
            int treeLevel = getOfferingLevel(FrostbearingTree.OFFERING_ID);
            for (int level = 2; level <= treeLevel; level++) this.frostbearingRewardsClaimed.add(level);
        }
        return this.frostbearingRewardsClaimed;
    }

    public int getCityReputationExp(int cityId) {
        return this.cityReputationExp.getOrDefault(cityId, 0);
    }

    public void addCityReputationExp(int cityId, int amount) {
        int previousLevel = CityReputation.forPlayer(this, cityId).level();
        this.cityReputationExp.merge(cityId, amount, Integer::sum);
        int level = CityReputation.forPlayer(this, cityId).level();
        if (level > previousLevel) {
            this.sendPacket(new PacketCityReputationLevelupNotify(cityId, level));
        }
    }

    public Set<Integer> getCityReputationRewardedLevels(int cityId) {
        return this.cityReputationRewardedLevels.computeIfAbsent(cityId, ignored -> new HashSet<>());
    }

    public void loadFromDatabase() {
        if (this.cityReputationRewardedLevels == null) {
            this.cityReputationRewardedLevels = new HashMap<>();
        }
        if (this.cityReputationExp == null) {
            this.cityReputationExp = new HashMap<>();
        }
        if (this.huntingProgress == null) {
            this.huntingProgress = new HuntingProgress();
        }
        if (this.huntingManager == null) {
            this.huntingManager = new HuntingManager(this);
        }

        if (this.getTeamManager() == null) {
            this.teamManager = new TeamManager(this);
        }
        // Transient manager: Gson skips it when restoring a character, so re-create it for
        // players saved before Stygian Onslaught existed. Without it the activity handler falls
        // back to a generic ActivityInfo and the client shows the event page as closed.
        if (this.getStygianOnslaughtManager() == null) {
            this.stygianOnslaughtManager =
                    new emu.grasscutter.game.stygian.StygianOnslaughtManager(this);
        }
        if (this.getCodex() == null) {
            this.codex = new PlayerCodex(this);
        }
        if (this.getProfile().getUid() == 0) {
            this.getProfile().syncWithCharacter(this);
        }

        var runner = Grasscutter.getThreadPool();
        // Adapted from AstaPS (MeChen618/AstaPS, GPL-3.0), commit 75c773b4
        var achievementsLoad = runner.submit(() -> this.achievements = Achievements.getByPlayer(this));

        runner.submit(this.getAvatars()::loadFromDatabase);
        runner.submit(this.getInventory()::loadFromDatabase);

        runner.submit(this.getFriendsList()::loadFromDatabase);
        runner.submit(this.getMailHandler()::loadFromDatabase);
        runner.submit(this::loadBattlePassManager);

        // Login uses the saved quest list to decide whether to start the prologue.
        this.getQuestManager().loadFromDatabase();

        Utils.waitFor(() -> this.getAvatars().isLoaded() && this.getInventory().isLoaded());
        // Login uses the achievements right after loading, so wait for them to finish.
        try {
            achievementsLoad.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            Grasscutter.getLogger()
                    .error("Could not load the achievements of uid {}", this.getUid(), e.getCause());
            this.achievements = Achievements.unreadable(this.getUid());
        }

		this.loadDailyTaskManager();

		this.getPlayerProgress().setPlayer(this);
    }

	private void migrateWidgetQuickSlots() {
		boolean changed = false;

		if (this.widgetQuickSlotList == null) {
			this.widgetQuickSlotList = new ArrayList<>();
			changed = true;
		}

		/*
		 * REL7.0 uses exactly four quickswap positions.
		 */
		if (this.widgetQuickSlotList.size() > 4) {
			this.widgetQuickSlotList =
					new ArrayList<>(
							this.widgetQuickSlotList.subList(0, 4));

			changed = true;
		}

		while (this.widgetQuickSlotList.size() < 4) {
			this.widgetQuickSlotList.add(0);
			changed = true;
		}

		/*
		 * current_slot_num is zero-based.
		 */
		if (this.widgetQuickSlotCurrentSlotNum < 0
				|| this.widgetQuickSlotCurrentSlotNum >= 4) {
			this.widgetQuickSlotCurrentSlotNum = 0;
			changed = true;
		}

		int selectedMaterialId =
				this.widgetQuickSlotList.get(
						this.widgetQuickSlotCurrentSlotNum);

		/*
		 * Repair databases produced by the previous broken implementation.
		 *
		 * Prefer the actual material stored in the selected quickswap
		 * position, because the client-provided quickswap list is now our
		 * authoritative source.
		 */
		if (selectedMaterialId > 0) {
        if (this.widgetId != selectedMaterialId) {
            this.widgetId = selectedMaterialId;
            changed = true;
        }
    } else if (this.widgetId > 0) {
        /*
         * Old player with a widgetId but no entry in the selected slot:
         * preserve that existing gadget instead of losing it.
         */
        this.widgetQuickSlotList.set(
                this.widgetQuickSlotCurrentSlotNum,
                this.widgetId);

        changed = true;
    }

    if (changed) {
        this.save();
    }
}

    public void updateLastSafePosition(Position position) {
        if (this.lastSafePosition == null) this.lastSafePosition = new Position();
        this.lastSafePosition.set(position);
        this.lastSafeSceneId = this.getSceneId();
    }

    public void onLogin() {
        // Ported from AstaPS (MeChen618/AstaPS, GPL-3.0), commit 290b6c05
        // Scrub trial avatars that were saved into a team.
        try {
            if (this.getTeamManager().removeUnownedAvatarsFromTeams()) this.save();
        } catch (RuntimeException e) {
            Grasscutter.getLogger().warn("Could not scrub unowned avatars from teams", e);
        }

        if (this.getSceneTags() == null || this.getSceneTags().isEmpty()) {
			this.sceneTags = new HashMap<>();
			this.applyStartingSceneTags();
			this.save();
		} else if (this.getProgressManager().repairQuestSceneTags()) {
            this.save();
        }

        if (GameHome.HOME_SCENE_IDS.contains(this.getSceneId())) {
            this.setSceneId(this.prevScene <= 0 ? 3 : this.prevScene);
            var pos = this.getPrevPosForHome();
            if (pos.equals(Position.ZERO)) {
                pos = ScriptLoader.getSceneMeta(this.getSceneId()).config.born_pos;
            }
            this.position.set(pos);
        }

        // Before the position is used: leave a spot where the last logins never finished loading.
        try {
            this.stuckRecovery.beforeEnterWorld(this);
        } catch (RuntimeException e) {
            Grasscutter.getLogger().warn("Could not move stuck player {}", this.getUid(), e);
        }

        // A spot the character never stood on (logged out mid-fall, or put below the terrain) would
        // drop them through the world on login: come back where they last stood in this scene.
        if (this.lastSafePosition != null
                && this.lastSafeSceneId == this.getSceneId()
                && !this.lastSafePosition.equals(Position.ZERO)
                && !this.lastSafePosition.equals(this.position)) {
            this.position.set(this.lastSafePosition);
        }

        if (this.getWorldLevelLimit() < this.getWorldLevel()) {
            this.setProperty(PlayerProperty.PROP_PLAYER_WORLD_LEVEL_LIMIT, this.getWorldLevel(), false);
        }

        World world = new World(this);
		world.addPlayer(this);
		this.setProperty(PlayerProperty.PROP_PLAYER_MP_SETTING_TYPE, this.getMpSetting().getNumber(), false);
		this.setProperty(PlayerProperty.PROP_IS_MP_MODE_AVAILABLE, 1, false);

		this.loadDailyTaskManager();

		this.doDailyReset();

		this.getDailyTaskManager().onPlayerLogin();

		getQuestManager().onLogin();

        session.send(new PacketPlayerDataNotify(this));
        session.send(new PacketStoreWeightLimitNotify());
        PacketTcgDeckData.send(this);
        session.send(new PacketPlayerStoreNotify(this));
        session.send(new emu.grasscutter.server.packet.send.PacketPlayerOfferingDataNotify(this));
        this.getCookingManager().grantJadeParcelsQuestRecipe();
        this.getCookingManager().grantOfferingRecipes();
        // SB-30: the 7.0 client keeps a per-item bag dictionary that it only creates when it
        // receives CmdId 25355. Without it, switching to the Artifacts/Gadgets tab threw
        // ArgumentNullException and broke input. An empty 25355 creates the (empty) dictionary.
        session.send(new emu.grasscutter.net.packet.BasePacket(
                emu.grasscutter.net.packet.PacketOpcodes.ItemModuleData70Notify));
        session.send(new PacketArtifactTransmuterStateNotify(
                emu.grasscutter.game.systems.ArtifactTransmuterSystem.state(this)));
        session.send(new PacketAvatarDataNotify(this));
        session.send(new PacketCraftingAvatarDataNotify());

        this.getProgressManager().onPlayerLogin();

        session.send(new PacketFinishedParentQuestNotify(this));
        session.send(new PacketBattlePassAllDataNotify(this));
        session.send(new PacketQuestListNotify(this));
        this.questListSent = true;
        session.send(new PacketMetNpcIdListNotify(getMetNpcIds()));
        session.send(new PacketSeenMonsterNotify(getSeenMonsterIds()));
        session.send(new PacketQuestGlobalVarNotify(this));
        // Ported from AstaPS (MeChen618/AstaPS, GPL-3.0), commit ab8b7327
        // Tips met before they were tracked, so the codex matches this account's progress.
        try {
            PushTipsManager.of(this)
                    .backfill(
                            subQuestId -> {
                                var quest = this.getQuestManager().getQuestById(subQuestId);
                                return quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED;
                            },
                            monsterId -> this.getSeenMonsterIds().contains(monsterId));
        } catch (RuntimeException e) {
            Grasscutter.getLogger().warn("[PushTips] uid={} backfill failed", this.getUid(), e);
        }
        session.send(new PacketCodexDataFullNotify(this));
        session.send(new emu.grasscutter.server.packet.send.PacketPushTipsAllDataNotify(
                PushTipsManager.of(this).states()));
		
		migrateWidgetQuickSlots();
		session.send(new PacketAllWidgetDataNotify(this));
		session.send(new PacketGetWidgetSlotRsp(this));

        this.achievements.onLogin(this);

        if (this.investigations == null) {
            this.investigations = new HashMap<>();
        }
        if (this.investigationTargets == null) {
            this.investigationTargets = new HashMap<>();
        }
        if (this.investigationManager == null) {
            this.investigationManager = new InvestigationManager(this);
        }
        this.investigationManager.onPlayerLogin();

        session.send(new PacketWidgetGadgetAllDataNotify());
        // SB-48: default crafting recipes (CombineData.isDefaultShow) were never added to
        // unlockedCombines, so the client received an empty list and the Craft button at the
        // alchemy bench did nothing. Unlock every default recipe the player's level qualifies for.
        emu.grasscutter.data.GameData.getCombineDataMap().values().forEach(c -> {
            if (c.isDefaultShow() && c.getPlayerLevel() <= this.getLevel()) {
                this.unlockedCombines.add(c.getCombineId());
            }
        });
        session.send(new PacketCombineDataNotify(this.unlockedCombines));
        session.send(new PacketGetChatEmojiCollectionRsp(this.getChatEmojiIdList()));
        this.forgingManager.sendForgeDataNotify();
        this.resinManager.onPlayerLogin();
        this.cookingManager.sendCookDataNotify();
        this.cookingCompoundManager.onPlayerLogin();
        this.teamManager.onPlayerLogin();

        getTodayMoonCard();

        this.getBattlePassManager().triggerMission(WatcherTriggerType.TRIGGER_LOGIN);

        this.furnitureManager.onLogin();

        var homeWorld = this.getServer().getHomeWorldOrCreate(this);
        homeWorld.setHost(this);
        this.home = homeWorld.getHome();
        this.setCurHomeWorld(homeWorld);
        home.onOwnerLogin(this);

        this.activityManager = new ActivityManager(this);

        // Official servers push the Stygian Onslaught challenge state during the login batch
        // (_WeekActiveDetailUpdateNotify); the event panel uses it to show the mode as open.
        if (this.stygianOnslaughtManager != null) {
            this.stygianOnslaughtManager.sendWeekActiveDetailUpdate();
        }

        // Official servers push the player's fishing data (last used rod) during the login batch.
        session.send(new PacketPlayerFishingDataNotify(this.getFishingManager().getLastFishRodId()));

        this.stuckRecovery.applyRecoveryPosition(this);
        var enterScene = new PacketPlayerEnterSceneNotify(this);
        this.stuckRecovery.onLoginSceneEntry(this);
        session.send(enterScene);
        this.sendLevelRewardState();

        this.hasSentLoginPackets = true;

        session.setState(SessionState.ACTIVE);

        PlayerJoinEvent event = new PlayerJoinEvent(this);
        event.call();
        if (event.isCanceled()) {
            session.close();
            return;
        }

        getServer().registerPlayer(this);

		/*
		 * Award at most one daily check-in reward per server-local calendar day.
		 *
		 * Missing days do not reset the cycle. Once day 31 is claimed, the next
		 * eligible login begins again at day 1.
		 */
		DailyCheckInSystem.checkAndSend(this);
    }

    private transient volatile boolean loggedOut;

    public void onLogout() {
        this.onLogout(false);
    }

    public void onLogout(boolean connectionLost) {
        // A kicked session closes after its logout already ran; the second call must not save again.
        synchronized (this) {
            if (this.loggedOut) return;
            this.loggedOut = true;
        }
        // SB-42: every cleanup step is isolated, so a failure in one (e.g. removing the player from
        // the world) can no longer skip the save that follows; the save itself always runs.
        this.logoutStep("clear chat", () -> this.getServer().getChatSystem().clearHistoryOnLogout(this));
        this.logoutStep("remove portable waypoint gadget", this.portableWaypoint::removeGadget);
        this.logoutStep("remove Parametric Transformer", () -> this.parametricTransformer.removeGadget(this));
        this.logoutStep("stop stamina", () -> getStaminaManager().stopSustainedStaminaHandler());
        if (connectionLost) {
            this.logoutStep("note unfinished load", () -> this.stuckRecovery.onDisconnect(this));
        }
        this.logoutStep("exit dungeon", () -> this.getServer().getDungeonSystem().exitDungeon(this));
        this.logoutStep(
                "leave world",
                () -> {
                    if (this.getWorld() != null) {
                        this.getWorld().removePlayer(this);
                    }
                });
        this.logoutStep("sync profile", () -> this.getProfile().syncWithCharacter(this));
        this.logoutStep(
                "clear requests",
                () -> {
                    this.getCoopRequests().clear();
                    this.getEnterHomeRequests().values().forEach(req -> this.expireEnterHomeRequest(req, true));
                    this.getEnterHomeRequests().clear();
                });
        try {
            this.logoutStep("save player", () -> DatabaseHelper.savePlayerNow(this));
            this.logoutStep("save avatars", () -> this.getTeamManager().saveAvatars());
            this.logoutStep("save friends", () -> this.getFriendsList().save());
            this.logoutStep("quit event", () -> new PlayerQuitEvent(this).call());
        } finally {
            removeFromServer();
        }
    }

    private void logoutStep(String what, Runnable step) {
        try {
            step.run();
        } catch (Throwable e) {
            Grasscutter.getLogger().warn("Player (UID {}) logout step '{}' failed", getUid(), what, e);
        }
    }

    public void removeFromServer() {

        getServer().getPlayers().values().removeIf(player1 -> player1 == this);
    }

    public void unfreezeUnlockedScenePoints(int sceneId) {

        GameData.getScenePointEntryMap().values().stream()
                .filter(scenePointEntry ->

                        "DungeonEntry".equals(scenePointEntry.getPointData().getType())

                        && scenePointEntry.getPointData().isGroupLimit())
                .forEach(scenePointEntry -> {

                        val pointId = scenePointEntry.getPointData().getId();
                        if (unlockedScenePoints.get(sceneId).contains(pointId)) {
                            this.sendPacket(new PacketUnfreezeGroupLimitNotify(pointId, sceneId));
                        }
                });
    }

    public void unfreezeUnlockedScenePoints() {
        unlockedScenePoints.keySet().forEach(sceneId -> unfreezeUnlockedScenePoints(sceneId));
    }

    public int getLegendaryKey() {
        return this.getProperty(PlayerProperty.PROP_PLAYER_LEGENDARY_KEY);
    }

    public synchronized void addLegendaryKey(int count) {
        this.setProperty(PlayerProperty.PROP_PLAYER_LEGENDARY_KEY, getLegendaryKey() + count);
    }

    public synchronized void useLegendaryKey(int count) {
        this.setProperty(PlayerProperty.PROP_PLAYER_LEGENDARY_KEY, getLegendaryKey() - count);
    }

    public int getPropertyMin(PlayerProperty prop) {
        if (prop.isDynamicRange()) {
            return 0;
        } else {
            return prop.getMin();
        }
    }

    public int getPropertyMax(PlayerProperty prop) {
        if (prop.isDynamicRange()) {
            return switch (prop) {
                case PROP_CUR_SPRING_VOLUME ->
                        getProperty(PlayerProperty.PROP_MAX_SPRING_VOLUME);

                case PROP_CUR_PERSIST_STAMINA ->
                        getProperty(PlayerProperty.PROP_MAX_STAMINA);

                case PROP_CUR_CLIMATE_METER ->
                        10000;

                case PROP_CUR_CLIMATE_TYPE,
                        PROP_CUR_CLIMATE_AREA_ID,
                        PROP_CUR_CLIMATE_AREA_CLIMATE_TYPE ->
                        Integer.MAX_VALUE;

                default -> 0;
            };
        } else {
            return prop.getMax();
        }
    }

    private boolean setPropertyWithSanityCheck(PlayerProperty prop, int value, boolean sendPacket) {
        var currentValue = this.properties.getOrDefault(prop.getId(), 0);

        var event = new PlayerPropertyChangeEvent(this, prop, currentValue, value);
        if (!event.call()) return false;

        prop = event.getProperty();
        value = event.getNewValue();

        var min = this.getPropertyMin(prop);
        var max = this.getPropertyMax(prop);
        if (min <= value && value <= max) {
            this.properties.put(prop.getId(), value);
            if (sendPacket) {
                // Notify the client about the player property change.
                // For cb1 clients we probably need to send
                // PlayerPropChangeNotify instead. TODO: verify
                this.sendPacket(new PacketPlayerPropNotify(this, prop));

                if (prop == PlayerProperty.PROP_MAX_STAMINA) {
                    this.sendPacket(
                            new PacketPlayerPropChangeReasonNotify(
                                    this,
                                    prop,
                                    currentValue,
                                    value,
                                    PropChangeReason.PropChangeReason_PROP_CHANGE_CITY_LEVELUP));
                }
            }
            return true;
        } else {
            return false;
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Player otherPlayer &&
            this.id == otherPlayer.getUid();
    }

    @Override
    public String toString() {
        return "Player UID: %s; Nickname: %s; Account: %s"
                .formatted(this.id, this.nickname, this.account);
    }

    public enum SceneLoadState {
        NONE(0), LOADING(1), INIT(2), LOADED(3);

        @Getter
        private final int value;

        SceneLoadState(int value) {
            this.value = value;
        }
    }
}
