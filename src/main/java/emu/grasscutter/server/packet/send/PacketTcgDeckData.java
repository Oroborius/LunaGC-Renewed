package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;

public final class PacketTcgDeckData extends BasePacket {
    public static final int CASKET_OF_TOMES = 220056;
    private static final int STARTER_DECK_TEMPLATE = 7;
    private static final int STARTER_DECK_SLOT = 1;

    public static void send(Player player) {
        var basicData = new BasePacket(PacketOpcodes.GCGBasicDataNotify);
        basicData.setData(new byte[] {56, 1}); // Duelist level one.
        player.sendPacket(basicData);
        player.sendPacket(new PacketTcgDeckData(player.getInventory().hasItem(CASKET_OF_TOMES, 1)));
        player.sendPacket(new BasePacket(PacketOpcodes.GCGTCTavernChallengeDataNotify));
    }

    private PacketTcgDeckData(boolean hasCasket) {
        super(PacketOpcodes.GCGDSDataNotify);
        var starter = GameData.getTcgDeckDataMap().get(STARTER_DECK_TEMPLATE);
        if (!hasCasket || starter == null) {
            return;
        }

        try {
            var bytes = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(bytes);
            var deckBytes = new ByteArrayOutputStream();
            var deck = CodedOutputStream.newInstance(deckBytes);
            deck.writeUInt32(9, STARTER_DECK_SLOT);
            deck.writeBool(12, true);
            var collection = new LinkedHashMap<Integer, Integer>();
            for (int id : starter.getCharacterList()) {
                deck.writeUInt32(11, id);
                collection.merge(id, 1, Integer::sum);
            }
            for (int id : starter.getCardList()) {
                deck.writeUInt32(14, id);
                collection.merge(id, 1, Integer::sum);
            }
            deck.flush();
            out.writeByteArray(9, deckBytes.toByteArray());
            out.writeUInt32(8, STARTER_DECK_SLOT);
            for (int slot = 1; slot <= 4; slot++) {
                out.writeUInt32(4, slot);
            }
            for (var entry : collection.entrySet()) {
                var cardBytes = new ByteArrayOutputStream();
                var card = CodedOutputStream.newInstance(cardBytes);
                card.writeUInt32(14, entry.getKey());
                card.writeUInt32(4, entry.getValue());
                card.flush();
                out.writeByteArray(5, cardBytes.toByteArray());
            }
            out.flush();
            setData(bytes.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
