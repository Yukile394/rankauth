package com.rankauth.util;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.function.Predicate;

/**
 * While a player is unauthenticated they are hidden from every other online
 * player (which also removes them from the player list) and every other player
 * is hidden from them, so their TAB list shows nobody else.
 */
public final class TabVisibility {

    private TabVisibility() {}

    public static void hideFromEveryone(Plugin plugin, Player restricted) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.equals(restricted)) continue;
            other.hidePlayer(plugin, restricted);
            restricted.hidePlayer(plugin, other);
        }
    }

    /** Re-shows the player to everyone who is not themselves still restricted (and vice versa). */
    public static void restoreVisibility(Plugin plugin, Player player, Predicate<Player> stillRestricted) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.equals(player) || stillRestricted.test(other)) continue;
            other.showPlayer(plugin, player);
            player.showPlayer(plugin, other);
        }
    }
}
