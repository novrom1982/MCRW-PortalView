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

        this.totalCount = all.size();
        this.currentIndex.set(0);
        AtomicInteger cachedCount = new AtomicInteger(0);
        AtomicInteger restoredChests = new AtomicInteger(0);

        plugin.getLangManager().send(sender, "touch.started", Map.of("total", String.valueOf(totalCount)));
        processBatch(all, 0, cachedCount, restoredChests, sender);
    }

    private void processBatch(
            List<PortalPair> list,
            int startIdx,
            AtomicInteger cachedCount,
            AtomicInteger restoredChests,
            CommandSender sender
    ) {
        if (!plugin.isEnabled()) {
            running.set(false);
            return;
        }

        if (startIdx >= list.size()) {
            running.set(false);
            plugin.getLangManager().send(sender, "touch.finished", Map.of(
                    "total", String.valueOf(totalCount),
                    "cached", String.valueOf(cachedCount.get()),
                    "chests", String.valueOf(restoredChests.get())
            ));
            return;
        }

        PluginConfig cfg = plugin.getPluginConfig();
        int batchSize = cfg.getPortalsPerBatch();
        int endIdx = Math.min(startIdx + batchSize, list.size());

        List<CompletableFuture<Void>> batchFutures = new ArrayList<>();

        for (int i = startIdx; i < endIdx; i++) {
            PortalPair pair = list.get(i);
            batchFutures.add(touchSinglePortal(pair, cachedCount, restoredChests));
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
                    () -> processBatch(list, endIdx, cachedCount, restoredChests, sender),
                    cfg.getBatchDelayTicks()
            );
        });
    }

    private CompletableFuture<Void> touchSinglePortal(
            PortalPair pair,
            AtomicInteger cachedCount,
            AtomicInteger restoredChests
    ) {
        PortalFrame ow = pair.getOverworldFrame();
        PortalFrame nf = pair.getNetherFrame();
        World owWorld = ow.getWorld();
        World netherWorld = nf.getWorld();

        if (owWorld == null || netherWorld == null) {
            return CompletableFuture.completedFuture(null);
        }

        List<CompletableFuture<Chunk>> chunks = new ArrayList<>();
        chunks.add(owWorld.getChunkAtAsync(ow.getChunkX(), ow.getChunkZ(), true));

        // Подгружаем чанки в радиусе глубины проекции в Незере, чтобы обновить кэш без лагов
        int chunkRadius = (plugin.getPluginConfig().getDepth() >> 4) + 1;
        for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
            for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
                chunks.add(netherWorld.getChunkAtAsync(nf.getChunkX() + dx, nf.getChunkZ() + dz, true));
            }
        }

        ChestData chestData = pair.getChestData();
        if (chestData != null && chestData.toLocation() != null) {
            Location cLoc = chestData.toLocation();
            chunks.add(owWorld.getChunkAtAsync(cLoc.getBlockX() >> 4, cLoc.getBlockZ() >> 4, true));
        }

        return CompletableFuture.allOf(chunks.toArray(new CompletableFuture[0])).thenCompose(v -> {
            CompletableFuture<Void> syncDone = new CompletableFuture<>();
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    // Помечаем чанк портала как активный (сбрасывает таймер неактивности)
                    Chunk owChunk = owWorld.getChunkAt(ow.getChunkX(), ow.getChunkZ());
                    owChunk.setInhabitedTime(Math.max(owChunk.getInhabitedTime(), 200L));

                    Chunk netherChunk = netherWorld.getChunkAt(nf.getChunkX(), nf.getChunkZ());
                    netherChunk.setInhabitedTime(Math.max(netherChunk.getInhabitedTime(), 200L));

                    // Обновляем кэш блоков Незера для проекции
                    plugin.getRenderer().captureNetherSnapshot(pair);
                    cachedCount.incrementAndGet();

                    // Проверяем и восстанавливаем сундук разрушенного портала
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
        // Если сундук не был сломан и в нём всё ещё лежат предметы — не трогаем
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
