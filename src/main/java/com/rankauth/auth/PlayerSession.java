package com.rankauth.auth;

import org.bukkit.Location;
import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PlayerSession {

    public final UUID uuid;
    public volatile AuthStage stage;
    public volatile Location safeLocation;
    /** Where the player stood when they joined; used only if the hub teleport cannot run. */
    public volatile Location originalLocation;

    // Registration flow scratch state
    public volatile String pendingPasswordHash;
    public volatile String pendingEmail;

    // Timer / UI state
    public volatile BukkitTask timeoutTask;
    public volatile BukkitTask bossBarTask;
    public volatile BukkitTask uiTask;
    public volatile Object bossBar; // org.bukkit.boss.BossBar
    public volatile int secondsRemaining;

    // Anti-fall barrier placed beneath safeLocation while unauthenticated.
    public volatile Location barrierLocation;
    public volatile org.bukkit.Material barrierPreviousType;

    public volatile BukkitTask musicTask;

    /** True while a register/login request is being processed, so commands cannot overlap. */
    public final AtomicBoolean busy = new AtomicBoolean(false);
    public volatile long lastNoticeAt;

    public PlayerSession(UUID uuid, AuthStage stage) {
        this.uuid = uuid;
        this.stage = stage;
    }

    public boolean isRestricted() {
        return stage != AuthStage.AUTHENTICATED;
    }
}
