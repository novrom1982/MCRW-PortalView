package ru.mcrealworld.portalview.hook;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.command.CommandSender;
import ru.mcrealworld.portalview.PortalViewPlugin;
import ru.mcrealworld.portalview.config.PluginConfig;
import ru.mcrealworld.portalview.model.ChestData;
import ru.mcrealworld.portalview.model.PortalFrame;
import ru.mcrealworld.portalview.model.PortalPair;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public class WorldGuardImporter {

    private final PortalViewPlugin plugin;

    public WorldGuardImporter(PortalViewPlugin plugin) {
        this.plugin = plugin;
    }

    public void runImport(CommandSender sender) {
        PluginConfig cfg = plugin.getPluginConfig();
        World owWorld = Bukkit.getWorld(cfg.getOverworldName());
        World netherWorld = Bukkit.getWorld(cfg.getNetherName());

        if (owWorld == null || netherWorld == null) {
            sender.sendMessage("§cМиры не найдены: " + cfg.getOverworldName() + " / " + cfg.getNetherName());
            return;
        }

        RegionManager owManager = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(owWorld));
        RegionManager netherManager = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(netherWorld));

        if (owManager == null || netherManager == null) {
            sender.sendMessage("§cМенеджеры регионов WorldGuard не инициализированы.");
            return;
        }

        String prefix = cfg.getOverworldRegionPrefix();
        String suffix = cfg.getNetherRegionSuffix();

        plugin.getLangManager().send(sender, "import.started", Map.of("prefix", prefix, "suffix", suffix));

        List<ProtectedRegion> owRegions = new ArrayList<>();
        for (ProtectedRegion region : owManager.getRegions().values()) {
            String id = region.getId();
            if (id.startsWith(prefix) && !id.endsWith(suffix)) {
                owRegions.add(region);
            }
        }
        owRegions.sort(Comparator.comparing(ProtectedRegion::getId));

        List<PortalPair> importedPairs = new ArrayList<>();
        List<String> missingNether = new ArrayList<>();
        List<String> missingFrame = new ArrayList<>();
        int[] chestCount = {0};

        processNextRegion(owRegions, 0, owWorld, netherWorld, netherManager, suffix, importedPairs, missingNether, missingFrame, chestCount, sender);
    }

    private void processNextRegion(
            List<ProtectedRegion> regions, int index,
            World owWorld, World netherWorld, RegionManager netherManager, String suffix,
            List<PortalPair> importedPairs, List<String> missingNether, List<String> missingFrame,
            int[] chestCount, CommandSender sender
    ) {
        if (!plugin.isEnabled()) return;

        if (index >= regions.size()) {
            plugin.getPortalStorage().replaceAll(importedPairs);
            plugin.getLangManager().send(sender, "import.finished", Map.of(
                    "imported", String.valueOf(importedPairs.size()),
                    "chests", String.valueOf(chestCount[0])
            ));
            if (!missingNether.isEmpty()) {
                plugin.getLangManager().send(sender, "import.missing-nether", Map.of("list", String.join(", ", missingNether)));
            }
            if (!missingFrame.isEmpty()) {
                plugin.getLangManager().send(sender, "import.missing-frame", Map.of("list", String.join(", ", missingFrame)));
            }
            return;
        }

        if (index > 0 && index % 50 == 0) {
            sender.sendMessage("§7[MCRW-PortalView] Просканировано регионов: §6" + index + "/" + regions.size() + "§7...");
        }

        ProtectedRegion owRegion = regions.get(index);
        String id = owRegion.getId();
        ProtectedRegion netherRegion = netherManager.getRegion(id + suffix);

        if (netherRegion == null) {
            missingNether.add(id);
            processNextRegion(regions, index + 1, owWorld, netherWorld, netherManager, suffix, importedPairs, missingNether, missingFrame, chestCount, sender);
            return;
        }

        List<CompletableFuture<Chunk>> owFutures = collectRegionChunks(owWorld, owRegion);
        List<CompletableFuture<Chunk>> netherFutures = collectRegionChunks(netherWorld, netherRegion);

        List<CompletableFuture<Chunk>> allFutures = new ArrayList<>(owFutures);
        allFutures.addAll(netherFutures);

        CompletableFuture.allOf(allFutures.toArray(new CompletableFuture[0])).thenRun(() ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    // Делаем лёгкие снимки чанков в главном потоке (мгновенно), а сам перебор блоков уносим в async!
                    Map<Long, ChunkSnapshot> owSnaps = takeSnapshots(owFutures);
                    Map<Long, ChunkSnapshot> netherSnaps = takeSnapshots(netherFutures);

                    Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                        ScanResult owScan = scanFromSnapshots(owWorld.getName(), owSnaps, owRegion, true);
                        ScanResult netherScan = scanFromSnapshots(netherWorld.getName(), netherSnaps, netherRegion, false);

                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            if (owScan.frame == null || netherScan.frame == null) {
                                missingFrame.add(id);
                            } else {
                                PortalPair pair = new PortalPair(id, owScan.frame, netherScan.frame, owScan.chest);
                                importedPairs.add(pair);
                                if (owScan.chest != null) {
                                    chestCount[0]++;
                                }
                            }
                            processNextRegion(regions, index + 1, owWorld, netherWorld, netherManager, suffix, importedPairs, missingNether, missingFrame, chestCount, sender);
                        }, 1L);
                    });
                })
        );
    }

    private List<CompletableFuture<Chunk>> collectRegionChunks(World world, ProtectedRegion region) {
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();
        int minCx = min.x() >> 4;
        int maxCx = max.x() >> 4;
        int minCz = min.z() >> 4;
        int maxCz = max.z() >> 4;

        List<CompletableFuture<Chunk>> list = new ArrayList<>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                list.add(world.getChunkAtAsync(cx, cz));
            }
        }
        return list;
    }

    private Map<Long, ChunkSnapshot> takeSnapshots(List<CompletableFuture<Chunk>> futures) {
        Map<Long, ChunkSnapshot> map = new HashMap<>();
        for (CompletableFuture<Chunk> f : futures) {
            Chunk c = f.join();
            long key = (((long) c.getX()) << 32) | (c.getZ() & 0xffffffffL);
            map.put(key, c.getChunkSnapshot(false, false, false));
        }
        return map;
    }

    private ScanResult scanFromSnapshots(String worldName, Map<Long, ChunkSnapshot> snaps, ProtectedRegion region, boolean searchChest) {
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();

        int pMinX = Integer.MAX_VALUE, pMinY = Integer.MAX_VALUE, pMinZ = Integer.MAX_VALUE;
        int pMaxX = Integer.MIN_VALUE, pMaxY = Integer.MIN_VALUE, pMaxZ = Integer.MIN_VALUE;
        Axis axis = null;
        ChestData foundChest = null;

        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                long key = (((long) (x >> 4)) << 32) | ((z >> 4) & 0xffffffffL);
                ChunkSnapshot snap = snaps.get(key);
                if (snap == null) continue;

                int lx = x & 15;
                int lz = z & 15;

                for (int y = min.y(); y <= max.y(); y++) {
                    Material type = snap.getBlockType(lx, y, lz);
                    if (type == Material.NETHER_PORTAL) {
                        pMinX = Math.min(pMinX, x);
                        pMinY = Math.min(pMinY, y);
                        pMinZ = Math.min(pMinZ, z);
                        pMaxX = Math.max(pMaxX, x);
                        pMaxY = Math.max(pMaxY, y);
                        pMaxZ = Math.max(pMaxZ, z);

                        if (axis == null && snap.getBlockData(lx, y, lz) instanceof Orientable orientable) {
                            axis = orientable.getAxis();
                        }
                    } else if (searchChest && foundChest == null && type == Material.CHEST) {
                        BlockFace facing = BlockFace.NORTH;
                        BlockData data = snap.getBlockData(lx, y, lz);
                        if (data instanceof Directional directional) {
                            facing = directional.getFacing();
                        }
                        foundChest = new ChestData(worldName, x, y, z, facing);
                    }
                }
            }
        }

        PortalFrame frame = (axis != null)
                ? new PortalFrame(worldName, pMinX, pMinY, pMinZ, pMaxX, pMaxY, pMaxZ, axis)
                : null;

        return new ScanResult(frame, foundChest);
    }

    private record ScanResult(PortalFrame frame, ChestData chest) {}
}
