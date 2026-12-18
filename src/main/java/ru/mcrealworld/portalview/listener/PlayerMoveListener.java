package ru.mcrealworld.portalview.listener;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;
import ru.mcrealworld.portalview.PortalViewPlugin;

public class PlayerMoveListener implements Listener {

    private final PortalViewPlugin plugin;
    private BukkitTask viewTask;

    public PlayerMoveListener(PortalViewPlugin plugin) {
        this.plugin = plugin;
    }

    public void startViewTask() {
        stopViewTask();
        long interval = plugin.getPluginConfig().getUpdateIntervalTicks();
        this.viewTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!plugin.getPluginConfig().isViewEnabled()) return;
            for (Player player : Bukkit.getOnlinePlayers()) {
                plugin.getRenderer().updatePlayerView(player);
            }
        }, interval, interval);
    }

    public void stopViewTask() {
        if (viewTask != null) {
            viewTask.cancel();
            viewTask = null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.getRenderer().clearPlayerView(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        plugin.getRenderer().clearPlayerView(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getFrom().getWorld() != event.getTo().getWorld()
                || event.getFrom().distanceSquared(event.getTo()) > 256) {
            plugin.getRenderer().clearPlayerView(event.getPlayer());
        }
    }
}
