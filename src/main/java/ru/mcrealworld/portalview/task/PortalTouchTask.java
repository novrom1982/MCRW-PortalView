package ru.mcrealworld.portalview.task;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.data.Directional;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.Inventory;
import org.bukkit.loot.LootTable;
import org.bukkit.scheduler.BukkitTask;
import ru.mcrealworld.portalview.PortalViewPlugin;
import ru.mcrealworld.portalview.config.PluginConfig;
import ru.mcrealworld.portalview.model.ChestData;
import ru.mcrealworld.portalview.model.PortalFrame;
import ru.mcrealworld.portalview.model.PortalPair;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class PortalTouchTask {

    private final PortalViewPlugin plugin;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private final AtomicInteger currentIndex = new AtomicInteger(0);
    private int totalCount = 0;
    private BukkitTask autoTask;

    public PortalTouchTask(PortalViewPlugin plugin) {
        this.plugin = plugin;
    }

    public void startAutoScheduler() {
        stopAutoScheduler();
        int hours = plugin.getPluginConfig().getAutoTouchIntervalHours();
        if (hours <= 0) return;

        long intervalTicks = hours * 3600L * 20L;
        this.autoTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                () -> startTouch(Bukkit.getConsoleSender()),
                intervalTicks,
                intervalTicks
        );
    }

    public void stopAutoScheduler() {
        if (autoTask != null) {
            autoTask.cancel();
            autoTask = null;
        }
    }

    public void stopTouch(CommandSender sender) {
        if (!running.get()) {
            sender.sendMessage("§7[MCRW-PortalView] Прогрузка сейчас не запущена.");
            return;
        }
        stopRequested.set(true);
        sender.sendMessage("§e[MCRW-PortalView] Остановка прогрузки после текущего шага...");
    }

    public void startTouch(CommandSender sender) {
        List<PortalPair> all = new ArrayList<>(plugin.getPortalStorage().getAllPortals());
        if (all.isEmpty()) {
            plugin.getLangManager().send(sender, "info", Map.of("count", "0", "view", String.valueOf(plugin.getPluginConfig().isViewEnabled())));
            return;
        }

        if (!running.compareAndSet(false, true)) {
            plugin.getLangManager().send(sender, "touch.already-running", Map.of(
                    "current", String.valueOf(currentIndex.get()),
                    "total", String.valueOf(totalCount)
            ));
            return;
        }

        this.stopRequested.set(false);
        this.totalCount = all.size();
        this.currentIndex.set(0);
        AtomicInteger restoredChests = new AtomicInteger(0);

        plugin.getLangManager().send(sender, "touch.started", Map.of("total", String.valueOf(totalCount)));
        processBatch(all, 0, restoredChests, sender);
    }
    private void processBatch(
            List<PortalPair> list,
            int startIdx,
            AtomicInteger restoredChests,
            CommandSender sender
    ) {
        if (!plugin.isEnabled() || stopRequested.get()) {
            running.set(false);
            stopRequested.set(false);
            sender.sendMessage("§c[MCRW-PortalView] Прогрузка остановлена на §6" + startIdx + "/" + totalCount + "§c.");
            return;
        }

        if (startIdx >= list.size()) {
            running.set(false);
            plugin.getLangManager().send(sender, "touch.finished", Map.of(
                    "total", String.valueOf(totalCount),
                    "cached", String.valueOf(totalCount),
                    "chests", String.valueOf(restoredChests.get())
            ));
            return;
        }

        PluginConfig cfg = plugin.getPluginConfig();
        int batchSize = cfg.getPortalsPerBatch();
        int endIdx = Math.min(startIdx + batchSize, list.size());

        List<CompletableFuture<Void>> batchFutures = new ArrayList<>();
        for (int i = startIdx; i < endIdx; i++) {
            batchFutures.add(touchSinglePortal(list.get(i), restoredChests));
        }

        CompletableFuture.allOf(batchFutures.toArray(new CompletableFuture[0])).thenRun(() -> {
            currentIndex.set(endIdx);
            if (endIdx % 50 == 0 && endIdx < list.size()) {
                Bukkit.getScheduler().runTask(plugin, () ->
                        plugin.getLangManager().send(sender, "touch.progress", Map.of(
                                "current", String.valueOf(endIdx),
                                "total", String.valueOf(totalCount),
                                "chests", String.valueOf(restoredChests.get())
                        ))
                );
            }

            Bukkit.getScheduler().runTaskLater(
                    plugin,
                    () -> processBatch(list, endIdx, restoredChests, sender),
                    cfg.getBatchDelayTicks()
            );
        });
    }

    private CompletableFuture<Void> touchSinglePortal(PortalPair pair, AtomicInteger restoredChests) {
        PortalFrame ow = pair.getOverworldFrame();
        PortalFrame nf = pair.getNetherFrame();
        World owWorld = ow.getWorld();
        World netherWorld = nf.getWorld();

        if (owWorld == null || netherWorld == null) {
            return CompletableFuture.completedFuture(null);
        }

        int owCx = ow.getChunkX();
        int owCz = ow.getChunkZ();
        int nfCx = nf.getChunkX();
        int nfCz = nf.getChunkZ();

        List<CompletableFuture<Chunk>> chunks = new ArrayList<>(3);
        chunks.add(owWorld.getChunkAtAsync(owCx, owCz, false));
        chunks.add(netherWorld.getChunkAtAsync(nfCx, nfCz, false));

        ChestData chestData = pair.getChestData();
        int chestCx = owCx;
        int chestCz = owCz;
        if (chestData != null) {
            chestCx = chestData.x() >> 4;
            chestCz = chestData.z() >> 4;
            if (chestCx != owCx || chestCz != owCz) {
                chunks.add(owWorld.getChunkAtAsync(chestCx, chestCz, false));
            }
        }

        return CompletableFuture.allOf(chunks.toArray(new CompletableFuture[0])).thenCompose(v -> {
            CompletableFuture<Void> syncDone = new CompletableFuture<>();
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    if (owWorld.isChunkLoaded(owCx, owCz)) {
                        markChunkStoragesDirty(owWorld.getChunkAt(owCx, owCz), ow);
                    }
                    if (netherWorld.isChunkLoaded(nfCx, nfCz)) {
                        markChunkStoragesDirty(netherWorld.getChunkAt(nfCx, nfCz), nf);
                    }

                    if (plugin.getPluginConfig().isRestoreChests() && chestData != null) {
                        if (restoreChestIfNeeded(chestData)) {
                            restoredChests.incrementAndGet();
                        }
                    }
                } finally {
                    syncDone.complete(null);
                }
            });
            return syncDone;
        });
    }

    private void markChunkStoragesDirty(Chunk chunk, PortalFrame frame) {
        // 1. region/*.mca — всегда инкрементируем, чтобы dirty-флаг ставился при каждом проходе
        chunk.setInhabitedTime(Math.max(chunk.getInhabitedTime(), 200L) + 1L);

        // 2. entities/*.mca — принудительно загружаем секцию сущностей и помечаем её dirty
        Entity[] entities = chunk.getEntities();
        if (entities.length > 0) {
            Entity first = entities[0];
            first.setPersistent(first.isPersistent());
        } else {
            Location markerLoc = new Location(chunk.getWorld(), (chunk.getX() << 4) + 8.0, frame.getMinY(), (chunk.getZ() << 4) + 8.0);
            Entity marker = chunk.getWorld().spawnEntity(markerLoc, EntityType.MARKER);
            marker.remove();
        }

        // 3. poi/*.mca — обновляем POI-секцию чанка через тихий пересчёт блока портала без физики
        chunk.getTileEntities(false);
        Block portalBlock = chunk.getWorld().getBlockAt(frame.getMinX(), frame.getMinY(), frame.getMinZ());
        if (portalBlock.getType() == Material.NETHER_PORTAL) {
            portalBlock.setBlockData(portalBlock.getBlockData(), false);
        }
    }

    private boolean restoreChestIfNeeded(ChestData chestData) {
        Location loc = chestData.toLocation();
        if (loc == null) return false;

        Block block = loc.getBlock();
        boolean wasBroken = block.getType() != Material.CHEST;

        if (wasBroken) {
            block.setType(Material.CHEST, false);
            if (block.getBlockData() instanceof Directional directional) {
                directional.setFacing(chestData.facing());
                block.setBlockData(directional, false);
            }
        }

        if (!(block.getState() instanceof Chest chest)) {
            return false;
        }

        Inventory inv = chest.getBlockInventory();
        if (!wasBroken && !inv.isEmpty()) {
            return false;
        }

        LootTable lootTable = Bukkit.getLootTable(plugin.getPluginConfig().getLootTableKey());
        if (lootTable != null) {
            inv.clear();
            chest.setLootTable(lootTable);
            chest.update(true, false);
            return true;
        }

        return wasBroken;
    }
}
