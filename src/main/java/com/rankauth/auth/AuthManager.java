package com.rankauth.auth;

import com.rankauth.config.ConfigManager;
import com.rankauth.database.DatabaseManager;
import com.rankauth.email.EmailService;
import com.rankauth.hub.HubIntegration;
import com.rankauth.model.OpIpRecord;
import com.rankauth.model.PlayerAccount;
import com.rankauth.security.PasswordUtil;
import com.rankauth.util.AuthTimer;
import com.rankauth.util.ColorUtil;
import com.rankauth.util.TabVisibility;
import com.rankauth.util.Ui;
import com.rankauth.vault.InventoryVault;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.boss.BossBar;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class AuthManager {

    private final JavaPlugin plugin;
    private final ConfigManager config;
    private final DatabaseManager db;
    private final EmailService email;
    private final SessionManager sessions;
    private final HubIntegration hub;
    private final InventoryVault vault;

    /** Survive a kick/rejoin (PlayerSession does not): consecutive wrong passwords per account. */
    private final Map<UUID, Integer> failedAttempts = new ConcurrentHashMap<>();
    /** Account UUID -> epoch millis until which logging in is refused. */
    private final Map<UUID, Long> loginLockouts = new ConcurrentHashMap<>();

    public AuthManager(JavaPlugin plugin, ConfigManager config, DatabaseManager db,
                       EmailService email, SessionManager sessions, HubIntegration hub,
                       InventoryVault vault) {
        this.plugin = plugin;
        this.config = config;
        this.db = db;
        this.email = email;
        this.sessions = sessions;
        this.hub = hub;
        this.vault = vault;
    }

    // ------------------------------------------------------------------ lockout

    public boolean isLoginLocked(UUID uuid) {
        Long until = loginLockouts.get(uuid);
        if (until == null) return false;
        if (until <= System.currentTimeMillis()) {
            loginLockouts.remove(uuid);
            return false;
        }
        return true;
    }

    public long getLoginLockRemainingSeconds(UUID uuid) {
        Long until = loginLockouts.get(uuid);
        if (until == null) return 0;
        return Math.max(0, (until - System.currentTimeMillis() + 999) / 1000);
    }

    private void lockLogin(UUID uuid, long seconds) {
        loginLockouts.put(uuid, System.currentTimeMillis() + (seconds * 1000L));
    }

    public static String formatDuration(long seconds) {
        long minutes = seconds / 60;
        long rest = seconds % 60;
        if (minutes > 0 && rest > 0) return minutes + " dk " + rest + " sn";
        if (minutes > 0) return minutes + " dk";
        return rest + " sn";
    }

    private int attemptsLeft(UUID uuid) {
        int max = Math.max(1, config.maxFailedLoginAttempts());
        return Math.max(0, max - failedAttempts.getOrDefault(uuid, 0));
    }

    // ------------------------------------------------------------------ join flow

    /**
     * Called synchronously from the join event. Everything that restricts the
     * player (session, inventory vault, visibility) happens here, before the
     * account lookup, so there is no unrestricted window and a failed lookup
     * leaves the player kicked instead of free.
     */
    public void beginAuthFlow(Player player) {
        UUID uuid = player.getUniqueId();
        PlayerSession session = sessions.getOrCreate(uuid, AuthStage.PENDING);
        session.stage = AuthStage.PENDING;
        session.originalLocation = player.getLocation().clone();

        if (!vault.restore(player) || !vault.stash(player)) {
            plugin.getLogger().severe("Inventory vault unavailable for " + player.getName() + ", connection refused.");
            player.kick(config.kick("system-error", Ui.Tone.ERROR));
            return;
        }
        TabVisibility.hideFromEveryone(plugin, player);

        db.getAccount(uuid).whenComplete((accountOpt, err) ->
                Bukkit.getScheduler().runTask(plugin, () -> onAccountLoaded(player, session, accountOpt, err)));
    }

    private void onAccountLoaded(Player player, PlayerSession session, Optional<PlayerAccount> accountOpt, Throwable err) {
        if (!player.isOnline() || sessions.get(player.getUniqueId()) != session) return;
        if (err != null || accountOpt == null) {
            plugin.getLogger().warning("Failed to load account for " + player.getName()
                    + (err != null ? ": " + err.getMessage() : ""));
            player.kick(config.kick("system-error", Ui.Tone.ERROR));
            return;
        }

        Location safeLoc = buildSafeLocation(player);
        session.safeLocation = safeLoc;
        if (!player.teleport(safeLoc)) {
            plugin.getLogger().warning("Auth platform teleport was refused for " + player.getName()
                    + "; movement is still clamped.");
        }
        placeBarrier(session, safeLoc);
        startAmbientMusic(player, session);

        boolean register = accountOpt.isEmpty();
        session.stage = register ? AuthStage.AWAITING_REGISTER : AuthStage.AWAITING_LOGIN;
        startTimeout(player, session, register ? config.registrationTimeSeconds() : config.loginTimeSeconds());
        sendAuthChat(player, register);
        startUiLoop(player, session);
    }

    private Location buildSafeLocation(Player player) {
        World world = player.getWorld();
        double safeY = (world.getEnvironment() == World.Environment.NETHER) ? 120 : 320;
        safeY = Math.min(safeY, world.getMaxHeight() - 5);
        Location current = player.getLocation();
        return new Location(world, current.getX(), safeY, current.getZ(), current.getYaw(), current.getPitch());
    }

    // ------------------------------------------------------------------ screens

    private void sendAuthChat(Player player, boolean register) {
        List<String> lines = config.screenLines(register);
        player.sendMessage(Component.empty());
        player.sendMessage(Ui.headline(config.screenTitle(register).replace("{player}", player.getName())));
        for (int i = 0; i < lines.size(); i++) {
            boolean last = i == lines.size() - 1;
            player.sendMessage(Ui.plainLine(lines.get(i), last ? Ui.Tone.BRAND : Ui.Tone.INFO));
        }
        player.sendMessage(Component.empty());
    }

    private void sendAuthTitle(Player player, boolean register, boolean first) {
        Component main = Ui.headline(config.screenTitle(register).replace("{player}", player.getName()));
        Component sub = Ui.instruction(config.screenLines(register));
        // Re-sent every two seconds with a three second stay, so it never fades while auth is pending.
        player.showTitle(Title.title(main, sub, Title.Times.times(
                first ? Duration.ofMillis(400) : Duration.ZERO, Duration.ofSeconds(3), Duration.ofMillis(500))));
    }

    private void startUiLoop(Player player, PlayerSession session) {
        if (session.uiTask != null) {
            session.uiTask.cancel();
        }
        final int[] tick = {0};
        session.uiTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            AuthStage stage = session.stage;
            if (!player.isOnline() || (stage != AuthStage.AWAITING_REGISTER && stage != AuthStage.AWAITING_LOGIN)) {
                if (session.uiTask != null) session.uiTask.cancel();
                return;
            }
            boolean register = stage == AuthStage.AWAITING_REGISTER;
            if (tick[0] % 2 == 0) {
                sendAuthTitle(player, register, tick[0] == 0);
            }
            String bar = Ui.fill(config.actionBar(register),
                    "hak", String.valueOf(attemptsLeft(player.getUniqueId())),
                    "min", String.valueOf(config.minimumPasswordLength()));
            player.sendActionBar(Ui.plainLine(bar, Ui.Tone.INFO));
            tick[0]++;
        }, 0L, 20L);
    }

    private void sendSuccessTitle(Player player) {
        player.showTitle(Title.title(Ui.plainLine(config.successTitle(), Ui.Tone.SUCCESS), Component.empty(),
                Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(2), Duration.ofMillis(500))));
    }

    private void playSuccessSound(Player player) {
        Sound sound;
        try {
            sound = Sound.valueOf(config.successSound()
                    .replace("minecraft:", "").toUpperCase(Locale.ROOT).replace('.', '_'));
        } catch (IllegalArgumentException ex) {
            sound = Sound.ENTITY_PLAYER_LEVELUP;
        }
        if (player.isOnline()) {
            player.playSound(player.getLocation(), sound, 1f, 1f);
        }
    }

    // ------------------------------------------------------------------ barrier / music / timer

    private void placeBarrier(PlayerSession session, Location safeLoc) {
        org.bukkit.block.Block block = safeLoc.clone().subtract(0, 1, 0).getBlock();
        session.barrierLocation = block.getLocation();
        session.barrierPreviousType = block.getType();
        block.setType(Material.BARRIER, false);
    }

    private void releaseBarrier(PlayerSession session) {
        if (session.barrierLocation != null) {
            Material previous = session.barrierPreviousType != null ? session.barrierPreviousType : Material.AIR;
            session.barrierLocation.getBlock().setType(previous, false);
            session.barrierLocation = null;
            session.barrierPreviousType = null;
        }
    }

    private void startAmbientMusic(Player player, PlayerSession session) {
        if (!config.musicEnabled()) return;
        if (session.musicTask != null) return;
        Sound sound;
        try {
            sound = Sound.valueOf(config.musicSound()
                    .replace("minecraft:", "").toUpperCase(Locale.ROOT).replace('.', '_'));
        } catch (IllegalArgumentException ex) {
            sound = Sound.MUSIC_DISC_CAT;
        }
        final Sound finalSound = sound;
        long periodTicks = Math.max(20L, config.musicLoopSeconds() * 20L);
        Runnable play = () -> {
            if (player.isOnline()) {
                player.playSound(player.getLocation(), finalSound, SoundCategory.MUSIC,
                        config.musicVolume(), config.musicPitch());
            }
        };
        play.run();
        session.musicTask = Bukkit.getScheduler().runTaskTimer(plugin, play, periodTicks, periodTicks);
    }

    private void stopAmbientMusic(Player player, PlayerSession session) {
        if (session.musicTask != null) {
            session.musicTask.cancel();
            session.musicTask = null;
        }
        if (player.isOnline()) {
            player.stopSound(SoundCategory.MUSIC);
        }
    }

    private void startTimeout(Player player, PlayerSession session, int seconds) {
        sessions.cancelTasks(session);
        BossBar bar = AuthTimer.createBar(config.plain("bossbar").replace("{sure}", "0:00"));
        session.bossBar = bar;
        session.secondsRemaining = seconds;
        session.timeoutTask = AuthTimer.start(plugin, player, bar, seconds, config.plain("bossbar"),
                remaining -> session.secondsRemaining = remaining,
                () -> {
                    if (player.isOnline()) {
                        player.kick(config.kick("registration-timeout", Ui.Tone.ERROR));
                    }
                });
    }

    // ------------------------------------------------------------------ /register

    /** /register <şifre> <email> — validates, hashes off the main thread, stores, then finishes auth. */
    public void handleRegisterCommand(Player player, String password, String emailAddress) {
        PlayerSession session = sessions.get(player.getUniqueId());
        if (session == null || session.stage == AuthStage.AUTHENTICATED) {
            player.sendMessage(config.chat("already-logged-in", Ui.Tone.INFO));
            return;
        }
        if (session.stage == AuthStage.PENDING) {
            player.sendMessage(config.chat("checking", Ui.Tone.INFO));
            return;
        }
        if (session.stage != AuthStage.AWAITING_REGISTER) {
            player.sendMessage(config.chat("already-registered", Ui.Tone.WARN));
            return;
        }
        if (PasswordUtil.validate(password, config) != null) {
            player.sendMessage(config.chat("weak-password", Ui.Tone.WARN,
                    "min", String.valueOf(config.minimumPasswordLength())));
            return;
        }
        if (!session.busy.compareAndSet(false, true)) return;

        db.emailExists(emailAddress).whenComplete((exists, err) -> {
            Throwable failure = err;
            String hash = null;
            if (failure == null && !Boolean.TRUE.equals(exists)) {
                try {
                    hash = PasswordUtil.hash(password);
                } catch (RuntimeException ex) {
                    failure = ex;
                }
            }
            final Throwable fail = failure;
            final boolean taken = Boolean.TRUE.equals(exists);
            final String finalHash = hash;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline() || sessions.get(player.getUniqueId()) != session) return;
                if (fail != null) {
                    session.busy.set(false);
                    player.sendMessage(config.chat("register-failed", Ui.Tone.ERROR));
                    plugin.getLogger().warning("Registration pre-check failed for " + player.getName() + ": " + fail.getMessage());
                    return;
                }
                if (taken) {
                    session.busy.set(false);
                    player.sendMessage(config.chat("email-taken", Ui.Tone.WARN));
                    return;
                }
                session.pendingPasswordHash = finalHash;
                session.pendingEmail = emailAddress;
                completeRegistration(player, session);
            });
        });
    }

    private void completeRegistration(Player player, PlayerSession session) {
        long now = System.currentTimeMillis();
        PlayerAccount account = new PlayerAccount(
                player.getUniqueId(), player.getName(), session.pendingPasswordHash,
                session.pendingEmail, true, now, now,
                resolvePlayerIp(player), now + (config.sessionDurationSeconds() * 1000L));

        db.createAccount(account).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || sessions.get(player.getUniqueId()) != session) return;
            session.pendingPasswordHash = null;
            if (err != null) {
                session.busy.set(false);
                player.sendMessage(config.chat("register-failed", Ui.Tone.ERROR));
                plugin.getLogger().warning("Failed to finalize registration for " + player.getName());
                return;
            }
            finishAuth(player, session, "register-success");
        }));
    }

    // ------------------------------------------------------------------ /login

    public void handleLoginCommand(Player player, String password) {
        PlayerSession session = sessions.get(player.getUniqueId());
        if (session == null || session.stage == AuthStage.AUTHENTICATED) {
            player.sendMessage(config.chat("already-logged-in", Ui.Tone.INFO));
            return;
        }
        if (session.stage == AuthStage.PENDING) {
            player.sendMessage(config.chat("checking", Ui.Tone.INFO));
            return;
        }
        if (session.stage != AuthStage.AWAITING_LOGIN) {
            player.sendMessage(config.chat("need-register", Ui.Tone.WARN));
            return;
        }
        if (!session.busy.compareAndSet(false, true)) return;

        db.getAccount(player.getUniqueId()).whenComplete((accountOpt, err) -> {
            Throwable failure = err;
            PlayerAccount account = null;
            boolean matched = false;
            if (failure == null && accountOpt.isPresent()) {
                account = accountOpt.get();
                try {
                    matched = PasswordUtil.matches(password, account.passwordHash); // PBKDF2, off the main thread
                } catch (RuntimeException ex) {
                    failure = ex;
                }
            }
            final PlayerAccount finalAccount = account;
            final boolean ok = matched;
            final Throwable fail = failure;
            Bukkit.getScheduler().runTask(plugin, () -> onLoginChecked(player, session, finalAccount, ok, fail));
        });
    }

    private void onLoginChecked(Player player, PlayerSession session, PlayerAccount account, boolean passwordOk, Throwable failure) {
        if (!player.isOnline() || sessions.get(player.getUniqueId()) != session) return;
        if (failure != null) {
            session.busy.set(false);
            plugin.getLogger().warning("Login check failed for " + player.getName() + ": " + failure.getMessage());
            player.sendMessage(config.chat("try-again", Ui.Tone.ERROR));
            return;
        }
        if (account == null) {
            session.busy.set(false);
            player.sendMessage(config.chat("need-register", Ui.Tone.WARN));
            return;
        }
        if (!passwordOk) {
            onWrongPassword(player);
            return;
        }
        if (config.opSecurityEnabled() && player.isOp()) {
            enforceOpIpLock(player, session);
        } else {
            finalizeLogin(player, session);
        }
    }

    /** Every wrong password disconnects the player; the third in a row also starts the lockout. */
    private void onWrongPassword(Player player) {
        UUID uuid = player.getUniqueId();
        int max = Math.max(1, config.maxFailedLoginAttempts());
        int fails = failedAttempts.merge(uuid, 1, Integer::sum);
        if (fails >= max) {
            failedAttempts.remove(uuid);
            long seconds = Math.max(1, config.failedLoginLockoutSeconds());
            lockLogin(uuid, seconds);
            player.kick(config.kick("login-locked-kick", Ui.Tone.ERROR,
                    "deneme", String.valueOf(max), "sure", formatDuration(seconds)));
            return;
        }
        player.kick(config.kick("wrong-password-kick", Ui.Tone.ERROR, "hak", String.valueOf(max - fails)));
    }

    private String resolvePlayerIp(Player player) {
        if (player.getAddress() == null) return "unknown";
        return player.getAddress().getAddress().getHostAddress();
    }

    private void enforceOpIpLock(Player player, PlayerSession session) {
        String currentIp = resolvePlayerIp(player);
        db.getOpIpRecord(player.getUniqueId()).whenComplete((recordOpt, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || sessions.get(player.getUniqueId()) != session) return;
            if (err != null) {
                session.busy.set(false);
                plugin.getLogger().warning("OP IP lookup failed for " + player.getName() + ", denying login as a safe default.");
                player.sendMessage(config.chat("op-check-failed", Ui.Tone.ERROR));
                return;
            }
            Optional<OpIpRecord> record = recordOpt;
            if (record.isEmpty()) {
                db.upsertOpIpRecord(player.getUniqueId(), player.getName(), currentIp);
                finalizeLogin(player, session);
                return;
            }
            if (!record.get().trustedIp.equals(currentIp)) {
                session.busy.set(false);
                player.sendMessage(config.chat("op-ip-locked", Ui.Tone.ERROR));
                return;
            }
            finalizeLogin(player, session);
        }));
    }

    private void finalizeLogin(Player player, PlayerSession session) {
        long expiresAt = System.currentTimeMillis() + (config.sessionDurationSeconds() * 1000L);
        db.updateLastLogin(player.getUniqueId(), System.currentTimeMillis());
        db.updateSession(player.getUniqueId(), resolvePlayerIp(player), expiresAt);
        finishAuth(player, session, "login-success");
    }

    // ------------------------------------------------------------------ completion

    private void finishAuth(Player player, PlayerSession session, String successKey) {
        // Items first: if they cannot be returned the player must not be released, and the
        // snapshot stays on disk for the next join to retry.
        if (!vault.restore(player)) {
            player.kick(config.kick("system-error", Ui.Tone.ERROR));
            return;
        }
        UUID uuid = player.getUniqueId();
        sessions.cancelTasks(session);
        stopAmbientMusic(player, session);
        releaseBarrier(session);
        failedAttempts.remove(uuid);
        loginLockouts.remove(uuid);
        session.stage = AuthStage.AUTHENTICATED;
        session.busy.set(false);

        player.clearTitle();
        player.sendActionBar(Component.empty());
        player.sendMessage(config.chat(successKey, Ui.Tone.SUCCESS));
        TabVisibility.restoreVisibility(plugin, player, other -> sessions.isRestricted(other.getUniqueId()));
        playSuccessSound(player);
        sendSuccessTitle(player);

        // One tick later so the success title and sound go out before the hub plugin moves the player.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || !sessions.isAuthenticated(uuid)) return;
            if (!hub.sendToHub(player)) {
                returnToOriginalLocation(player, session);
            }
        }, 1L);
    }

    /** Only used when the hub teleport could not run: puts the player back where they joined, same world. */
    private void returnToOriginalLocation(Player player, PlayerSession session) {
        Location original = session.originalLocation;
        if (original != null && original.getWorld() != null) {
            player.teleport(original);
        }
    }

    // ------------------------------------------------------------------ quit / shutdown

    /** Cleans up everything a restricted player leaves behind and returns their items. */
    public void handleQuit(Player player) {
        PlayerSession session = sessions.get(player.getUniqueId());
        if (session != null && session.isRestricted()) {
            releaseBarrier(session);
        }
        vault.restore(player);
    }

    /** Server stop / plugin disable: give items back and remove barriers before sessions are dropped. */
    public void shutdown() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerSession session = sessions.get(player.getUniqueId());
            if (session != null && session.isRestricted()) {
                releaseBarrier(session);
                player.clearTitle();
                player.sendActionBar(Component.empty());
            }
            vault.restore(player);
        }
    }

    public void removeOpIpLock(CommandSender admin, Player target) {
        db.removeOpIpRecord(target.getUniqueId()).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                admin.sendMessage(ColorUtil.translate("&#FFA500İşlem sırasında bir hata oluştu."));
                return;
            }
            admin.sendMessage(ColorUtil.translate("&#FFB6C1" + target.getName() + " için kayıtlı IP kilidi kaldırıldı."));
        }));
    }

    public SessionManager getSessions() {
        return sessions;
    }
}
