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
import java.util.concurrent.ConcurrentHashMap;

public class PortalViewRenderer {

    private final PortalViewPlugin plugin;
    // Активные фейковые блоки у каждого игрока (чтобы вовремя возвращать оригинальные блоки при отходе)
    private final Map<UUID, Map<Location, BlockData>> activeFakeBlocks = new ConcurrentHashMap<>();

    public PortalViewRenderer(PortalViewPlugin plugin) {
        this.plugin = plugin;
    }

    public void captureNetherSnapshot(PortalPair pair) {
        PortalFrame nf = pair.getNetherFrame();
        World nether = nf.getWorld();
        if (nether == null) return;

        PluginConfig cfg = plugin.getPluginConfig();
        int depth = cfg.getDepth();
        int pad = cfg.getPadding();
        Material wallMat = cfg.getBackWallMaterial();
        BlockData wallData = wallMat != Material.AIR ? wallMat.createBlockData() : null;

        Map<BlockVector, BlockData> posCache = new HashMap<>();
        Map<BlockVector, BlockData> negCache = new HashMap<>();

        int width = nf.getWidth();
        int height = nf.getHeight();

        for (int d = 1; d <= depth; d++) {
            boolean isBackWall = (d == depth && wallData != null);
            for (int w = -pad; w < width + pad; w++) {
                for (int h = -pad; h < height + pad; h++) {
                    int wy = nf.minY() + h;
                    if (wy < nether.getMinHeight() || wy >= nether.getMaxHeight()) continue;

                    BlockVector localPos = new BlockVector(w, h, d);
                    Block posBlock = getBlockByLocal(nether, nf, w, h, d);
                    Block negBlock = getBlockByLocal(nether, nf, w, h, -d);

                    posCache.put(localPos, isBackWall ? wallData : sanitizeBlockData(posBlock.getBlockData()));
                    negCache.put(localPos, isBackWall ? wallData : sanitizeBlockData(negBlock.getBlockData()));
                }
            }
        }

        pair.updateCache(posCache, negCache);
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
        if (!cfg.isViewEnabled() || !player.getWorld().getName().equals(cfg.getOverworldName())) {
            clearPlayerView(player);
            return;
        }

        Location eye = player.getEyeLocation();
        int maxDist = cfg.getActivationDistance();
        double maxDistSq = maxDist * maxDist;

        List<PortalPair> nearby = plugin.getPortalStorage().getNearbyPortals(
                eye.getBlockX() >> 4,
                eye.getBlockZ() >> 4,
                (maxDist >> 4) + 1
        );

        PortalPair closest = null;
        double bestDistSq = maxDistSq;

        for (PortalPair pair : nearby) {
            if (!pair.hasCache()) continue;
            Location center = pair.getOverworldFrame().getCenter();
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

        renderPortalForPlayer(player, closest, eye);
    }

    private void renderPortalForPlayer(Player player, PortalPair pair, Location eye) {
        PortalFrame ow = pair.getOverworldFrame();
        World world = ow.getWorld();
        if (world == null) return;

        // Определяем, с какой стороны рамки стоит игрок (+1 или -1), чтобы рисовать Незер с противоположной стороны
        int playerSide;
        if (ow.axis() == Axis.X) {
            playerSide = eye.getZ() >= (ow.minZ() + 0.5) ? 1 : -1;
        } else {
            playerSide = eye.getX() >= (ow.minX() + 0.5) ? 1 : -1;
        }

        int renderSign = -playerSide;
        Map<BlockVector, BlockData> snapshot = (renderSign > 0) ? pair.getPositiveSideCache() : pair.getNegativeSideCache();

        Map<Location, BlockData> newFakeMap = new HashMap<>();

        // Убираем фиолетовую плёнку портала только для этого игрока, чтобы он видел сквозь рамку
        BlockData airData = Material.AIR.createBlockData();
        for (int x = ow.minX(); x <= ow.maxX(); x++) {
            for (int y = ow.minY(); y <= ow.maxY(); y++) {
                for (int z = ow.minZ(); z <= ow.maxZ(); z++) {
                    Location loc = new Location(world, x, y, z);
                    if (loc.getBlock().getType() == Material.NETHER_PORTAL) {
                        newFakeMap.put(loc, airData);
                    }
                }
            }
        }

        // Проецируем слепок Незера за рамкой в пределах конуса обзора (ограничиваем ширину по глубине)
        int owWidth = ow.getWidth();
        int owHeight = ow.getHeight();

        for (Map.Entry<BlockVector, BlockData> entry : snapshot.entrySet()) {
            BlockVector rel = entry.getKey();
            int w = rel.getBlockX();
            int h = rel.getBlockY();
            int d = rel.getBlockZ();

            int expand = Math.min(d, plugin.getPluginConfig().getPadding());
            if (w < -expand || w >= owWidth + expand || h < -expand || h >= owHeight + expand) {
                continue;
            }

            int wx, wy, wz;
            wy = ow.minY() + h;
            if (wy < world.getMinHeight() || wy >= world.getMaxHeight()) continue;

            if (ow.axis() == Axis.X) {
                wx = ow.minX() + w;
                wz = ow.minZ() + (d * renderSign);
            } else {
                wx = ow.minX() + (d * renderSign);
                wz = ow.minZ() + w;
            }

            Location targetLoc = new Location(world, wx, wy, wz);
            // Не подменяем обсидиановую рамку самого портала
            if (targetLoc.getBlock().getType() == Material.OBSIDIAN) continue;

            newFakeMap.put(targetLoc, entry.getValue());
        }

        applyFakeBlocks(player, newFakeMap);
    }

    private void applyFakeBlocks(Player player, Map<Location, BlockData> newFakeMap) {
        UUID uuid = player.getUniqueId();
        Map<Location, BlockData> previous = activeFakeBlocks.getOrDefault(uuid, Collections.emptyMap());
        Map<Location, BlockData> delta = new HashMap<>();

        // Возвращаем реальные блоки там, где проекция больше не нужна
        for (Location oldLoc : previous.keySet()) {
            if (!newFakeMap.containsKey(oldLoc)) {
                delta.put(oldLoc, oldLoc.getBlock().getBlockData());
            }
        }

        // Отправляем новые или изменившиеся фейковые блоки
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
        for (Player player : Bukkit.getOnlinePlayers()) {
            clearPlayerView(player);
        }
        activeFakeBlocks.clear();
    }
}
