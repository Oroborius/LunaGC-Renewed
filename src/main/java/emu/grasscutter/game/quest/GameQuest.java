package emu.grasscutter.game.quest;

import dev.morphia.annotations.*;
import emu.grasscutter.*;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.*;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.dungeons.enums.DungeonPassConditionType;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.hunting.ReputationRequests;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.quest.enums.*;
import emu.grasscutter.net.proto.ChapterStateOuterClass;
import emu.grasscutter.net.proto.QuestOuterClass.Quest;
import emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType;
import emu.grasscutter.scripts.data.SceneGroup;
import emu.grasscutter.scripts.data.SceneRegion;
import emu.grasscutter.server.event.player.PlayerCompleteQuestEvent;
import emu.grasscutter.server.packet.send.*;
import emu.grasscutter.utils.Utils;
import it.unimi.dsi.fastutil.ints.IntIntImmutablePair;
import java.util.*;
import javax.script.Bindings;
import lombok.*;

@Entity
public class GameQuest {
    @Transient @Getter @Setter private GameMainQuest mainQuest;
    @Transient @Getter private QuestData questData;

    @Getter private int subQuestId;
    @Getter private int mainQuestId;
    @Getter @Setter public QuestState state;

    @Getter @Setter private int startTime;
    @Getter @Setter private int acceptTime;
    @Getter @Setter private int finishTime;

    @Getter @Setter private long startGameDay;

    @Getter private int[] finishProgressList;
    @Getter private int[] failProgressList;
    @Transient private Map<String, TriggerExcelConfigData> triggerData;
    private Map<String, Boolean> triggers;
    private transient Bindings bindings;

    @Deprecated // Morphia only. Do not use.
    public GameQuest() {}

    public GameQuest(GameMainQuest mainQuest, QuestData questData) {
        this.mainQuest = mainQuest;
        this.subQuestId = questData.getId();
        this.mainQuestId = questData.getMainId();
        this.questData = questData;
        this.state = QuestState.QUEST_STATE_UNSTARTED;
        this.triggerData = null; // built from the quest data on first use
        this.triggers = new HashMap<>();
        this.finishProgressList = new int[questData.getFinishCond().size()];
        this.failProgressList = new int[questData.getFailCond().size()];
        this.finishTime = 0;
    }

    public void start() {
        this.acceptTime = Utils.getCurrentSeconds();
        this.startTime = this.acceptTime;
        this.startGameDay = getOwner().getWorld().getTotalGameTimeDays();
        this.state = QuestState.QUEST_STATE_UNFINISHED;

        this.getTriggerData().keySet().forEach(name -> this.getTriggers().put(name, false));
        this.registerTriggerRegions();

        // A step that locks or unlocks the party (the stealth sections) changes the party before
        // the client is told the step began. Run later on the quest thread, the party swap landed
        // at a random moment inside the step's cutscene.
        var partyExecs = new HashSet<QuestData.QuestExecParam>();
        for (var exec : this.getQuestData().getBeginExec()) {
            var execType = exec.getType();
            if (execType == QuestExec.QUEST_EXEC_LOCK_AVATAR_TEAM) {
                this.getOwner().getTeamManager().lockToMainCharacter();
                partyExecs.add(exec);
            } else if (execType == QuestExec.QUEST_EXEC_UNLOCK_AVATAR_TEAM) {
                this.getOwner().getTeamManager().unlockQuestTeam();
                partyExecs.add(exec);
            }
        }

        // Before the login quest list is sent, this step goes out with it. Sending it twice made
        // the client start its cutscene twice (the first cutscene of a new account).
        if (this.getOwner().isQuestListSent()) {
            this.getOwner().sendPacket(new PacketQuestListUpdateNotify(this));
        }
        if (emu.grasscutter.data.excels.FetterData.isUnlockQuest(this.getSubQuestId(), false)) {
            this.getOwner().sendPacket(new PacketAvatarFetterDataNotify(this.getOwner().getAvatars()));
        }

        if (ChapterData.getBeginQuestChapterMap().containsKey(subQuestId)) {
            this.getOwner()
                    .sendPacket(
                            new PacketChapterStateNotify(
                                    ChapterData.getBeginQuestChapterMap().get(subQuestId).getId(),
                                    ChapterStateOuterClass.ChapterState.CHAPTER_STATE_BEGIN));
        }

        // Some subQuests and talks become active when some other subQuests are unfinished (even from
        // different MainQuests)
        this.triggerStateEvents();

        this.getMainQuest().applyRewardIndexActions(this.getQuestData().getBeginExec());
        this.getQuestData().getBeginExec().stream()
                .filter(e -> !partyExecs.contains(e))
                .forEach(e -> getOwner().getServer().getQuestSystem().triggerExec(this, e, e.getParam()));
        if (this.subQuestId == 1100516) {
            this.getOwner().getCookingManager().grantJadeParcelsQuestRecipe();
        }
        this.getOwner().getQuestManager().checkQuestAlreadyFulfilled(this);

        if (DebugConstants.LOG_QUEST_START) {
            Grasscutter.getLogger().debug("Quest {} is started", subQuestId);
        }

        this.save();
    }

    /**
     * Triggers events: 'QUEST_COND_STATE_EQUAL', 'QUEST_COND_STATE_NOT_EQUAL',
     * 'QUEST_CONTENT_QUEST_STATE_EQUAL', 'QUEST_CONTENT_QUEST_STATE_NOT_EQUAL'
     */
    /** Scene triggers (region enter/leave) this step waits for, keyed by trigger name. */
    public Map<String, TriggerExcelConfigData> getTriggerData() {
        if (this.triggerData == null) {
            // Not persisted: rebuild it after the quest was loaded from the database.
            var data = new HashMap<String, TriggerExcelConfigData>();
            if (this.questData != null && this.questData.getFinishCond() != null) {
                for (val cond : this.questData.getFinishCond()) {
                    if (cond.getType() != QuestContent.QUEST_CONTENT_TRIGGER_FIRE) continue;
                    var trigger = GameData.getTriggerExcelConfigDataMap().get(cond.getParam()[0]);
                    if (trigger != null) data.put(trigger.getTriggerName(), trigger);
                }
            }
            this.triggerData = data;
        }
        return this.triggerData;
    }

    public Map<String, Boolean> getTriggers() {
        if (this.triggers == null) this.triggers = new HashMap<>();
        return this.triggers;
    }

    /**
     * Makes sure the regions this step waits for exist in their scene, even when their group is not
     * streamed in around the player. Called when the step starts and again after login, because the
     * scene registrations do not survive a relog or server restart.
     */
    @Transient private transient Map<String, SceneRegion> enterRegions;

    /** The regions of this step's ENTER_REGION triggers that lie in the given scene. */
    public List<SceneRegion> getEnterRegions(int sceneId) {
        if (this.enterRegions == null) {
            var regions = new HashMap<String, SceneRegion>();
            for (var trigger : this.getTriggerData().values()) {
                var name = trigger.getTriggerName();
                if (name == null || !name.startsWith("ENTER_REGION_")) continue;
                try {
                    int configId = Integer.parseInt(name.substring(name.lastIndexOf('_') + 1));
                    var group = SceneGroup.of(trigger.getGroupId()).load(trigger.getSceneId());
                    if (group.regions == null) continue;
                    var region = group.regions.get(configId);
                    if (region != null) regions.put(name, region);
                } catch (NumberFormatException ignored) {
                }
            }
            this.enterRegions = regions;
        }
        var result = new ArrayList<SceneRegion>();
        this.enterRegions.forEach(
                (name, region) -> {
                    var trigger = this.getTriggerData().get(name);
                    if (trigger != null
                            && trigger.getSceneId() == sceneId
                            && !Boolean.TRUE.equals(this.getTriggers().get(name))) {
                        result.add(region);
                    }
                });
        return result;
    }

    public void registerTriggerRegions() {
        var owner = this.getOwner();
        if (owner == null || owner.getWorld() == null) return;
        for (var trigger : this.getTriggerData().values()) {
            if (Boolean.TRUE.equals(this.getTriggers().get(trigger.getTriggerName()))) continue;
            var scene = owner.getWorld().getSceneById(trigger.getSceneId());
            if (scene == null) continue;
            var group = SceneGroup.of(trigger.getGroupId()).load(trigger.getSceneId());
            scene.loadTriggerFromGroup(group, trigger.getTriggerName());
        }
    }

    public void triggerStateEvents() {
        var questManager = this.getOwner().getQuestManager();
        var questId = this.getSubQuestId();
        var state = this.getState().getValue();
        questManager.onQuestsChanged();

        questManager.queueEvent(QuestCond.QUEST_COND_STATE_EQUAL, questId, state, 0, 0, 0);
        questManager.queueEvent(QuestCond.QUEST_COND_STATE_NOT_EQUAL, questId, state, 0, 0, 0);
        questManager.queueEvent(QuestContent.QUEST_CONTENT_QUEST_STATE_EQUAL, questId, state, 0, 0, 0);
        questManager.queueEvent(
                QuestContent.QUEST_CONTENT_QUEST_STATE_NOT_EQUAL, questId, state, 0, 0, 0);
    }

    public String getTriggerNameById(int id) {
        TriggerExcelConfigData trigger = GameData.getTriggerExcelConfigDataMap().get(id);
        if (trigger != null) {
            String triggerName = trigger.getTriggerName();
            return triggerName;
        }
        // return empty string if can't find trigger
        return "";
    }

    public Player getOwner() {
        return this.getMainQuest().getOwner();
    }

    public void setConfig(QuestData config) {
        if (config == null || getSubQuestId() != config.getId()) return;
        this.questData = config;
    }

    public void setFinishProgress(int index, int value) {
        this.finishProgressList[index] = value;
    }

    public void setFailProgress(int index, int value) {
        failProgressList[index] = value;
    }

    public boolean clearProgress(boolean notifyDelete) {
        // TODO improve
        var oldState = state;
        if (questData.getAcceptCond() != null && questData.getAcceptCond().size() != 0) {
            this.getMainQuest()
                    .getQuestManager()
                    .getAcceptProgressLists()
                    .put(this.getSubQuestId(), new int[questData.getAcceptCond().size()]);
        }

        if (questData.getFinishCond() != null && questData.getFinishCond().size() != 0) {
            for (var condition : questData.getFinishCond()) {
                if (condition.getType() == QuestContent.QUEST_CONTENT_LUA_NOTIFY) {
                    this.getOwner().getPlayerProgress().resetCurrentProgress(condition.getParamStr());
                }
            }
            this.finishProgressList = new int[questData.getFinishCond().size()];
        }

        if (questData.getFailCond() != null && questData.getFailCond().size() != 0) {
            for (var condition : questData.getFailCond()) {
                if (condition.getType() == QuestContent.QUEST_CONTENT_LUA_NOTIFY) {
                    this.getOwner().getPlayerProgress().resetCurrentProgress(condition.getParamStr());
                }
            }
            this.failProgressList = new int[questData.getFailCond().size()];
        }

        this.getMainQuest().getTalks().values().removeIf(talk -> talk.getId() == this.getSubQuestId());
        // A rewound step must be talked through again: forget the talks that finished it, otherwise
        // the next unrelated talk event would finish the step again straight away.
        if (questData.getFinishCond() != null) {
            for (var condition : questData.getFinishCond()) {
                if (condition.getType() == QuestContent.QUEST_CONTENT_COMPLETE_TALK) {
                    var talkId = condition.getParam()[0];
                    this.getMainQuest().getTalks().values().removeIf(talk -> talk.getId() == talkId);
                }
            }
        }

        this.getOwner().getPlayerProgress().resetCurrentProgress(String.valueOf(this.subQuestId));

        setState(QuestState.QUEST_STATE_UNSTARTED);
        finishTime = 0;
        acceptTime = 0;
        startTime = 0;

        if (oldState == QuestState.QUEST_STATE_UNSTARTED) {
            return false;
        }
        if (notifyDelete) {
            getOwner().sendPacket(new PacketDelQuestNotify(getSubQuestId()));
        }
        save();
        return true;
    }

    /**
     * Takes away the points this player's step put into the world to be used. The client does not ask
     * for that, so their prompts would stay. Points of another player's step are left alone.
     */
    private void removeInteractionPoints() {
        var world = this.getOwner().getWorld();
        var gadgetIds =
                this.getQuestData().getFinishCond().stream()
                        .filter(c -> c.getType() == QuestContent.QUEST_CONTENT_INTERACT_GADGET)
                        .map(c -> c.getParam()[0])
                        .toList();
        if (world == null || gadgetIds.isEmpty()) return;
        for (var scene : List.copyOf(world.getScenes().values())) {
            for (var entity : scene.getEntities().values()) {
                if (entity instanceof EntityGadget point
                        && point.getQuestId() == this.subQuestId
                        && point.getQuestOwnerUid() == this.getOwner().getUid()
                        && gadgetIds.contains(point.getGadgetId())) {
                    scene.removeEntity(point, VisionType.VisionType_VISION_REMOVE);
                }
            }
        }
    }

    public void finish() {
        // Call PlayerCompleteQuestEvent.
        var event = new PlayerCompleteQuestEvent(this.getOwner(), this);
        if (!event.call()) return;

        // Check if the quest has been finished.
        synchronized (this) {
            if (this.state == QuestState.QUEST_STATE_FINISHED) {
                Grasscutter.getLogger().debug("Quest {} was already finished.", this.getSubQuestId());
                return;
            }

            this.state = QuestState.QUEST_STATE_FINISHED;
        }
        this.finishTime = Utils.getCurrentSeconds();
        // The reward selection has to be in place before this step can finish the main quest.
        this.getMainQuest().applyRewardIndexActions(this.getQuestData().getFinishExec());

        // Before the login quest list is sent, this step goes out with it. Sending it twice made
        // the client start its cutscene twice (the first cutscene of a new account).
        if (this.getOwner().isQuestListSent()) {
            this.getOwner().sendPacket(new PacketQuestListUpdateNotify(this));
        }
        this.removeInteractionPoints();

        if (this.getQuestData().isFinishParent()) {
            // This quest finishes the questline - the main quest will also save the quest to db, so we
            // don't have to call save() here
            this.getMainQuest().finish();
        }

        this.getQuestData()
                .getFinishExec()
                .forEach(e -> getOwner().getServer().getQuestSystem().triggerExec(this, e, e.getParam()));
        this.getOwner().getCookingManager().grantOfferingRecipe(this.subQuestId);
        // Some subQuests have conditions that subQuests are finished (even from different MainQuests)
        this.getOwner()
                .getQuestManager()
                .queueEvent(
                        QuestContent.QUEST_CONTENT_QUEST_STATE_EQUAL,
                        this.subQuestId,
                        this.state.getValue(),
                        0,
                        0,
                        0);
        this.getOwner()
                .getQuestManager()
                .queueEvent(QuestContent.QUEST_CONTENT_FINISH_PLOT, this.subQuestId, 0);
        this.triggerStateEvents();
        // Ported from AstaPS (MeChen618/AstaPS, GPL-3.0), commit ab8b7327
        try {
            emu.grasscutter.game.player.PushTipsManager.of(this.getOwner()).onQuestFinished(this.subQuestId);
        } catch (Throwable t) {
            Grasscutter.getLogger()
                    .warn("[PushTips] quest {} hook failed: {}", this.subQuestId, t.toString());
        }
        this.getOwner()
                .getScene()
                .triggerDungeonEvent(DungeonPassConditionType.DUNGEON_COND_FINISH_QUEST, getSubQuestId());

        this.getOwner().getProgressManager().tryUnlockOpenStates();
        if (this.getOwner().getDailyTaskManager() != null) {
            this.getOwner().getDailyTaskManager().onQuestFinished(this.subQuestId);
        }
        emu.grasscutter.game.player.ProgressTriggers.onStateChanged(this.getOwner());

        if (ChapterData.getEndQuestChapterMap().containsKey(subQuestId)) {
            this.getMainQuest()
                    .getOwner()
                    .sendPacket(
                            new PacketChapterStateNotify(
                                    ChapterData.getEndQuestChapterMap().get(subQuestId).getId(),
                                    ChapterStateOuterClass.ChapterState.CHAPTER_STATE_END));
        }

        // Give items for completing the quest.
        this.getQuestData()
                .getGainItems()
                .forEach(item -> {
                    // The first Lyre repair exchanges the damaged Lyre for the partial repair.
                    var reward = this.subQuestId == 37903 && item.getItemId() == 1021
                            ? new ItemParamData(100162, item.getCount())
                            : item;
                    this.getOwner().getInventory().addItem(reward, ActionReason.QuestItem);
                });

        ReputationRequests.rewardCompletion(this);
        this.save();
        this.getOwner().getQuestManager().shareFinishedQuest(subQuestId);
        Grasscutter.getLogger().debug("Quest {} was completed.", subQuestId);
    }

    // TODO
    public void fail() {
        this.state = QuestState.QUEST_STATE_FAILED;
        this.finishTime = Utils.getCurrentSeconds();
        this.getMainQuest().applyRewardIndexActions(this.getQuestData().getFailExec());

        // Before the login quest list is sent, this step goes out with it. Sending it twice made
        // the client start its cutscene twice (the first cutscene of a new account).
        if (this.getOwner().isQuestListSent()) {
            this.getOwner().sendPacket(new PacketQuestListUpdateNotify(this));
        }

        // Some subQuests have conditions that subQuests fail (even from different MainQuests)
        this.triggerStateEvents();

        this.getQuestData()
                .getFailExec()
                .forEach(e -> getOwner().getServer().getQuestSystem().triggerExec(this, e, e.getParam()));

        if (this.getQuestData().getTrialAvatarList() != null) {
            this.getQuestData()
                    .getTrialAvatarList()
                    .forEach(t -> this.getOwner().getTeamManager().removeTrialAvatar(t));
        }

        Grasscutter.getLogger().debug("Quest {} is failed", subQuestId);
    }

    // Return true if it did the rewind
    public boolean rewind(boolean notifyDelete) {
        getMainQuest().getChildQuests().values().stream()
                .filter(p -> p.getQuestData().getOrder() > this.getQuestData().getOrder())
                .forEach(
                        q -> {
                            q.clearProgress(notifyDelete);
                        });
        boolean didRewind = clearProgress(notifyDelete);
        // Only re-start if the quest actually had progress to clear.
        if (didRewind) {
            this.start();
        }
        return didRewind;
    }

    /**
     * @return A list of dungeon IDs associated with the quest's 'QUEST_CONTENT_ENTER_DUNGEON'
     *     triggers. The first element of the pair is the dungeon ID. The second element of the pair
     *     is the dungeon's scene point.
     */
    public List<IntIntImmutablePair> getDungeonIds() {
        // Check if this quest is active.
        if (this.state != QuestState.QUEST_STATE_UNFINISHED) return List.of();

        return this.getQuestData().getFinishCond().stream()
                .filter(cond -> cond.getType() == QuestContent.QUEST_CONTENT_ENTER_DUNGEON)
                .map(
                        condition -> {
                            var params = condition.getParam();
                            // The first parameter is the ID of the dungeon.
                            // The second parameter is the dungeon entry's scene point.
                            // ex. [1, 1] = dungeon ID 1, scene point 1 or 'KaeyaDungeon'.
                            return new IntIntImmutablePair(params[0], params[1]);
                        })
                .toList();
    }

    public void save() {
        getMainQuest().save();
    }

    public Quest toProto() {
        Quest.Builder proto =
                Quest.newBuilder()
                        .setQuestId(getSubQuestId())
                        .setState(getState().getValue())
                        .setParentQuestId(getMainQuestId())
                        .setStartTime(getStartTime())
                        .setStartGameTime(438)
                        .setAcceptTime(getAcceptTime());

        if (getFinishProgressList() != null) {
            for (int i : getFinishProgressList()) {
                proto.addFinishProgressList(i);
            }
        }

        if (getFailProgressList() != null) {
            for (int i : getFailProgressList()) {
                proto.addFailProgressList(i);
            }
        }

        return proto.build();
    }

    @Override
    public String toString() {
        return "Main Quest: %s; Sub Quest: %s; State: %s"
                .formatted(this.getMainQuestId(), this.getSubQuestId(), this.getState());
    }
}
