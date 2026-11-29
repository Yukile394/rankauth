package com.rankauth.listener;

import com.rankauth.auth.AuthStage;
import com.rankauth.auth.PlayerSession;
import com.rankauth.auth.SessionManager;
import com.rankauth.config.ConfigManager;
import com.rankauth.util.Ui;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Location;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

import java.util.Locale;
import java.util.Set;

/**
 * Everything an unauthenticated (including still-loading) player must not do.
 * Inventory contents are additionally removed by the InventoryVault; the
 * cancellations here cover the gaps (cursor, creative slots, containers, drops).
 */
public final class RestrictionListener implements Listener {

    private static final Set<String> ALLOWED_COMMANDS = Set.of("/login", "/register");
    private static final Set<String> ALLOWED_COMMAND_NAMES = Set.of("login", "register");

    private final SessionManager sessions;
    private final ConfigManager config;

    public RestrictionListener(SessionManager sessions, ConfigManager config) {
        this.sessions = sessions;
        this.config = config;
    }

    private PlayerSession restrictedSession(Player player) {
        PlayerSession session = sessions.get(player.getUniqueId());
        if (session == null || !session.isRestricted()) return null;
        return session;
    }

    private boolean restricted(Player player) {
        return restrictedSession(player) != null;
    }

    private boolean restricted(HumanEntity entity) {
        return entity instanceof Player p && restricted(p);
    }

    /** Short reminder, throttled so held keys or spam do not flood the chat. */
    private void notice(Player player, PlayerSession session) {
        long now = System.currentTimeMillis();
        if (now - session.lastNoticeAt < 1500L) return;
        session.lastNoticeAt = now;
        String key = session.stage == AuthStage.PENDING ? "checking"
                : session.stage == AuthStage.AWAITING_LOGIN ? "need-login" : "need-register";
        player.sendMessage(config.chat(key, Ui.Tone.WARN));
    }

    // ------------------------------------------------------------------ movement / damage

    @EventHandler(priority = EventPriority.HIGH)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        PlayerSession session = restrictedSession(player);
        if (session == null) return;

        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;

        boolean positionChanged = from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ();
        if (positionChanged) {
            Location safe = session.safeLocation != null ? session.safeLocation.clone() : from.clone();
            safe.setYaw(to.getYaw());
            safe.setPitch(to.getPitch());
            event.setTo(safe);
            // No platform under the player any more, so never let fall distance build up while held in place.
            player.setFallDistance(0f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!restricted(player)) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDealDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && restricted(player)) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ chat

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        PlayerSession session = restrictedSession(player);
        if (session == null) return;
        event.setCancelled(true);
        notice(player, session);
    }

    /** Messages from other players never reach someone who is still authenticating. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChatViewers(AsyncChatEvent event) {
        event.viewers().removeIf(audience -> audience instanceof Player p && restricted(p));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        if (restricted(event.getPlayer())) {
            event.message(null);
        }
    }

    // ------------------------------------------------------------------ commands

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        PlayerSession session = restrictedSession(player);
        if (session == null) return;

        String raw = event.getMessage().toLowerCase(Locale.ROOT).trim();
        String base = raw.split("\\s+")[0];
        if (!ALLOWED_COMMANDS.contains(base)) {
            event.setCancelled(true);
            notice(player, session);
        }
    }

    /** Hides every other command from the client-side command list. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommandList(PlayerCommandSendEvent event) {
        if (!restricted(event.getPlayer())) return;
        event.getCommands().removeIf(name -> !ALLOWED_COMMAND_NAMES.contains(name));
    }

    // ------------------------------------------------------------------ inventory / items

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (restricted(event.getWhoClicked())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryCreative(InventoryCreativeEvent event) {
        if (restricted(event.getWhoClicked())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (restricted(event.getWhoClicked())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && restricted(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    // ------------------------------------------------------------------ world interaction

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockBreak(BlockBreakEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (restricted(event.getPlayer())) event.setCancelled(true);
    }
}
