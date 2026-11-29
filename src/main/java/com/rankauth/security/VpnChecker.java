package com.rankauth.security;

import com.rankauth.config.ConfigManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Asks an IP reputation API whether an address belongs to a VPN, proxy, Tor exit
 * or (optionally) a hosting/datacenter range. Results are cached, and a failing
 * or slow API never blocks a player: an unknown answer counts as "not a VPN".
 *
 * The response is matched by key name instead of a fixed schema, so ip-api.com,
 * proxycheck.io, ipapi.is and similar providers all work with just a URL change.
 * Blocking call - only use it off the main thread.
 */
public final class VpnChecker {

    private static final Pattern PROXY = Pattern.compile(
            "\"(proxy|vpn|tor|is_vpn|is_proxy|is_tor)\"\\s*:\\s*\"?(true|yes)\"?", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOSTING = Pattern.compile(
            "\"(hosting|is_datacenter)\"\\s*:\\s*\"?(true|yes)\"?", Pattern.CASE_INSENSITIVE);
    private static final Pattern FAILED = Pattern.compile(
            "\"status\"\\s*:\\s*\"(fail|error)\"", Pattern.CASE_INSENSITIVE);

    private static final long UNKNOWN_TTL_MS = 2 * 60_000L;
    private static final int CACHE_LIMIT = 4000;

    private record Entry(Boolean flagged, long expiresAt) {
    }

    private final JavaPlugin plugin;
    private final ConfigManager config;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private volatile long lastWarnAt;

    public VpnChecker(JavaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
    }

    /** TRUE = VPN/proxy, FALSE = clean, null = could not be determined. */
    public Boolean isVpn(String ip) {
        long now = System.currentTimeMillis();
        Entry hit = cache.get(ip);
        if (hit != null && hit.expiresAt() > now) return hit.flagged();

        Boolean result = query(ip);
        long ttl = result == null ? UNKNOWN_TTL_MS : Math.max(1, config.vpnCacheMinutes()) * 60_000L;
        if (cache.size() > CACHE_LIMIT) {
            cache.values().removeIf(e -> e.expiresAt() <= now);
            if (cache.size() > CACHE_LIMIT) cache.clear();
        }
        cache.put(ip, new Entry(result, now + ttl));
        return result;
    }

    public void clearCache() {
        cache.clear();
    }

    private Boolean query(String ip) {
        try {
            String url = config.vpnProviderUrl().replace("{ip}", ip).replace("{key}", config.vpnApiKey());
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(500, config.vpnTimeoutMillis())))
                    .header("User-Agent", "RankAuth")
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                warnOnce("VPN servisi " + response.statusCode() + " döndürdü, kontrol atlandı.");
                return null;
            }
            String body = response.body();
            if (body == null || FAILED.matcher(body).find()) return null;
            if (PROXY.matcher(body).find()) return Boolean.TRUE;
            if (config.vpnBlockHosting() && HOSTING.matcher(body).find()) return Boolean.TRUE;
            return Boolean.FALSE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            warnOnce("VPN servisine ulaşılamadı, kontrol atlandı: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** One warning per minute at most, so an API outage does not flood the console. */
    private void warnOnce(String message) {
        long now = System.currentTimeMillis();
        if (now - lastWarnAt < 60_000L) return;
        lastWarnAt = now;
        plugin.getLogger().warning(message);
    }
}
