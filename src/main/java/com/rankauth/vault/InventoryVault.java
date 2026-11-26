package com.rankauth.vault;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.UUID;

/**
 * Holds a player's whole inventory (storage, armor, off-hand, cursor) on disk
 * while they are unauthenticated. The snapshot is written before the live
 * inventory is cleared and is deleted only after a successful restore, so a
 * crash or a failed restore never loses items: the file stays and the next
 * join retries the restore.
 */
public final class InventoryVault {

    private final JavaPlugin plugin;
    private final Path dir;

    public InventoryVault(JavaPlugin plugin) {
        this.plugin = plugin;
        this.dir = plugin.getDataFolder().toPath().resolve("vault");
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            plugin.getLogger().severe("Cannot create inventory vault directory: " + e.getMessage());
        }
    }

    private Path file(UUID uuid) {
        return dir.resolve(uuid + ".bin");
    }

    public boolean hasPending(UUID uuid) {
        return Files.exists(file(uuid));
    }

    /**
     * Snapshots then clears the player's inventory.
     * Returns false, and leaves the inventory untouched, if the snapshot could not be
     * written or a snapshot from an earlier session is still on disk (it is never overwritten).
     */
    public boolean stash(Player player) {
        Path target = file(player.getUniqueId());
        if (Files.exists(target)) {
            plugin.getLogger().severe("Unrestored inventory snapshot exists for " + player.getName() + ": " + target);
            return false;
        }
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        ItemStack[] packed = new ItemStack[contents.length + 1];
        for (int i = 0; i < contents.length; i++) {
            packed[i] = contents[i] == null ? new ItemStack(Material.AIR) : contents[i];
        }
        ItemStack cursor = player.getItemOnCursor();
        packed[contents.length] = cursor == null ? new ItemStack(Material.AIR) : cursor;

        Path tmp = dir.resolve(player.getUniqueId() + ".bin.tmp");
        try {
            byte[] data = ItemStack.serializeItemsAsBytes(packed);
            Files.write(tmp, data);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target);
            }
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().severe("Could not snapshot inventory of " + player.getName() + ": " + e);
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // nothing more to do
            }
            return false;
        }

        inventory.clear();
        player.setItemOnCursor(null);
        player.updateInventory();
        return true;
    }

    /**
     * Puts the snapshot back and deletes it. Returns true when there was nothing to restore
     * or the restore succeeded; false when the snapshot is kept on disk because it could not be applied.
     */
    public boolean restore(Player player) {
        Path source = file(player.getUniqueId());
        if (!Files.exists(source)) return true;
        try {
            ItemStack[] items = ItemStack.deserializeItemsFromBytes(Files.readAllBytes(source));
            PlayerInventory inventory = player.getInventory();
            int slots = inventory.getContents().length;
            if (items.length != slots + 1) {
                throw new IllegalStateException("snapshot has " + items.length + " entries, expected " + (slots + 1));
            }
            inventory.setContents(Arrays.copyOf(items, slots));
            player.setItemOnCursor(items[slots]);
            player.updateInventory();
            Files.deleteIfExists(source);
            return true;
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().severe("Could not restore inventory of " + player.getName()
                    + "; snapshot kept at " + source + ": " + e);
            return false;
        }
    }
}
