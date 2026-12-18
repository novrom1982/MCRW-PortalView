package ru.mcrealworld.portalview.view;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.BlockVector;
import ru.mcrealworld.portalview.PortalViewPlugin;
import ru.mcrealworld.portalview.config.PluginConfig;
import ru.mcrealworld.portalview.model.PortalFrame;
import ru.mcrealworld.portalview.model.PortalPair;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class PortalViewRenderer {

    private final PortalViewPlugin plugin;
    private final PortalPlayerProjector playerProjector;
    private final Map<UUID, Map<Location, BlockData>> activeFakeBlocks = new ConcurrentHashMap<>();
    private final Map<UUID, Location> lastRenderedEye = new ConcurrentHashMap<>();
    private final Set<String> loadingPortals = ConcurrentHashMap.newKeySet();

    public PortalViewRenderer(PortalViewPlugin plugin) {
        this.plugin = plugin;
        this.playerProjector = new PortalPlayerProjector(plugin);
    }

    public void captureSnapshots(PortalPair pair) {
        PortalFrame nf = pair.getNetherFrame();
        World nether = nf.getWorld();
        if (nether != null) {
            Map<BlockVector, BlockData> pos = new HashMap<>();
            Map<BlockVector, BlockData> neg = new HashMap<>();
            captureFrameSides(nether, nf, pos, neg);
            pair.updateNetherCache(pos, neg);
        }

        if (plugin.getPluginConfig().isBidirectional()) {
            PortalFrame ow = pair.getOverworldFrame();
            World overworld = ow.getWorld();
            if (overworld != null) {
                Map<BlockVector, BlockData> pos = new HashMap<>();
                Map<BlockVector, BlockData> neg = new HashMap<>();
                captureFrameSides(overworld, ow, pos, neg);
                pair.updateOverworldCache(pos, neg);
            }
        }
    }

    private void captureFrameSides(
            World targetWorld,
            PortalFrame targetFrame,
            Map<BlockVector, BlockData> posCache,
            Map<BlockVector, BlockData> negCache
    ) {
        PluginConfig cfg = plugin.getPluginConfig();
        int depth = cfg.getDepth();
        int pad = cfg.getPadding();
        Material wallMat = cfg.getBackWallMaterial();
        BlockData wallData = wallMat != Material.AIR ? wallMat.createBlockData() : null;

        int width = targetFrame.getWidth();
        int height = targetFrame.getHeight();

        for (int d = 1; d <= depth; d++) {
            boolean isBackWall = (d == depth && wallData != null);
            for (int w = -pad; w < width + pad; w++) {
                for (int h = -pad; h < height + pad; h++) {
                    int wy = targetFrame.minY() + h;
                    if (wy < targetWorld.getMinHeight() || wy >= targetWorld.getMaxHeight()) continue;

                    BlockVector localPos = new BlockVector(w, h, d);
                    Block posBlock = getBlockByLocal(targetWorld, targetFrame, w, h, d);
                    Block negBlock = getBlockByLocal(targetWorld, targetFrame, w, h, -d);

                    posCache.put(localPos, isBackWall ? wallData : sanitizeBlockData(posBlock.getBlockData()));
                    negCache.put(localPos, isBackWall ? wallData : sanitizeBlockData(negBlock.getBlockData()));
                }
            }
        }
    }

    private Block getBlockByLocal(World world, PortalFrame frame, int w, int h, int signedDepth) {
        int y = frame.minY() + h;
        if (frame.axis() == Axis.X) {
            return world.getBlockAt(frame.minX() + w, y, frame.minZ() + signedDepth);
        } else {
            return world.getBlockAt(frame.minX() + signedDepth, y, frame.minZ() + w);
        }
    }

    private BlockData sanitizeBlockData(BlockData data) {
        if (data.getMaterial() == Material.NETHER_PORTAL) {
            return Material.AIR.createBlockData();
        }
        return data.clone();
    }

    public void updatePlayerView(Player player) {
        PluginConfig cfg = plugin.getPluginConfig();
        if (!cfg.isViewEnabled()) {
            clearPlayerView(player);
            return;
        }

        String worldName = player.getWorld().getName();
        boolean isOverworld = worldName.equals(cfg.getOverworldName());
        boolean isNether = cfg.isBidirectional() && worldName.equals(cfg.getNetherName());

        if (!isOverworld && !isNether) {
            clearPlayerView(player);
            return;
        }

        Location eye = player.getEyeLocation();
        int maxDist = cfg.getActivationDistance();
        double maxDistSq = maxDist * maxDist;

        List<PortalPair> nearby = plugin.getPortalStorage().getNearbyPortals(
                isNether,
                eye.getBlockX() >> 4,
                eye.getBlockZ() >> 4,
                (maxDist >> 4) + 1
        );

        boolean targetIsNether = isOverworld;
        PortalPair closest = null;
        double bestDistSq = maxDistSq;

        for (PortalPair pair : nearby) {
            PortalFrame sourceFrame = isNether ? pair.getNetherFrame() : pair.getOverworldFrame();
            Location center = sourceFrame.getCenter();
            if (center == null) continue;

            double distSq = eye.distanceSquared(center);
            if (distSq <= bestDistSq) {
                bestDistSq = distSq;
                closest = pair;
            }
        }

        if (closest == null) {
            clearPlayerView(player);
            return;
        }

        if (!closest.hasCache(targetIsNether)) {
            lazyLoadCache(closest);
            return;
        }

        if (closest == null) {
            clearPlayerView(player);
            return;
        }

        PortalFrame src = isNether ? closest.getNetherFrame() : closest.getOverworldFrame();
        double planeCoord = (src.axis() == Axis.X) ? (src.minZ() + 0.5) : (src.minX() + 0.5);
        double eyePlaneCoord = (src.axis() == Axis.X) ? eye.getZ() : eye.getX();

        if (Math.abs(eyePlaneCoord - planeCoord) < 0.25) {
            clearPlayerView(player);
            return;
        }

        int playerSide = eyePlaneCoord > planeCoord ? 1 : -1;
        int renderSign = -playerSide;

        // Проекцию второго игрока обновляем постоянно, даже если смотрящий стоит на месте
        playerProjector.updateProjections(player, closest, isNether, renderSign);

        // Пересчёт фейковых блоков делаем только при реальном сдвиге позиции глаз, чтобы не грузить TPS/FPS
        UUID uuid = player.getUniqueId();
        Location prevEye = lastRenderedEye.get(uuid);
        if (prevEye != null && prevEye.getWorld() == eye.getWorld() && prevEye.distanceSquared(eye) < 0.04) {
            return;
        }

        lastRenderedEye.put(uuid, eye.clone());
        renderPortalForPlayer(player, closest, isNether, eye, planeCoord, renderSign);
    }
    private void renderPortalForPlayer(
            Player player,
            PortalPair pair,
            boolean viewerInNether,
            Location eye,
            double planeCoord,
            int renderSign
    ) {
        PortalFrame src = viewerInNether ? pair.getNetherFrame() : pair.getOverworldFrame();
        World world = src.getWorld();
        if (world == null) return;

        boolean targetIsNether = !viewerInNether;
        Map<BlockVector, BlockData> snapshot = pair.getCache(targetIsNether, renderSign);
        Map<Location, BlockData> newFakeMap = new HashMap<>();

        // Убираем фиолетовую плёнку портала только для этого игрока
        BlockData airData = Material.AIR.createBlockData();
        for (int x = src.minX(); x <= src.maxX(); x++) {
            for (int y = src.minY(); y <= src.maxY(); y++) {
                for (int z = src.minZ(); z <= src.maxZ(); z++) {
                    Location loc = new Location(world, x, y, z);
                    if (loc.getBlock().getType() == Material.NETHER_PORTAL) {
                        newFakeMap.put(loc, airData);
                    }
                }
            }
        }

        int depth = plugin.getPluginConfig().getDepth();
        int pad = plugin.getPluginConfig().getPadding();
        int srcWidth = src.getWidth();
        int srcHeight = src.getHeight();
        int minH = world.getMinHeight();
        int maxH = world.getMaxHeight();

        // Оболочка комнаты: незерак для Незера, светло-голубой бетон (имитация неба) для Обычного мира
        BlockData shellData = (targetIsNether ? Material.NETHERRACK : Material.LIGHT_BLUE_CONCRETE).createBlockData();

        for (int d = 1; d <= depth + 1; d++) {
            int dynamicPad = Math.min(pad + 1, d + 2);
            for (int w = -dynamicPad; w < srcWidth + dynamicPad; w++) {
                for (int h = -dynamicPad; h < srcHeight + dynamicPad; h++) {
                    int wy = src.minY() + h;
                    if (wy < minH || wy >= maxH) continue;

                    int wx, wz;
                    if (src.axis() == Axis.X) {
                        wx = src.minX() + w;
                        wz = src.minZ() + (d * renderSign);
                    } else {
                        wx = src.minX() + (d * renderSign);
                        wz = src.minZ() + w;
                    }

                    if (!isVisibleThroughOpening(eye, src, planeCoord, wx + 0.5, wy + 0.5, wz + 0.5)) {
                        continue;
                    }

                    boolean isBoundary = (d == depth + 1)
                            || (w == -dynamicPad) || (w == srcWidth + dynamicPad - 1)
                            || (h == -dynamicPad) || (h == srcHeight + dynamicPad - 1);

                    Location targetLoc = new Location(world, wx, wy, wz);
                    if (isBoundary) {
                        newFakeMap.put(targetLoc, shellData);
                    } else {
                        BlockData data = snapshot.get(new BlockVector(w, h, d));
                        newFakeMap.put(targetLoc, data != null ? data : shellData);
                    }
                }
            }
        }

        applyFakeBlocks(player, newFakeMap);
    }

    public boolean isVisibleThroughOpening(Location eye, PortalFrame src, double planeCoord, double bx, double by, double bz) {
        double ex = eye.getX();
        double ey = eye.getY();
        double ez = eye.getZ();

        double margin = 0.50;
        double minY = src.minY() - margin;
        double maxY = src.maxY() + 1.0 + margin;

        if (src.axis() == Axis.X) {
            double dz = bz - ez;
            if (Math.abs(dz) < 1e-4) return false;
            double t = (planeCoord - ez) / dz;
            if (t <= 0.0 || t >= 1.0) return false;

            double hitX = ex + (bx - ex) * t;
            double hitY = ey + (by - ey) * t;

            return hitX >= (src.minX() - margin) && hitX <= (src.maxX() + 1.0 + margin)
                    && hitY >= minY && hitY <= maxY;
        } else {
            double dx = bx - ex;
            if (Math.abs(dx) < 1e-4) return false;
            double t = (planeCoord - ex) / dx;
            if (t <= 0.0 || t >= 1.0) return false;

            double hitZ = ez + (bz - ez) * t;
            double hitY = ey + (by - ey) * t;

            return hitZ >= (src.minZ() - margin) && hitZ <= (src.maxZ() + 1.0 + margin)
                    && hitY >= minY && hitY <= maxY;
        }
    }

    private void applyFakeBlocks(Player player, Map<Location, BlockData> newFakeMap) {
        UUID uuid = player.getUniqueId();
        Map<Location, BlockData> previous = activeFakeBlocks.getOrDefault(uuid, Collections.emptyMap());
        Map<Location, BlockData> delta = new HashMap<>();

        for (Location oldLoc : previous.keySet()) {
            if (!newFakeMap.containsKey(oldLoc)) {
                delta.put(oldLoc, oldLoc.getBlock().getBlockData());
            }
        }

        for (Map.Entry<Location, BlockData> entry : newFakeMap.entrySet()) {
            BlockData prevData = previous.get(entry.getKey());
            if (!entry.getValue().equals(prevData)) {
                delta.put(entry.getKey(), entry.getValue());
            }
        }

        if (!delta.isEmpty()) {
            player.sendMultiBlockChange(delta);
        }

        activeFakeBlocks.put(uuid, newFakeMap);
    }

    public void clearPlayerView(Player player) {
        playerProjector.clearForViewer(player);
        lastRenderedEye.remove(player.getUniqueId());

        Map<Location, BlockData> previous = activeFakeBlocks.remove(player.getUniqueId());
        if (previous == null || previous.isEmpty() || !player.isOnline()) return;

        Map<Location, BlockData> restore = new HashMap<>();
        for (Location loc : previous.keySet()) {
            if (loc.getWorld() != null && loc.getWorld().equals(player.getWorld())) {
                restore.put(loc, loc.getBlock().getBlockData());
            }
        }
        if (!restore.isEmpty()) {
            player.sendMultiBlockChange(restore);
        }
    }

    public void clearAll() {
        playerProjector.clearAll();
        for (Player player : Bukkit.getOnlinePlayers()) {
            clearPlayerView(player);
        }
        activeFakeBlocks.clear();
        lastRenderedEye.clear();
    }

    private void lazyLoadCache(PortalPair pair) {
        if (!loadingPortals.add(pair.getId())) return;
        PortalFrame ow = pair.getOverworldFrame();
        PortalFrame nf = pair.getNetherFrame();
        World owWorld = ow.getWorld();
        World netherWorld = nf.getWorld();
        if (owWorld == null || netherWorld == null) {
            loadingPortals.remove(pair.getId());
            return;
        }
        CompletableFuture.allOf(
                owWorld.getChunkAtAsync(ow.getChunkX(), ow.getChunkZ()),
                netherWorld.getChunkAtAsync(nf.getChunkX(), nf.getChunkZ())
        ).thenRun(() -> Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                captureSnapshots(pair);
            } finally {
                loadingPortals.remove(pair.getId());
            }
        }));
    }
}
