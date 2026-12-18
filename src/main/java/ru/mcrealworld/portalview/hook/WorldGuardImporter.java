package ru.mcrealworld.portalview.hook;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import org.bukkit.*;
import org.bukkit.block.Block;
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

        ProtectedRegion owRegion = regions.get(index);
        String id = owRegion.getId();
        ProtectedRegion netherRegion = netherManager.getRegion(id + suffix);

        if (netherRegion == null) {
            missingNether.add(id);
            processNextRegion(regions, index + 1, owWorld, netherWorld, netherManager, suffix, importedPairs, missingNether, missingFrame, chestCount, sender);
            return;
        }

        List<CompletableFuture<Chunk>> chunkFutures = new ArrayList<>();
        collectRegionChunks(owWorld, owRegion, chunkFutures);
        collectRegionChunks(netherWorld, netherRegion, chunkFutures);

        CompletableFuture.allOf(chunkFutures.toArray(new CompletableFuture[0])).thenRun(() ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    ScanResult owScan = scanRegion(owWorld, owRegion, true);
                    ScanResult netherScan = scanRegion(netherWorld, netherRegion, false);

                    if (owScan.frame == null || netherScan.frame == null) {
                        missingFrame.add(id);
                    } else {
                        PortalPair pair = new PortalPair(id, owScan.frame, netherScan.frame, owScan.chest);
                        plugin.getRenderer().captureNetherSnapshot(pair);
                        importedPairs.add(pair);
                        if (owScan.chest != null) {
                            chestCount[0]++;
                        }
                    }

                    processNextRegion(regions, index + 1, owWorld, netherWorld, netherManager, suffix, importedPairs, missingNether, missingFrame, chestCount, sender);
                })
        );
    }

    private void collectRegionChunks(World world, ProtectedRegion region, List<CompletableFuture<Chunk>> futures) {
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();
        int minCx = min.x() >> 4;
        int maxCx = max.x() >> 4;
        int minCz = min.z() >> 4;
        int maxCz = max.z() >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                futures.add(world.getChunkAtAsync(cx, cz));
            }
        }
    }

    private ScanResult scanRegion(World world, ProtectedRegion region, boolean searchChest) {
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();

        int pMinX = Integer.MAX_VALUE, pMinY = Integer.MAX_VALUE, pMinZ = Integer.MAX_VALUE;
        int pMaxX = Integer.MIN_VALUE, pMaxY = Integer.MIN_VALUE, pMaxZ = Integer.MIN_VALUE;
        Axis axis = null;
        ChestData foundChest = null;

        for (int x = min.x(); x <= max.x(); x++) {
            for (int y = min.y(); y <= max.y(); y++) {
                for (int z = min.z(); z <= max.z(); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    Material type = block.getType();

                    if (type == Material.NETHER_PORTAL) {
                        pMinX = Math.min(pMinX, x);
                        pMinY = Math.min(pMinY, y);
                        pMinZ = Math.min(pMinZ, z);
                        pMaxX = Math.max(pMaxX, x);
                        pMaxY = Math.max(pMaxY, y);
                        pMaxZ = Math.max(pMaxZ, z);

                        if (axis == null && block.getBlockData() instanceof Orientable orientable) {
                            axis = orientable.getAxis();
                        }
                    } else if (searchChest && foundChest == null && type == Material.CHEST) {
                        BlockFace facing = BlockFace.NORTH;
                        BlockData data = block.getBlockData();
                        if (data instanceof Directional directional) {
                            facing = directional.getFacing();
                        }
                        foundChest = new ChestData(world.getName(), x, y, z, facing);
                    }
                }
            }
        }

        PortalFrame frame = (axis != null)
                ? new PortalFrame(world.getName(), pMinX, pMinY, pMinZ, pMaxX, pMaxY, pMaxZ, axis)
                : null;

        return new ScanResult(frame, foundChest);
    }

    private record ScanResult(PortalFrame frame, ChestData chest) {}
}
