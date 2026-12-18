package ru.mcrealworld.portalview.model;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockFace;

public record ChestData(
        String worldName,
        int x, int y, int z,
        BlockFace facing
) {
    public Location toLocation() {
        World world = Bukkit.getWorld(worldName);
        return world != null ? new Location(world, x, y, z) : null;
    }
}
