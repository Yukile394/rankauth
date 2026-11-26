package com.rankauth.listener;

import com.rankauth.auth.AuthManager;
import com.rankauth.auth.PlayerSession;
import com.rankauth.auth.SessionManager;
import com.rankauth.config.ConfigManager;
import com.rankauth.util.Ui;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class PlayerConnectionListener implements Listener {

    private final JavaPlugin plugin;
    private final AuthManager authManager;
    private final SessionManager sessions;
    private final ConfigManager config;

    public PlayerConnectionListener(JavaPlugin plugin, AuthManager authManager, SessionManager sessions, ConfigManager config) {
        this.plugin = plugin;
        this.authManager = authManager;
        this.sessions = sessions;
        this.config = config;
    }

    /**
     * Refuses a connection while the account is locked out after repeated wrong
     * passwords, and refuses a second connection under a name/UUID that is
     * already online (the existing connection is never touched).
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onLogin(PlayerLoginEvent event) {
        Player incoming = event.getPlayer();

        if (authManager.isLoginLocked(incoming.getUniqueId())) {
            long remaining = authManager.getLoginLockRemainingSeconds(incoming.getUniqueId());
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                    config.kick("login-locked", Ui.Tone.ERROR, "sure", AuthManager.formatDuration(remaining)));
            return;
        }

        for (Player online : Bukkit.getOnlinePlayers()) {
            boolean sameUuid = online.getUniqueId().equals(incoming.getUniqueId());
            boolean sameName = online.getName().equalsIgnoreCase(incoming.getName());
            if (sameUuid || sameName) {
                event.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                        config.kick("duplicate-connection", Ui.Tone.ERROR));
                return;
            }
        }
    }

    /** Join broadcasts are suppressed so only this plugin's messages reach the chat. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoinMessage(PlayerJoinEvent event) {
        event.joinMessage(null);
    }

    /**
     * LOWEST, synchronous: the session, inventory vault and visibility restrictions
     * are applied in the join event itself, before any other plugin's join handler.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        authManager.beginAuthFlow(event.getPlayer());
    }

    /** A restricted player leaving (kick, timeout, disconnect) is not announced. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuitMessage(PlayerQuitEvent event) {
        PlayerSession session = sessions.get(event.getPlayer().getUniqueId());
        if (session != null && session.isRestricted()) {
            event.quitMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        // Returns the vaulted items before the server saves player data, removes the
        // barrier block and the session with its tasks.
        authManager.handleQuit(event.getPlayer());
        sessions.remove(event.getPlayer().getUniqueId());
    }
}
