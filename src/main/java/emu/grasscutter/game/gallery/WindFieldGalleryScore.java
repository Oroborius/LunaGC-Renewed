package emu.grasscutter.game.gallery;

import emu.grasscutter.game.world.Scene;
import emu.grasscutter.server.packet.send.PacketWindFieldGallery;
import org.luaj.vm2.LuaTable;

final class WindFieldGalleryScore {
    private int currentBallCount;
    private int maxBallCount;
    private int windCount;
    private int coinCount;
    private int defeatedMonsters;
    private int showId;
    private int startedAt;
    private int duration;

    boolean update(Scene scene, LuaTable update) {
        var start = update.get("is_start");
        currentBallCount = readCount(update, "ball_current_count", currentBallCount);
        maxBallCount = readCount(update, "ball_max_count", maxBallCount);
        windCount = readCount(update, "element_ball", windCount);
        coinCount = readCount(update, "coin", coinCount);
        defeatedMonsters = readCount(update, "killed_monster", defeatedMonsters);
        if (!start.isnil()) {
            showId = readCount(update, "show_id", showId);
            startedAt = scene.getSceneTimeSeconds();
            duration = readCount(update, "challenge_time", 0);
        }
        boolean hasScore = !update.get("ball_current_count").isnil() || !update.get("ball_max_count").isnil()
                || !update.get("element_ball").isnil() || !update.get("coin").isnil()
                || !update.get("killed_monster").isnil();
        if (hasScore || !start.isnil()) {
            scene.broadcastPacket(PacketWindFieldGallery.score(showId, startedAt, duration,
                    currentBallCount, maxBallCount, windCount, coinCount, defeatedMonsters));
        }
        if (!start.isnil()) {
            boolean success = update.get("is_success").optboolean(false);
            scene.broadcastPacket(PacketWindFieldGallery.challenge(showId, startedAt, duration,
                    currentBallCount, maxBallCount, start.toboolean(), success));
        }
        return hasScore || !start.isnil();
    }

    private static int readCount(LuaTable update, String key, int fallback) {
        return Math.max(0, update.get(key).optint(fallback));
    }
}
