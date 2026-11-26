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
import java.util.HashSet;
import java.util.List;

public final class TheaterPerformance {
    private static final int OWNED_AVATAR = 1;
    private static final int TRIAL_AVATAR = 2;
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

    private final TheaterAct act;
    private final List<CastMember> cast;
    private boolean eventsDisplayed;
    private TheaterAct.Stage selectedStage;
    private TheaterBattle battle;

    private TheaterPerformance(TheaterAct act, List<CastMember> cast) {
        this.act = act;
        this.cast = cast;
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
        if (player.getSceneId() != TheaterLobby.SCENE_ID || selectedStage == null || battle != null) {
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
            var member = cast.stream().filter(avatar -> !avatar.alternate()
                    && (avatar.avatarId() == id || avatar.trialId() == id)).findFirst();
            if (member.isEmpty()) {
                return false;
            }
            team.add(member.get());
        }
        return enterBattle(player, team);
    }

    public boolean continueCombat(Player player) {
        if (player.getSceneId() != TheaterLobby.SCENE_ID || selectedStage == null || battle != null) {
            return false;
        }
        return enterBattle(player, cast.stream().filter(member -> !member.alternate()).limit(4).toList());
    }

    private boolean enterBattle(Player player, List<CastMember> team) {
        var manager = player.getTeamManager();
        if (team.size() != 4 || manager.isUsingTrialTeam()) {
            return false;
        }

        manager.enterTheaterTeam(team.stream().map(CastMember::avatar).toList());
        var active = new TheaterBattle(player, act, selectedStage);
        if (!active.enter()) {
            manager.leaveTheaterTeam();
            return false;
        }
        battle = active;
        return true;
    }

    public void onSceneReady() {
        if (battle != null) {
            battle.onSceneReady();
        }
    }

    public boolean leaveAct(Player player) throws IOException {
        if (battle == null || !battle.isInBattleScene()) {
            return false;
        }
        removeTrialCast(player);
        player.getTeamManager().leaveTheaterTeam();
        if (!battle.leave()) {
            return false;
        }
        battle = null;
        selectedStage = null;
        player.getSession().setTheaterPerformance(null);
        player.sendPacket(packet(PacketOpcodes.RoleCombatPerformanceNotify,
                out -> out.writeByteArray(11, new byte[0])));
        return true;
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
            out.writeUInt32(1, selectedStage == null ? READY_SELECT_CARD : READY_ENTER_FIGHT);
            out.writeUInt32(5, act.difficultyId());
            out.writeUInt32(3, 2);
            out.writeUInt32(15, act.coins());
            out.writeUInt32(7, TheaterAct.FIRST_ACT);
            out.writeUInt32(9, TheaterAct.FIRST_ACT);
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
                if (!member.alternate()) {
                    out.writeByteArray(6, encode(avatar -> {
                        avatar.writeUInt64(7, member.avatar().getGuid());
                        avatar.writeUInt32(9, type);
                    }));
                    out.writeByteArray(10, encode(avatar -> {
                        avatar.writeUInt32(6, type);
                        avatar.writeUInt32(2, member.avatarId());
                        avatar.writeUInt32(5, member.element());
                        avatar.writeUInt32(13, INITIAL_VIGOR);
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
                    fight.writeUInt32(10, TheaterAct.FIRST_ACT_FLOWERS);
                    fight.writeUInt32(3, act.monsterLevel());
                    fight.writeByteArray(6, encode(round -> encodeBattleStage(round, stage)));
                }));
            }));
        }
    }

    private static void encodeBattleStage(CodedOutputStream stageInfo, TheaterAct.Stage stage) throws IOException {
        stageInfo.writeUInt32(2, stage.id());
        stageInfo.writeUInt32(12, TheaterAct.FIRST_ACT_FLOWERS);
    }

    private static void encodeFightOption(CodedOutputStream option, TheaterAct.Stage stage) throws IOException {
        option.writeUInt32(4, 1);
        option.writeUInt32(2, stage.id());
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
