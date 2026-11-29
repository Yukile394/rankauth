package com.rankauth.listener;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;

/**
 * Removes the kinetic (wall impact) damage taken while flying with an Elytra.
 * Only {@link DamageCause#FLY_INTO_WALL} is touched; fall, fire, mob, void and
 * every other damage cause keep working exactly as before.
 */
public final class ElytraProtectionListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onElytraCrash(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        if (event.getCause() != DamageCause.FLY_INTO_WALL) return;
        event.setCancelled(true);
    }
}
