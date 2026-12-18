package ru.mcrealworld.portalview.command;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Axis;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.Player;
import ru.mcrealworld.portalview.PortalViewPlugin;
import ru.mcrealworld.portalview.config.PluginConfig;
import ru.mcrealworld.portalview.model.PortalFrame;
import ru.mcrealworld.portalview.model.PortalPair;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ManualPortalAdder {

    private final PortalViewPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    // Временное хранение первой рамки игрока до привязки второй стороны: UUID -> (portalId -> frame)
    private final Map<UUID, PendingPortal> pending = new ConcurrentHashMap<>();

    public ManualPortalAdder(PortalViewPlugin plugin) {
        this.plugin = plugin;
    }

    public void handleAdd(Player player, String portalId) {
        PluginConfig cfg = plugin.getPluginConfig();
        String worldName = player.getWorld().getName();
        boolean isOw = worldName.equals(cfg.getOverworldName());
        boolean isNether = worldName.equals(cfg.getNetherName());

        if (!isOw && !isNether) {
            player.sendMessage(mm.deserialize("<gold>[MCRW-PortalView]</gold> <red>Команду можно использовать только в "
                    + cfg.getOverworldName() + " или " + cfg.getNetherName() + ".</red>"));
            return;
        }

        PortalFrame foundFrame = findNearestFrame(player.getLocation(), 6);
        if (foundFrame == null) {
            player.sendMessage(mm.deserialize("<gold>[MCRW-PortalView]</gold> <red>Рядом (в радиусе 6 блоков) не найдено активных блоков портала Незера.</red>"));
            return;
        }

        UUID uuid = player.getUniqueId();
        PendingPortal prev = pending.get(uuid);

        if (prev == null || !prev.portalId().equalsIgnoreCase(portalId)) {
            pending.put(uuid, new PendingPortal(portalId, isOw ? foundFrame : null, isNether ? foundFrame : null));
            String sideName = isOw ? "Обычного мира" : "Незера";
            player.sendMessage(mm.deserialize("<gold>[MCRW-PortalView]</gold> <green>Рамка <gold>" + portalId
                    + "</gold> со стороны " + sideName + " сохранена! Теперь перейди в другой мир и снова введи <yellow>/portalview add " + portalId + "</yellow>.</green>"));
            return;
        }

        PortalFrame owFrame = isOw ? foundFrame : prev.owFrame();
        PortalFrame netherFrame = isNether ? foundFrame : prev.netherFrame();

        if (owFrame == null || netherFrame == null) {
            player.sendMessage(mm.deserialize("<gold>[MCRW-PortalView]</gold> <red>Обе рамки находятся в одном и том же мире! Перейди во второй мир и повтори команду.</red>"));
            return;
        }

        pending.remove(uuid);
        PortalPair pair = new PortalPair(portalId, owFrame, netherFrame, null, true);
        plugin.getRenderer().captureSnapshots(pair);
        plugin.getPortalStorage().upsertPair(pair);

        player.sendMessage(mm.deserialize("<gold>[MCRW-PortalView]</gold> <green>Городской портал <gold>" + portalId
                + "</gold> успешно привязан (manual: true) и защищён от перезаписи при importwg!</green>"));
    }

    private PortalFrame findNearestFrame(Location center, int radius) {
        World world = center.getWorld();
        if (world == null) return null;

        Block seed = null;
        double bestDistSq = Double.MAX_VALUE;

        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();

        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int y = Math.max(world.getMinHeight(), cy - radius); y <= Math.min(world.getMaxHeight() - 1, cy + radius); y++) {
                for (int z = cz - radius; z <= cz + radius; z++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (b.getType() == Material.NETHER_PORTAL) {
                        double dSq = b.getLocation().add(0.5, 0.5, 0.5).distanceSquared(center);
                        if (dSq < bestDistSq) {
                            bestDistSq = dSq;
                            seed = b;
                        }
                    }
                }
            }
        }

        if (seed == null) return null;

        Axis axis = Axis.X;
        if (seed.getBlockData() instanceof Orientable orientable) {
            axis = orientable.getAxis();
        }

        // Расширяем границы связной рамки NETHER_PORTAL через BFS
        int minX = seed.getX(), maxX = seed.getX();
        int minY = seed.getY(), maxY = seed.getY();
        int minZ = seed.getZ(), maxZ = seed.getZ();

        Set<Block> visited = new HashSet<>();
        Queue<Block> queue = new ArrayDeque<>();
        visited.add(seed);
        queue.add(seed);

        int[][] dirs = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while (!queue.isEmpty()) {
            Block cur = queue.poll();
            minX = Math.min(minX, cur.getX());
            maxX = Math.max(maxX, cur.getX());
            minY = Math.min(minY, cur.getY());
            maxY = Math.max(maxY, cur.getY());
            minZ = Math.min(minZ, cur.getZ());
            maxZ = Math.max(maxZ, cur.getZ());

            for (int[] d : dirs) {
                Block next = cur.getRelative(d[0], d[1], d[2]);
                if (next.getType() == Material.NETHER_PORTAL && visited.add(next) && visited.size() < 200) {
                    queue.add(next);
                }
            }
        }

        return new PortalFrame(world.getName(), minX, minY, minZ, maxX, maxY, maxZ, axis);
    }

    private record PendingPortal(String portalId, PortalFrame owFrame, PortalFrame netherFrame) {}
}
