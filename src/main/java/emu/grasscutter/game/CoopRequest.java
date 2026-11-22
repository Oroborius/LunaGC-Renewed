package emu.grasscutter.game;

import emu.grasscutter.game.player.Player;

public class CoopRequest {
    // Co-op "request to join" window. The host must approve within this time or the
    // request is dropped. The stock value (10s) is far too short once a human (or the
    // automated test harness) has to open the pause menu, switch to the Co-Op panel and
    // confirm the join dialog across separate clients -- the approve routinely lands after
    // expiry, applyEnterMpReply() silently returns, and the joiner is stuck at 1/4.
    // Raised to 120s so a real approval always finds a live request.
    private static final long REQUEST_TTL_MS = 120000;

    private final Player requester;
    private final long requestTime;
    private final long expireTime;

    public CoopRequest(Player requester) {
        this.requester = requester;
        this.requestTime = System.currentTimeMillis();
        this.expireTime = this.requestTime + REQUEST_TTL_MS;
    }

    public Player getRequester() {
        return requester;
    }

    public long getRequestTime() {
        return requestTime;
    }

    public long getExpireTime() {
        return expireTime;
    }

    public long getAgeMs() {
        return System.currentTimeMillis() - requestTime;
    }

    public boolean isExpired() {
        return System.currentTimeMillis() > getExpireTime();
    }
}
