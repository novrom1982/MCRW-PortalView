package ru.mcrealworld.portalview.model;

import org.bukkit.block.data.BlockData;
import org.bukkit.util.BlockVector;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PortalPair {

    private final String id;
    private final PortalFrame overworldFrame;
    private final PortalFrame netherFrame;
    private ChestData chestData;

    // Кэш блоков Незера в локальных координатах относительно центра рамки:
    // x = смещение вдоль ширины рамки, y = смещение по высоте, z = глубина (1..depth)
    private final Map<BlockVector, BlockData> positiveSideCache = new ConcurrentHashMap<>();
    private final Map<BlockVector, BlockData> negativeSideCache = new ConcurrentHashMap<>();

    public PortalPair(String id, PortalFrame overworldFrame, PortalFrame netherFrame, ChestData chestData) {
        this.id = id;
        this.overworldFrame = overworldFrame;
        this.netherFrame = netherFrame;
        this.chestData = chestData;
    }

    public String getId() { return id; }
    public PortalFrame getOverworldFrame() { return overworldFrame; }
    public PortalFrame getNetherFrame() { return netherFrame; }
    public ChestData getChestData() { return chestData; }
    public void setChestData(ChestData chestData) { this.chestData = chestData; }

    public Map<BlockVector, BlockData> getPositiveSideCache() {
        return Collections.unmodifiableMap(positiveSideCache);
    }

    public Map<BlockVector, BlockData> getNegativeSideCache() {
        return Collections.unmodifiableMap(negativeSideCache);
    }

    public void updateCache(Map<BlockVector, BlockData> posCache, Map<BlockVector, BlockData> negCache) {
        positiveSideCache.clear();
        positiveSideCache.putAll(posCache);
        negativeSideCache.clear();
        negativeSideCache.putAll(negCache);
    }

    public boolean hasCache() {
        return !positiveSideCache.isEmpty() || !negativeSideCache.isEmpty();
    }
}
