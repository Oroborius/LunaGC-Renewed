package emu.grasscutter.game.theater;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.GrantReasonOuterClass.GrantReason;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketAvatarAddNotify;
import emu.grasscutter.server.packet.send.PacketAvatarDelNotify;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

public final class TheaterPerformance {
    private static final int OWNED_AVATAR = 1;
    private static final int TRIAL_AVATAR = 2;
    private static final int READY_SELECT_REWARD = 1;
    private static final int READY_SELECT_CARD = 2;
    private static final int INITIAL_VIGOR = 2;
    private static final int READY_ENTER_FIGHT = 3;

    private record CastMember(Avatar avatar, boolean alternate) {
        int avatarId() {
            return avatar.getAvatarId();
        }

        int trialId() {
            return avatar.getTrialAvatarId();
        }

        int element() {
            return avatar.getSkillDepot().getElementType().getValue();
        }
    }
    private record Selection(int ownedId, int trialId, boolean alternate) {}

    private TheaterAct act;
    private int flowers;
    private int performanceDuration;
    private final HashMap<Integer, Integer> vigor = new HashMap<>();
    private final List<CastMember> cast;
    private boolean eventsDisplayed;
    private TheaterAct.Stage selectedStage;
    private TheaterBattle battle;
    private boolean finalResultsShown;
    private List<CastMember> rewardCandidates = List.of();

    private TheaterPerformance(TheaterAct act, List<CastMember> cast) {
        this.act = act;
        this.cast = cast;
        this.flowers = act.coins();
        cast.stream().filter(member -> !member.alternate())
                .forEach(member -> vigor.put(member.avatarId(), INITIAL_VIGOR));
    }

    public static TheaterPerformance start(GameSession session, byte[] payload) throws IOException {
        var input = CodedInputStream.newInstance(payload);
        var selections = new ArrayList<Selection>();
        int difficultyId = 0;
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 90 -> selections.add(readSelection(input.readByteArray()));
                case 112 -> difficultyId = input.readUInt32();
                default -> input.skipField(tag);
            }
        }
        var player = session.getPlayer();
        if (player.getSceneId() != TheaterLobby.SCENE_ID || player.getWorld().isMultiplayer()
                || selections.size() > 32) {
            return null;
        }
        int mode = difficultyId;
        var act = TheaterSeason.current().flatMap(season -> TheaterAct.first(season, mode));
        if (act.isEmpty()) {
            return null;
        }
        var opening = act.get().cast();
        var members = new ArrayList<CastMember>();
        var used = new HashSet<Integer>();
        for (var selection : selections) {
            Avatar avatar;
            if (selection.trialId() != 0) {
                int index = opening.openingTrialIds().indexOf(selection.trialId());
                if (index < 0 || selection.alternate()) {
                    return null;
                }
                avatar = player.getTeamManager().createTrialAvatar(selection.trialId(), 0,
                        GrantReason.GRANT_REASON_BY_TRIAL_AVATAR_ACTIVITY);
                if (avatar == null || avatar.getAvatarId() != opening.openingAvatarIds().get(index)) {
                    return null;
                }
            } else {
                if (!selection.alternate() && !opening.openingAvatarIds().contains(selection.ownedId())) {
                    return null;
                }
                avatar = player.getAvatars().getAvatarById(selection.ownedId());
            }
            if (avatar == null || avatar.getSkillDepot() == null || !used.add(avatar.getAvatarId())) {
                return null;
            }
            members.add(new CastMember(avatar, selection.alternate()));
        }
        if (members.stream().filter(member -> !member.alternate()).count() != opening.openingAvatarIds().size()) {
            return null;
        }
        return new TheaterPerformance(act.get(), List.copyOf(members));
    }

    public void showTrialCast(Player player) {
        cast.stream().filter(member -> member.trialId() != 0)
                .forEach(member -> player.sendPacket(new PacketAvatarAddNotify(member.avatar(), false)));
    }

    public void removeTrialCast(Player player) {
        var activeTrials = player.getTeamManager().getTrialAvatars();
        var guids = cast.stream().filter(member -> member.trialId() != 0
                        && activeTrials.get(member.avatarId()) != member.avatar())
                .map(member -> member.avatar().getGuid()).toList();
        if (!guids.isEmpty()) {
            player.sendPacket(new PacketAvatarDelNotify(guids));
        }
    }

    private static Selection readSelection(byte[] data) throws IOException {
        var input = CodedInputStream.newInstance(data);
        int ownedId = 0;
        int trialId = 0;
        boolean principal = false;
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 24 -> ownedId = input.readUInt32();
                case 32 -> principal = input.readBool();
                case 104 -> trialId = input.readUInt32();
                default -> input.skipField(tag);
            }
        }
        return new Selection(ownedId, trialId, !principal);
    }

    public boolean selectStage(Player player, byte[] payload) throws IOException {
        if (player.getSceneId() != TheaterLobby.SCENE_ID || battle != null) {
            return false;
        }
        var input = CodedInputStream.newInstance(payload);
        int cardIndex = 0;
        int variantIndex = 0;
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 24 -> variantIndex = input.readUInt32();
                case 80 -> cardIndex = input.readUInt32();
                default -> input.skipField(tag);
            }
        }
        if (!eventsDisplayed || cardIndex < 0 || cardIndex >= act.stages().size() || variantIndex != 0) {
            return false;
        }
        selectedStage = act.stages().get(cardIndex);
        return true;
    }

    public boolean enterAct(Player player, byte[] payload) throws IOException {
        if (battle == null || !battle.isInBattleScene() || !battle.canStart()) {
            return false;
        }
        var input = CodedInputStream.newInstance(payload);
        var picks = new ArrayList<Integer>();
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 48 -> picks.add(input.readUInt32());
                case 50 -> {
                    int limit = input.pushLimit(input.readRawVarint32());
                    while (input.getBytesUntilLimit() > 0) {
                        picks.add(input.readUInt32());
                    }
                    input.popLimit(limit);
                }
                default -> input.skipField(tag);
            }
        }
        if (picks.size() != 4 || new HashSet<>(picks).size() != picks.size()) {
            return false;
        }
        var team = new ArrayList<CastMember>();
        for (int id : picks) {
            var member = cast.stream().filter(avatar -> available(avatar)
                    && (avatar.avatarId() == id || avatar.trialId() == id)).findFirst();
            if (member.isEmpty()) {
                return false;
            }
            team.add(member.get());
        }
        return startCombat(player, team);
    }

    public synchronized void continuePerformance(Player player) throws IOException {
        if (battle != null && battle.settled()) {
            leaveAct(player);
        } else {
            enterStage(player);
        }
    }

    public boolean enterStage(Player player) {
        if (player.getSceneId() != TheaterLobby.SCENE_ID || selectedStage == null || battle != null) {
            return false;
        }
        var active = new TheaterBattle(player, act, selectedStage, this);
        if (!active.enter()) {
            return false;
        }
        battle = active;
        return true;
    }

    private boolean available(CastMember member) {
        return vigor.getOrDefault(member.avatarId(), 0) > 0;
    }

    private boolean startCombat(Player player, List<CastMember> team) {
        var manager = player.getTeamManager();
        if (team.size() != 4 || new HashSet<>(team).size() != 4 || manager.isUsingTrialTeam()) {
            return false;
        }

        manager.enterTheaterTeam(team.stream().map(CastMember::avatar).toList());
        battle.startCombat();
        return true;
    }

    List<Long> completeAct(List<Integer> participants, int battleDuration) {
        flowers += selectedStage.flowers();
        performanceDuration += battleDuration;
        participants.forEach(avatarId -> vigor.computeIfPresent(avatarId, (id, value) -> value - 1));
        if (act.actNumber() < act.actCount()) {
            rewardCandidates = cast.stream()
                    .filter(member -> member.alternate() && !vigor.containsKey(member.avatarId()))
                    .limit(2)
                    .toList();
        }
        if (rewardCandidates.size() == 1) {
            // There is no choice to present when only one Alternate Cast member remains.
            recruit(rewardCandidates.getFirst());
            return List.of();
        }
        return rewardCandidates.stream().map(member -> member.avatar().getGuid()).toList();
    }

    public long recruitAlternate(Player player, int index) {
        if (battle == null || !battle.cleared() || !battle.isInBattleScene()
                || index < 0 || index >= rewardCandidates.size()) {
            return 0;
        }
        return recruit(rewardCandidates.get(index));
    }

    private long recruit(CastMember member) {
        vigor.put(member.avatarId(), INITIAL_VIGOR);
        rewardCandidates = List.of();
        return member.avatar().getGuid();
    }

    public void onSceneReady() {
        if (battle != null) {
            battle.onSceneReady();
        }
    }

    public synchronized boolean leaveAct(Player player) throws IOException {
        if (battle == null || !battle.isInBattleScene()) {
            return false;
        }
        var next = battle.cleared() ? act.next() : Optional.<TheaterAct>empty();
        if (next.isEmpty()) {
            removeTrialCast(player);
        }
        player.getTeamManager().leaveTheaterTeam();
        if (!battle.leave()) {
            return false;
        }
        battle = null;
        selectedStage = null;
        rewardCandidates = List.of();
        if (next.isPresent()) {
            act = next.get();
            eventsDisplayed = true;
            showTrialCast(player);
            player.sendPacket(board());
            return true;
        }
        player.getSession().setTheaterPerformance(null);
        player.sendPacket(packet(PacketOpcodes.RoleCombatPerformanceNotify,
                out -> out.writeByteArray(11, new byte[0])));
        return true;
    }

    public synchronized void showFinalResults(Player player) throws IOException {
        if (!finalResultsShown && battle != null && battle.isInBattleScene() && battle.cleared()
                && act.actNumber() == act.actCount()) {
            player.sendPacket(packet(PacketOpcodes.RoleCombatResultsNotify,
                    out -> out.writeByteArray(15, encodeFinalResults())));
            finalResultsShown = true;
        }
    }

    synchronized void leaveAfterResults(Player player, TheaterBattle finishedBattle) throws IOException {
        if (battle != finishedBattle || !finishedBattle.isInBattleScene()
                || player.getSession().getTheaterPerformance() != this) {
            return;
        }
        if (!rewardCandidates.isEmpty()) {
            recruit(rewardCandidates.getFirst());
        }
        leaveAct(player);
    }

    byte[] encodeFinalResults() throws IOException {
        return encode(out -> {
            out.writeUInt32(6, act.difficultyId());
            out.writeUInt32(7, performanceDuration);
        });
    }

    public BasePacket refreshEvents() throws IOException {
        eventsDisplayed = true;
        return board();
    }

    public BasePacket board() throws IOException {
        return packet(PacketOpcodes.RoleCombatPerformanceNotify,
                out -> out.writeByteArray(11, encodePerformance()));
    }

    public byte[] encodePerformance() throws IOException {
        return encode(out -> {
            int phase = selectedStage == null ? READY_SELECT_CARD : READY_ENTER_FIGHT;
            if (battle != null && battle.cleared() && !rewardCandidates.isEmpty()) {
                phase = READY_SELECT_REWARD;
            }
            out.writeUInt32(1, phase);
            out.writeUInt32(5, act.difficultyId());
            out.writeUInt32(3, 2);
            out.writeUInt32(15, flowers);
            out.writeUInt32(7, act.actNumber());
            out.writeUInt32(9, act.actNumber());
            if (selectedStage != null) {
                out.writeByteArray(13, encode(summary -> encodeBattleStage(summary, selectedStage)));
            }
            if (eventsDisplayed) {
                out.writeByteArray(4, encode(this::encodeEvents));
            }
            for (var member : cast) {
                int type = member.trialId() == 0 ? OWNED_AVATAR : TRIAL_AVATAR;
                out.writeByteArray(2, encode(avatar -> {
                    avatar.writeUInt32(10, type);
                    avatar.writeUInt32(1, member.avatarId());
                    avatar.writeUInt32(14, member.trialId() == 0 ? member.avatarId() : member.trialId());
                    avatar.writeUInt32(12, member.element());
                }));
                if (vigor.containsKey(member.avatarId())) {
                    out.writeByteArray(6, encode(avatar -> {
                        avatar.writeUInt64(7, member.avatar().getGuid());
                        avatar.writeUInt32(9, type);
                    }));
                    out.writeByteArray(10, encode(avatar -> {
                        avatar.writeUInt32(6, type);
                        avatar.writeUInt32(2, member.avatarId());
                        avatar.writeUInt32(5, member.element());
                        avatar.writeUInt32(13, vigor.get(member.avatarId()));
                        avatar.writeUInt32(15, INITIAL_VIGOR);
                    }));
                }
            }
        });
    }

    private void encodeEvents(CodedOutputStream events) throws IOException {
        events.writeInt32(3, -1);
        events.writeUInt32(7, 2);
        for (var stage : act.stages()) {
            events.writeByteArray(6, encode(card -> {
                card.writeUInt32(12, 1); // Combat Event
                card.writeUInt32(13, 1);
                card.writeByteArray(3, encode(option -> encodeFightOption(option, stage)));
                card.writeByteArray(15, encode(fight -> {
                    fight.writeUInt32(10, stage.flowers());
                    fight.writeUInt32(3, act.monsterLevel());
                    fight.writeByteArray(6, encode(round -> encodeBattleStage(round, stage)));
                }));
            }));
        }
    }

    private static void encodeBattleStage(CodedOutputStream stageInfo, TheaterAct.Stage stage) throws IOException {
        stageInfo.writeUInt32(2, stage.id());
        stageInfo.writeUInt32(12, stage.flowers());
        var star = stage.starTarget();
        if (star.isPresent()) {
            stageInfo.writeByteArray(6, encode(target -> {
                target.writeUInt32(4, star.get().getId());
                target.writeBool(11, true);
            }));
        }
    }

    private static void encodeFightOption(CodedOutputStream option, TheaterAct.Stage stage) throws IOException {
        option.writeUInt32(4, 1);
        option.writeUInt32(2, stage.id());
    }

    public static BasePacket recruitResponse(long avatarGuid) throws IOException {
        return packet(PacketOpcodes.RoleCombatSelectRewardAvatarRsp, out -> {
            if (avatarGuid == 0) {
                out.writeInt32(4, Retcode.RET_FAIL.getNumber());
            } else {
                out.writeUInt64(5, avatarGuid);
            }
        });
    }

    public static BasePacket response(int opcode, int retcodeField, boolean success) throws IOException {
        return packet(opcode, out -> out.writeInt32(retcodeField,
                success ? Retcode.RET_SUCC.getNumber() : Retcode.RET_FAIL.getNumber()));
    }

    private static BasePacket packet(int opcode, Encoder encoder) throws IOException {
        var packet = new BasePacket(opcode);
        packet.setData(encode(encoder));
        return packet;
    }

    private static byte[] encode(Encoder encoder) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        encoder.write(out);
        out.flush();
        return bytes.toByteArray();
    }

    @FunctionalInterface
    private interface Encoder {
        void write(CodedOutputStream out) throws IOException;
    }
}
