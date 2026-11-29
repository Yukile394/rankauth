package com.rankauth.security;

import com.rankauth.auth.SessionManager;
import com.rankauth.config.ConfigManager;
import com.rankauth.database.DatabaseManager;
import com.rankauth.util.Ui;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.InetAddress;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Connection gatekeeper: VPN/proxy block, per-IP account limit, and the staff
 * alerts for IP-banned, VPN and alt-account attempts.
 */
public final class AccessGuard {

    /** Result of a connection check. kickScreen == null means the player may continue. */
    public static final class Decision {
        private static final Decision ALLOW = new Decision(null);
        public final Component kickScreen;

        private Decision(Component kickScreen) {
            this.kickScreen = kickScreen;
        }

        static Decision kick(Component screen) {
            return new Decision(screen);
        }
    }

    private static final long ALERT_COOLDOWN_MS = 5000L;

    private final JavaPlugin plugin;
    private final ConfigManager config;
    private final DatabaseManager db;
    private final SessionManager sessions;
    private final VpnChecker vpn;
    private final Map<String, Long> alertCooldown = new ConcurrentHashMap<>();

    public AccessGuard(JavaPlugin plugin, ConfigManager config, DatabaseManager db,
                       SessionManager sessions, VpnChecker vpn) {
        this.plugin = plugin;
        this.config = config;
        this.db = db;
        this.sessions = sessions;
        this.vpn = vpn;
    }

    // ------------------------------------------------------------------ connection check

    /** Blocking (VPN lookup + database). Call from AsyncPlayerPreLoginEvent, never from the main thread. */
    public Decision evaluate(UUID uuid, String name, InetAddress address) {
        if (address == null) return Decision.ALLOW;
        String ip = address.getHostAddress();

        if (isIpBanned(ip)) {
            alertIpBanned(name, ip);
            return Decision.ALLOW; // the server's own ban screen handles the kick
        }
        if (isLocal(address) || isExempt(name, ip)) return Decision.ALLOW;

        if (config.vpnCheckEnabled()) {
            Boolean flagged = vpn.isVpn(ip);
            if (Boolean.TRUE.equals(flagged)) {
                alert("vpn", name, ip, "alert-vpn", Ui.Tone.WARN);
                return Decision.kick(config.kick("kick-vpn", Ui.Tone.ERROR));
            }
        }

        if (config.accountLimitEnabled()) {
            List<String> others = otherAccounts(uuid, ip);
            int limit = config.accountLimitMax();
            if (others.size() >= limit) {
                alertAltLimit(name, ip, others);
                return Decision.kick(config.kick("kick-alt-limit", Ui.Tone.ERROR, "limit", String.valueOf(limit)));
            }
            if (!others.isEmpty() && config.alertsNotifyAltJoin()) {
                alert("alt-join", name, ip, "alert-alt-join", Ui.Tone.WARN, "hesaplar", String.join(", ", others));
            }
        }
        return Decision.ALLOW;
    }

    /** Called when the server itself refused the login with a ban; alerts staff if it was an IP ban. */
    public void onBannedLogin(String name, InetAddress address) {
        if (address == null) return;
        String ip = address.getHostAddress();
        if (isIpBanned(ip)) alertIpBanned(name, ip);
    }

    /**
     * Second line of defence at registration time, in case several new accounts
     * connected at once and all passed the pre-login check. true = refuse.
     */
    public CompletableFuture<Boolean> registrationBlocked(UUID uuid, String name, String ip) {
        if (!config.accountLimitEnabled() || isLocalIp(ip) || isExempt(name, ip)) {
            return CompletableFuture.completedFuture(false);
        }
        return db.findOtherAccountsOnIp(ip, uuid, lookbackSince()).thenApply(others -> {
            if (others.size() >= config.accountLimitMax()) {
                alertAltLimit(name, ip, others);
                return true;
            }
            return false;
        });
    }

    public Component limitKickScreen() {
        return config.kick("kick-alt-limit", Ui.Tone.ERROR, "limit", String.valueOf(config.accountLimitMax()));
    }

    // ------------------------------------------------------------------ helpers

    private List<String> otherAccounts(UUID uuid, String ip) {
        try {
            return db.findOtherAccountsOnIp(ip, uuid, lookbackSince()).get(4, TimeUnit.SECONDS);
        } catch (Exception e) {
            plugin.getLogger().warning("Hesap limiti kontrol edilemedi (" + e.getClass().getSimpleName() + "), giriş engellenmedi.");
            return List.of();
        }
    }

    private long lookbackSince() {
        int days = config.accountLimitLookbackDays();
        return days <= 0 ? 0L : System.currentTimeMillis() - days * 86_400_000L;
    }

    @SuppressWarnings("deprecation")
    private boolean isIpBanned(String ip) {
        try {
            return Bukkit.getIPBans().contains(ip);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isExempt(String name, String ip) {
        return config.accessExemptNames().contains(name.toLowerCase(Locale.ROOT))
                || config.accessExemptIps().contains(ip);
    }

    private static boolean isLocal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()) {
            return true;
        }
        byte[] raw = a.getAddress();
        return raw.length == 16 && (raw[0] & 0xFE) == 0xFC; // fc00::/7
    }

    private static boolean isLocalIp(String ip) {
        if (ip == null || (ip.indexOf('.') < 0 && ip.indexOf(':') < 0)) return true; // "unknown"
        try {
            return isLocal(InetAddress.getByName(ip)); // literal address, no DNS lookup
        } catch (Exception e) {
            return true;
        }
    }

    // ------------------------------------------------------------------ staff alerts

    private void alertIpBanned(String name, String ip) {
        alert("ip-ban", name, ip, "alert-ip-banned", Ui.Tone.ERROR);
    }

    private void alertAltLimit(String name, String ip, List<String> others) {
        alert("alt-limit", name, ip, "alert-alt-limit", Ui.Tone.ERROR, "hesaplar", String.join(", ", others));
    }

    /** Sends one line to every OP / rankauth.alerts holder who is fully logged in, and to the console. */
    private void alert(String type, String name, String ip, String messageKey, Ui.Tone tone, String... extra) {
        if (!config.alertsEnabled()) return;

        long now = System.currentTimeMillis();
        String key = type + '|' + name.toLowerCase(Locale.ROOT) + '|' + ip;
        Long last = alertCooldown.get(key);
        if (last != null && now - last < ALERT_COOLDOWN_MS) return;
        alertCooldown.put(key, now);
        if (alertCooldown.size() > 256) alertCooldown.values().removeIf(t -> now - t > 60_000L);

        String[] base = {"oyuncu", name, "ipbilgi", config.alertsShowIp() ? " (" + ip + ")" : ""};
        String[] kv = new String[base.length + extra.length];
        System.arraycopy(base, 0, kv, 0, base.length);
        System.arraycopy(extra, 0, kv, base.length, extra.length);

        Component line = config.alertChat(messageKey, tone, kv);
        String plain = Ui.fill(config.plain(messageKey), kv);

        Bukkit.getScheduler().runTask(plugin, () -> {
            plugin.getLogger().warning(plain);
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (!(staff.isOp() || staff.hasPermission("rankauth.alerts"))) continue;
                if (sessions.isRestricted(staff.getUniqueId())) continue;
                staff.sendMessage(line);
            }
        });
    }
}
