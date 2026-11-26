package com.rankauth.hub;

import com.rankauth.config.ConfigManager;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.regex.Pattern;

/**
 * Sends a freshly authenticated player to the lobby by running the hub plugin's
 * command from the console. There is deliberately no fallback teleport: if the
 * hub plugin is missing or the command is rejected, nobody is moved by this class.
 */
public final class HubIntegration {

    private static final Pattern SAFE_PLAYER_NAME = Pattern.compile("[A-Za-z0-9_.\\-]{1,32}");

    private final JavaPlugin plugin;
    private final ConfigManager config;

    public HubIntegration(JavaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
        String provider = findProvider();
        if (provider == null) {
            plugin.getLogger().warning("No hub plugin (" + String.join(", ", config.hubPluginNames())
                    + ") is enabled; players will not be sent to a lobby after login.");
        } else {
            plugin.getLogger().info("Hub plugin detected: " + provider);
        }
    }

    private String findProvider() {
        for (String name : config.hubPluginNames()) {
            Plugin candidate = plugin.getServer().getPluginManager().getPlugin(name);
            if (candidate != null && candidate.isEnabled()) {
                return candidate.getName();
            }
        }
        return null;
    }

    /** Must be called on the main thread. Returns true only if the console command was executed. */
    public boolean sendToHub(Player player) {
        if (!player.isOnline()) return false;
        if (findProvider() == null) {
            plugin.getLogger().warning("Hub plugin is not enabled; " + player.getName() + " was not teleported.");
            return false;
        }
        String name = player.getName();
        if (!SAFE_PLAYER_NAME.matcher(name).matches()) {
            plugin.getLogger().warning("Refusing to build a hub command for unusual player name.");
            return false;
        }
        String command = config.hubConsoleCommand().replace("{player}", name).trim();
        if (command.startsWith("/")) command = command.substring(1);
        if (command.isEmpty()) return false;

        boolean executed = plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), command);
        if (!executed) {
            plugin.getLogger().warning("Hub command was not accepted: /" + command);
        }
        return executed;
    }
}
