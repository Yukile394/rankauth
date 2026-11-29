package com.rankauth.config;

import com.rankauth.util.Ui;
import net.kyori.adventure.text.Component;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Central accessor for config.yml values. Resolves secrets (SMTP credentials,
 * DB password) from environment variables first, falling back to config.yml
 * only if the environment variable is not set.
 */
public final class ConfigManager {

    private final JavaPlugin plugin;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    public void reload() {
        plugin.reloadConfig();
    }

    // ---- auth ----
    public int registrationTimeSeconds() {
        return cfg().getInt("auth.registration-time-seconds", 180);
    }

    public int loginTimeSeconds() {
        return cfg().getInt("auth.login-time-seconds", 180);
    }

    public int minimumPasswordLength() {
        return cfg().getInt("auth.minimum-password-length", 10);
    }

    public boolean requireUppercase() {
        return cfg().getBoolean("auth.require-uppercase", true);
    }

    public boolean requireLowercase() {
        return cfg().getBoolean("auth.require-lowercase", true);
    }

    public boolean requireNumber() {
        return cfg().getBoolean("auth.require-number", true);
    }

    public int maxFailedLoginAttempts() {
        return cfg().getInt("auth.max-failed-login-attempts", 3);
    }

    public int failedLoginLockoutSeconds() {
        return cfg().getInt("auth.failed-login-lockout-seconds", 300);
    }

    // ---- verification ----
    public int verificationCodeLength() {
        return cfg().getInt("verification.code-length", 6);
    }

    public int verificationExpirationSeconds() {
        return cfg().getInt("verification.expiration-seconds", 300);
    }

    // ---- database ----
    public String databaseType() {
        return cfg().getString("database.type", "sqlite");
    }

    public String mysqlHost() {
        return cfg().getString("database.mysql.host", "localhost");
    }

    public int mysqlPort() {
        return cfg().getInt("database.mysql.port", 3306);
    }

    public String mysqlDatabase() {
        return cfg().getString("database.mysql.database", "rankauth");
    }

    public String mysqlUsername() {
        return cfg().getString("database.mysql.username", "rankauth");
    }

    public String mysqlPassword() {
        String env = System.getenv("RANKAUTH_DB_PASSWORD");
        if (env != null && !env.isEmpty()) {
            return env;
        }
        return cfg().getString("database.mysql.password", "");
    }

    public boolean mysqlUseSsl() {
        return cfg().getBoolean("database.mysql.use-ssl", false);
    }

    // ---- smtp ----
    public String smtpHost() {
        return cfg().getString("smtp.host", "smtp.example.com");
    }

    public int smtpPort() {
        return cfg().getInt("smtp.port", 587);
    }

    public boolean smtpStartTls() {
        return cfg().getBoolean("smtp.starttls", true);
    }

    public String smtpUsername() {
        String env = System.getenv("RANKAUTH_SMTP_USERNAME");
        if (env != null && !env.isEmpty()) {
            return env;
        }
        return cfg().getString("smtp.username", "");
    }

    public String smtpPassword() {
        String env = System.getenv("RANKAUTH_SMTP_PASSWORD");
        if (env != null && !env.isEmpty()) {
            return env;
        }
        return cfg().getString("smtp.password", "");
    }

    public String smtpFromAddress() {
        return cfg().getString("smtp.from-address", "no-reply@example.com");
    }

    public String smtpFromName() {
        return cfg().getString("smtp.from-name", "RankAuth");
    }

    public String smtpSubject() {
        return cfg().getString("smtp.subject", "Doğrulama Kodu");
    }

    // ---- hub ----
    /** Command run from the console; {player} is replaced with the player's name. */
    public String hubConsoleCommand() {
        return cfg().getString("hub.console-command", "hub {player}");
    }

    /** Plugin names that count as the hub provider; the first enabled one is used. */
    public java.util.List<String> hubPluginNames() {
        java.util.List<String> names = cfg().getStringList("hub.plugin-names");
        return names.isEmpty() ? java.util.List.of("HubThat", "HubShat") : names;
    }

    // ---- op-security ----
    public boolean opSecurityEnabled() {
        return cfg().getBoolean("op-security.enabled", true);
    }

    public boolean behindProxy() {
        return cfg().getBoolean("op-security.behind-proxy", false);
    }

    // ---- session ----
    public boolean sessionEnabled() {
        return cfg().getBoolean("session.enabled", true);
    }

    public int sessionDurationSeconds() {
        return cfg().getInt("session.duration", 60);
    }

    public String messagePrefix() {
        return com.rankauth.util.ColorUtil.translate(cfg().getString("messages.prefix", "Silvera"));
    }

    // ---- messages ----
    /** Used when an older config.yml does not have a newer message yet. */
    private static final java.util.Map<String, String> MESSAGE_FALLBACKS = java.util.Map.of(
            "alert-prefix", "Silvera Güvenlik",
            "alert-ip-banned", "{oyuncu} IP banlı olmasına rağmen sunucuya girmeye çalıştı.{ipbilgi}",
            "alert-vpn", "{oyuncu} VPN/proxy ile girmeye çalıştı, sunucudan atıldı.{ipbilgi}",
            "alert-alt-limit", "{oyuncu} hesap limitine takıldı ve atıldı. Aynı IP'deki hesaplar: {hesaplar}",
            "alert-alt-join", "{oyuncu} yan hesapla giriş yapıyor. Aynı IP'deki diğer hesaplar: {hesaplar}",
            "kick-vpn", "VPN veya proxy ile sunucuya girilemez.\nBağlantını kapatıp tekrar dene.",
            "kick-alt-limit", "Bu bağlantıdan en fazla {limit} hesapla girilebilir.\nBaşka bir hesapla giriş yapmaya çalıştığın için atıldın."
    );

    private String rawMessage(String key) {
        return cfg().getString("messages." + key, MESSAGE_FALLBACKS.getOrDefault(key, key));
    }

    public String message(String key) {
        String raw = rawMessage(key);
        return com.rankauth.util.ColorUtil.translate(raw);
    }

    /** Message text with colour codes stripped (styling is applied by Ui). */
    public String plain(String key) {
        return Ui.strip(rawMessage(key));
    }

    public String prefixPlain() {
        return Ui.strip(cfg().getString("messages.prefix", "Silvera"));
    }

    /** One styled chat line with the plugin prefix. kv = alternating placeholder name / value. */
    public Component chat(String key, Ui.Tone tone, String... kv) {
        return Ui.chat(prefixPlain(), Ui.fill(plain(key), kv), tone);
    }

    /** Staff alert line with the alert prefix (e.g. "Silvera Güvenlik"). */
    public Component alertChat(String key, Ui.Tone tone, String... kv) {
        return Ui.chat(Ui.strip(rawMessage("alert-prefix")), Ui.fill(plain(key), kv), tone);
    }

    /** Styled disconnect screen. */
    public Component kick(String key, Ui.Tone tone, String... kv) {
        return Ui.kickScreen(prefixPlain(), Ui.fill(plain(key), kv), tone);
    }

    // ---- auth screens (chat lines, title, action bar) ----
    public String screenTitle(boolean register) {
        return Ui.strip(cfg().getString("screens." + (register ? "register" : "login") + ".title",
                register ? "Hoş geldin, {player}!" : "Tekrar hoş geldin, {player}!"));
    }

    public java.util.List<String> screenLines(boolean register) {
        java.util.List<String> raw = cfg().getStringList("screens." + (register ? "register" : "login") + ".lines");
        if (raw.isEmpty()) {
            raw = register
                    ? java.util.List.of("Sunucuya kayıt olmak için:", "\"/register <şifre> <email>\"")
                    : java.util.List.of("Giriş yapmak için:", "\"/login <şifre>\"");
        }
        java.util.List<String> clean = new java.util.ArrayList<>();
        for (String line : raw) {
            clean.add(Ui.strip(line));
        }
        return clean;
    }

    public String actionBar(boolean register) {
        return Ui.strip(cfg().getString("actionbar." + (register ? "register" : "login"),
                register ? "Şifren en az {min} karakter olmalı" : "Kalan deneme hakkın: {hak}"));
    }

    public String successTitle() {
        return Ui.strip(cfg().getString("titles.success", "Başarıyla giriş yaptın"));
    }

    // ---- sounds ----
    public String successSound() {
        return cfg().getString("sounds.success", "minecraft:entity.player.levelup");
    }

    // ---- ambient auth music ----
    public boolean musicEnabled() {
        return cfg().getBoolean("music.enabled", true);
    }

    public String musicSound() {
        return cfg().getString("music.sound", "minecraft:music_disc.cat");
    }

    public float musicVolume() {
        return (float) cfg().getDouble("music.volume", 0.6);
    }

    public float musicPitch() {
        return (float) cfg().getDouble("music.pitch", 1.0);
    }

    public int musicLoopSeconds() {
        return cfg().getInt("music.loop-seconds", 185);
    }

    // ---- style ----
    public boolean textShadow() {
        return cfg().getBoolean("style.text-shadow", true);
    }

    // ---- account limit ----
    public boolean accountLimitEnabled() {
        return cfg().getBoolean("account-limit.enabled", true);
    }

    public int accountLimitMax() {
        return Math.max(1, cfg().getInt("account-limit.max-per-ip", 3));
    }

    public int accountLimitLookbackDays() {
        return cfg().getInt("account-limit.lookback-days", 90);
    }

    // ---- vpn check ----
    public boolean vpnCheckEnabled() {
        return cfg().getBoolean("vpn-check.enabled", true);
    }

    public String vpnProviderUrl() {
        return cfg().getString("vpn-check.provider-url", "http://ip-api.com/json/{ip}?fields=status,proxy,hosting");
    }

    public String vpnApiKey() {
        String env = System.getenv("RANKAUTH_VPN_KEY");
        if (env != null && !env.isEmpty()) return env;
        return cfg().getString("vpn-check.api-key", "");
    }

    public boolean vpnBlockHosting() {
        return cfg().getBoolean("vpn-check.block-hosting", true);
    }

    public int vpnTimeoutMillis() {
        return cfg().getInt("vpn-check.timeout-ms", 3000);
    }

    public int vpnCacheMinutes() {
        return cfg().getInt("vpn-check.cache-minutes", 60);
    }

    // ---- exemptions (apply to VPN check and account limit) ----
    public java.util.Set<String> accessExemptNames() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String n : cfg().getStringList("access-exempt.names")) out.add(n.toLowerCase(java.util.Locale.ROOT).trim());
        return out;
    }

    public java.util.Set<String> accessExemptIps() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String ip : cfg().getStringList("access-exempt.ips")) out.add(ip.trim());
        return out;
    }

    // ---- staff alerts ----
    public boolean alertsEnabled() {
        return cfg().getBoolean("alerts.enabled", true);
    }

    public boolean alertsShowIp() {
        return cfg().getBoolean("alerts.show-ip", true);
    }

    public boolean alertsNotifyAltJoin() {
        return cfg().getBoolean("alerts.notify-alt-join", true);
    }
}
