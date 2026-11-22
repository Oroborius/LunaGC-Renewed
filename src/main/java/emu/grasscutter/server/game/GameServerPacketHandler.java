package emu.grasscutter.server.game;

import static emu.grasscutter.config.Configuration.GAME_INFO;
import static emu.grasscutter.config.Configuration.SERVER;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.Grasscutter.ServerDebugMode;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;
import emu.grasscutter.game.home.GameHome;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.server.event.game.ReceivePacketEvent;
import emu.grasscutter.server.game.GameSession.SessionState;
import emu.grasscutter.utils.Utils;
import it.unimi.dsi.fastutil.ints.*;
import java.util.StringJoiner;
public final class GameServerPacketHandler {

    private final Int2ObjectMap<PacketHandler> handlers;

    public GameServerPacketHandler(Class<? extends PacketHandler> handlerClass) {
        this.handlers = new Int2ObjectOpenHashMap<>();

        this.registerHandlers(handlerClass);
    }

    public void registerPacketHandler(Class<? extends PacketHandler> handlerClass) {
        try {
            var opcode = handlerClass.getAnnotation(Opcodes.class);
            if (opcode == null || opcode.disabled() || opcode.value() <= 0) {
                return;
            }

            var packetHandler = handlerClass.getDeclaredConstructor().newInstance();
            this.handlers.put(opcode.value(), packetHandler);
        } catch (Exception e) {
            Grasscutter.getLogger()
                    .warn("Unable to register handler {}.", handlerClass.getSimpleName(), e);
        }
    }

    public void registerHandlers(Class<? extends PacketHandler> handlerClass) {
        var handlerClasses = Grasscutter.reflector.getSubTypesOf(handlerClass);
        for (var obj : handlerClasses) {
            this.registerPacketHandler(obj);
        }

        Grasscutter.getLogger()
                .debug("Registered " + this.handlers.size() + " " + handlerClass.getSimpleName() + "s");
    }

    public void handle(GameSession session, int opcode, byte[] header, byte[] payload) {
        // Protocol probe hook (diagnostics): data/probe_replies.txt holds lines
        // "<request opcode> <reply opcode> <reply payload hex or ->". When the file lists the
        // request, that exact reply is sent instead of running the handler. Re-read on change, so
        // candidate 7.0 layouts can be tried one at a time without rebuilding. No file = no effect.
        var probe = ProbeReplies.lookup(opcode);
        if (probe != null && session.getState() == SessionState.ACTIVE) {
            var reply = new emu.grasscutter.net.packet.BasePacket(probe.replyOpcode());
            reply.setData(probe.payload());
            session.send(reply);
            Grasscutter.getLogger()
                    .info(
                            "PROBE: answered {} with {} hex={}",
                            opcode,
                            probe.replyOpcode(),
                            java.util.HexFormat.of().formatHex(probe.payload()));
            return;
        }

        payload = emu.grasscutter.net.packet.WireRemap.incoming(opcode, payload); // SB-43
        PacketHandler handler = this.handlers.get(opcode);

        if (handler != null) {
            try {

                SessionState state = session.getState();

                if (opcode == PacketOpcodes.PingReq) {

                } else if (opcode == PacketOpcodes.GetPlayerTokenReq) {
                    if (state != SessionState.WAITING_FOR_TOKEN) {
                        return;
                    }
                } else if (state == SessionState.ACCOUNT_BANNED) {
                    session.close();
                    return;
                } else if (opcode == PacketOpcodes.PlayerLoginReq) {
                    if (state != SessionState.WAITING_FOR_LOGIN) {
                        return;
                    }
                } else if (opcode == PacketOpcodes.SetPlayerBornDataReq) {
                    if (state != SessionState.PICKING_CHARACTER) {
                        return;
                    }
                } else {
                    if (state != SessionState.ACTIVE) {
                        return;
                    }
                }

                ReceivePacketEvent event = new ReceivePacketEvent(session, opcode, payload);
                event.call();
                if (!event.isCanceled())
                handler.handle(session, header, event.getPacketData());
            } catch (Exception ex) {
                Grasscutter.getLogger()
                        .error(
                                "Error while handling packet opcode {} ({})",
                                opcode,
                                PacketOpcodesUtils.getOpcodeName(opcode),
                                ex);
            }
            return;
        }

        /*
         * Debug-only REL6.6 Home handshake probe.
         *
         * Several Home request opcodes are still placeholders. Some important
         * requests, especially scene-init acknowledgements, may have an empty
         * payload, so this intentionally accepts zero-length packets.
         */
        // SB-46: requests the 7.0 client waits on, answered with an empty (success) reply.
        // 6117 (sent before crafting, retried every 3 s), 26275 + 26205 (map), 20526 (login).
        Integer emptyReply = EMPTY_REPLIES.get(opcode);
        if (emptyReply != null && session.getState() == SessionState.ACTIVE) {
            session.send(new emu.grasscutter.net.packet.BasePacket(emptyReply));
            return;
        }
        probeUnhandledHomePacket(session, opcode, header, payload);
        logUnhandledPacket(opcode, payload);
    }

    /**
     * Evidence for identifying 7.0 opcodes the server has no handler for: logs the payload as hex
     * plus its top-level protobuf wire layout (field number : wire type [: value / length]). Logging
     * only - nothing is sent back. At most 20 samples per opcode, so it cannot flood the log.
     */
    private static final java.util.Map<Integer, Integer> EMPTY_REPLIES =
            java.util.Map.of(6117, 6119, 26275, 986, 26205, 29075, 20526, 7897);

    private static final java.util.Map<Integer, Integer> unhandledSamples =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void logUnhandledPacket(int opcode, byte[] payload) {
        if (payload == null) payload = new byte[0];
        if (unhandledSamples.merge(opcode, 1, Integer::sum) > 20) return;
        var hex = new StringBuilder();
        for (int i = 0; i < Math.min(payload.length, 256); i++) hex.append(String.format("%02x", payload[i]));
        if (payload.length > 256) hex.append("...");
        Grasscutter.getLogger()
                .info(
                        "UNHANDLED opcode {} ({} bytes) fields=[{}] hex={}",
                        opcode,
                        payload.length,
                        describeWire(payload),
                        hex);
    }

    /** Top-level protobuf wire layout, best effort ("?" when the bytes are not valid protobuf). */
    public static String describeWire(byte[] b) {
        var out = new StringBuilder();
        int i = 0;
        try {
            while (i < b.length) {
                long key = 0;
                int shift = 0;
                while (true) {
                    int x = b[i++] & 0xff;
                    key |= (long) (x & 0x7f) << shift;
                    if ((x & 0x80) == 0) break;
                    shift += 7;
                    if (shift > 63) return out + "?";
                }
                int field = (int) (key >>> 3), wt = (int) (key & 7);
                if (field == 0) return out + "?";
                if (out.length() > 0) out.append(", ");
                out.append(field).append(':');
                switch (wt) {
                    case 0 -> {
                        long v = 0;
                        shift = 0;
                        while (true) {
                            int x = b[i++] & 0xff;
                            v |= (long) (x & 0x7f) << shift;
                            if ((x & 0x80) == 0) break;
                            shift += 7;
                        }
                        out.append("varint=").append(v);
                    }
                    case 1 -> {
                        out.append("fixed64");
                        i += 8;
                    }
                    case 2 -> {
                        long len = 0;
                        shift = 0;
                        while (true) {
                            int x = b[i++] & 0xff;
                            len |= (long) (x & 0x7f) << shift;
                            if ((x & 0x80) == 0) break;
                            shift += 7;
                        }
                        out.append("bytes[").append(len).append(']');
                        i += (int) len;
                    }
                    case 5 -> {
                        out.append("fixed32");
                        i += 4;
                    }
                    default -> {
                        return out + "?";
                    }
                }
                if (i > b.length) return out + " (truncated?)";
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            return out + " (truncated?)";
        }
        return out.toString();
    }

    private static void probeUnhandledHomePacket(
            GameSession session, int opcode, byte[] header, byte[] payload) {
        if (session == null
                || session.getState() != SessionState.ACTIVE
                || session.getPlayer() == null
                || !Grasscutter.getLogger().isDebugEnabled()) {
            return;
        }

        var player = session.getPlayer();
        int currentSceneId = player.getSceneId();
        int previousSceneId = player.getPrevScene();

        boolean currentIsHome = GameHome.HOME_SCENE_IDS.contains(currentSceneId);
        boolean previousWasHome = GameHome.HOME_SCENE_IDS.contains(previousSceneId);

        if (!currentIsHome && !previousWasHome) {
            return;
        }

        int payloadLength = payload != null ? payload.length : 0;

        /*
         * Home transition/control packets are normally tiny. Avoid logging
         * unrelated large traffic while still allowing empty init packets.
         */
        if (payloadLength > 128) {
            return;
        }

        Grasscutter.getLogger()
                .debug(
                        "[HomeHandshakeProbe] unhandled packet: uid={}, opcode={}, opcodeName={}, "
                                + "currentSceneId={}, previousSceneId={}, worldClass={}, "
                                + "currentRealmId={}, realmList={}, headerLength={}, payloadLength={}, "
                                + "wireFields={}, payloadHex={}",
                        player.getUid(),
                        opcode & 0xFFFF,
                        PacketOpcodesUtils.getOpcodeName(opcode),
                        currentSceneId,
                        previousSceneId,
                        player.getWorld() != null
                                ? player.getWorld().getClass().getSimpleName()
                                : "null",
                        player.getCurrentRealmId(),
                        player.getRealmList(),
                        header != null ? header.length : 0,
                        payloadLength,
                        describeWireFields(payload),
                        payload != null ? Utils.bytesToHex(payload) : "");
    }

    private static String describeWireFields(byte[] payload) {
        if (payload == null || payload.length == 0) {
            return "[]";
        }

        StringJoiner fields = new StringJoiner(", ", "[", "]");

        try {
            CodedInputStream input = CodedInputStream.newInstance(payload);

            while (!input.isAtEnd()) {
                int tag = input.readTag();

                if (tag == 0) {
                    break;
                }

                int fieldNumber = WireFormat.getTagFieldNumber(tag);
                int wireType = WireFormat.getTagWireType(tag);

                switch (wireType) {
                    case WireFormat.WIRETYPE_VARINT ->
                            fields.add(
                                    "f"
                                            + fieldNumber
                                            + "=varint:"
                                            + Long.toUnsignedString(input.readUInt64()));

                    case WireFormat.WIRETYPE_FIXED64 ->
                            fields.add(
                                    "f"
                                            + fieldNumber
                                            + "=fixed64:"
                                            + Long.toUnsignedString(input.readFixed64()));

                    case WireFormat.WIRETYPE_LENGTH_DELIMITED -> {
                        byte[] value = input.readByteArray();
                        fields.add(
                                "f"
                                        + fieldNumber
                                        + "=bytes("
                                        + value.length
                                        + "):"
                                        + Utils.bytesToHex(value));
                    }

                    case WireFormat.WIRETYPE_FIXED32 ->
                            fields.add(
                                    "f"
                                            + fieldNumber
                                            + "=fixed32:"
                                            + Integer.toUnsignedString(input.readFixed32()));

                    default -> {
                        fields.add("f" + fieldNumber + "=wireType:" + wireType);
                        input.skipField(tag);
                    }
                }
            }
        } catch (Exception exception) {
            fields.add("decodeError:" + exception.getClass().getSimpleName());
        }

        return fields.toString();
    }

    private static boolean shouldDump(GameSession session, int opcode) {
        if (PacketOpcodes.BANNED_PACKETS.contains(opcode)) return false;
        return switch (GAME_INFO.logPackets) {
            case ALL -> !PacketOpcodesUtils.LOOP_PACKETS.contains(opcode) || GAME_INFO.isShowLoopPackets;
            case WHITELIST -> SERVER.debugWhitelist.contains(opcode);
            case BLACKLIST -> !SERVER.debugBlacklist.contains(opcode);
            default -> false;
        };
    }


    /** Reads data/probe_replies.txt (see handle()); cached by modification time. */
    static final class ProbeReplies {
        record Probe(int replyOpcode, byte[] payload) {}

        private static final java.io.File FILE = new java.io.File("data/probe_replies.txt");
        private static long lastModified = -1;
        private static java.util.Map<Integer, Probe> probes = java.util.Map.of();

        static synchronized Probe lookup(int opcode) {
            long m = FILE.isFile() ? FILE.lastModified() : 0;
            if (m != lastModified) {
                lastModified = m;
                var map = new java.util.HashMap<Integer, Probe>();
                if (m != 0) {
                    try {
                        for (var line : java.nio.file.Files.readAllLines(FILE.toPath())) {
                            line = line.strip();
                            if (line.isEmpty() || line.startsWith("#")) continue;
                            var f = line.split("\\s+");
                            byte[] data =
                                    f.length < 3 || f[2].equals("-")
                                            ? new byte[0]
                                            : java.util.HexFormat.of().parseHex(f[2]);
                            map.put(Integer.parseInt(f[0]), new Probe(Integer.parseInt(f[1]), data));
                        }
                        Grasscutter.getLogger().info("PROBE: loaded {} reply override(s)", map.size());
                    } catch (Exception e) {
                        Grasscutter.getLogger().warn("PROBE: cannot read {}: {}", FILE, e.toString());
                    }
                }
                probes = map;
            }
            return probes.get(opcode);
        }
    }
}
