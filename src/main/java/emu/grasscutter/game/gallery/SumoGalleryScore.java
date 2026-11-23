package emu.grasscutter.game.gallery;

import emu.grasscutter.game.world.Scene;
import emu.grasscutter.server.packet.send.PacketSumoGalleryScore;
import java.util.HashMap;
import java.util.Map;
import org.luaj.vm2.LuaTable;

final class SumoGalleryScore {
    private final Map<Integer, Integer> monsterPoints = new HashMap<>();
    private int score;

    SumoGalleryScore(String[] parameters) {
        if (parameters == null) {
            return;
        }
        for (String parameter : parameters) {
            if (parameter == null || parameter.isBlank()) {
                continue;
            }
            for (String entry : parameter.split(",")) {
                var pair = entry.split(":", 2);
                if (pair.length == 2) {
                    try {
                        int monsterId = Integer.parseInt(pair[0].strip());
                        int points = Integer.parseInt(pair[1].strip());
                        if (monsterId > 0 && points > 0) {
                            monsterPoints.putIfAbsent(monsterId, points);
                        }
                    } catch (NumberFormatException ignored) {
                        // Ignore invalid entries without dropping the configured scores for other monsters.
                    }
                }
            }
        }
    }

    boolean update(Scene scene, int ownerUid, LuaTable update) {
        if (update.get("uid").optint(ownerUid) != ownerUid) {
            return false;
        }
        var points = monsterPoints.get(update.get("monster_id").optint(0));
        if (points == null) {
            return false;
        }
        for (var player : scene.getPlayers()) {
            if (player.getUid() == ownerUid) {
                score += points;
                player.sendPacket(new PacketSumoGalleryScore(score));
                return true;
            }
        }
        return false;
    }
}
