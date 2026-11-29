package com.rankauth.listener;

import com.rankauth.security.AccessGuard;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerLoginEvent;

/** Feeds connection attempts into the {@link AccessGuard}. */
public final class AccessGuardListener implements Listener {

    private final AccessGuard guard;

    public AccessGuardListener(AccessGuard guard) {
        this.guard = guard;
    }

    /** Async thread: the VPN lookup and the account-limit query may block here safely. */
    @EventHandler(priority = EventPriority.NORMAL)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            guard.onBannedLogin(event.getName(), event.getAddress());
            return;
        }
        AccessGuard.Decision decision = guard.evaluate(event.getUniqueId(), event.getName(), event.getAddress());
        if (decision.kickScreen != null) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, decision.kickScreen);
        }
    }

    /** Vanilla IP/name bans are enforced at this stage, so staff are told about refused IP-ban logins here. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onLoginResult(PlayerLoginEvent event) {
        if (event.getResult() == PlayerLoginEvent.Result.KICK_BANNED) {
            guard.onBannedLogin(event.getPlayer().getName(), event.getRealAddress());
        }
    }
}
