package ru.mcrealworld.portalview.model;

import org.bukkit.Axis;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

public record PortalFrame(
        String worldName,
        int minX, int minY, int minZ,
        int maxX, int maxY, int maxZ,
        Axis axis
) {
    public World getWorld() {
        return Bukkit.getWorld(worldName);
    }

    public Location getCenter() {
        World world = getWorld();
        if (world == null) return null;
        return new Location(
                world,
                (minX + maxX + 1) / 2.0,
                (minY + maxY + 1) / 2.0,
                (minZ + maxZ + 1) / 2.0
        );
    }

    public int getWidth() {
        return axis == Axis.X ? (maxX - minX + 1) : (maxZ - minZ + 1);
    }

    public int getHeight() {
        return maxY - minY + 1;
    }

    public int getChunkX() {
        return ((minX + maxX) >> 1) >> 4;
    }

    public int getChunkZ() {
        return ((minZ + maxZ) >> 1) >> 4;
    }
}
