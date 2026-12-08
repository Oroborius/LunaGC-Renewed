package emu.grasscutter.game.world;

import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.enums.QuestState;

/** Saved quest and scene state for the Frostbearing Tree in Dragonspine. */
public final class FrostbearingTree {
    public static final int OFFERING_ID = 1;
    public static final int ICE_GROUP = 133008012;
    public static final int ICE = 12004;
    public static final int ORB = 12003;
    public static final int WORKTOP = 12008;
    public static final int START_OPTION = 7;
    public static final int CLEARED_ICE_SUITE = 2;
    public static final int QUARTZ_GROUP = 133008317;

    private static final int TREE_GROUP = 133008191;
    private static final int TREE = 191001;
    private static final int START_ORB_QUEST = 7014109;
    private static final int THAW_TREE_QUEST = 7014118;
    /** Opens when {@link #THAW_TREE_QUEST} finishes. */
    private static final int TREE_OPEN_STATE = 1406;

    public static int getLoadSuite(Player host, int groupId) {
        if (host == null) return 0;
        if (groupId == ICE_GROUP) {
            var quest = host.getQuestManager().getQuestById(START_ORB_QUEST);
            if (quest != null && quest.getState() == QuestState.QUEST_STATE_UNFINISHED) return 1;
            if (quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED) return CLEARED_ICE_SUITE;
        } else if (groupId == TREE_GROUP) {
            var quest = host.getQuestManager().getQuestById(THAW_TREE_QUEST);
            if (quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED) return 3;
            if (quest != null && quest.getState() == QuestState.QUEST_STATE_UNFINISHED) return 2;
        }
        return 0;
    }

    public static boolean canOffer(Player player, int offeringId) {
        if (offeringId != OFFERING_ID) return true;
        // The thawed tree is already in the scene while its story is still playing.
        if (player.getProgressManager().getOpenState(TREE_OPEN_STATE) == 0) return false;
        var scene = player.getScene();
        if (scene == null || scene.getHost() != player) return false;
        var tree = scene.getEntityByConfigId(TREE, TREE_GROUP);
        return tree instanceof EntityGadget gadget
                && gadget.getMetaGadget() != null
                && gadget.isInteractEnabled()
                && player.getPosition().computeDistance(gadget.getPosition()) <= 8;
    }

    private FrostbearingTree() {}
}
