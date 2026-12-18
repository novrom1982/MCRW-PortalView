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

    // Кэш блоков Незера (для отображения в Обычном мире)
    private final Map<BlockVector, BlockData> netherPosCache = new ConcurrentHashMap<>();
    private final Map<BlockVector, BlockData> netherNegCache = new ConcurrentHashMap<>();

    // Кэш блоков Обычного мира (для отображения в Незере)
    private final Map<BlockVector, BlockData> owPosCache = new ConcurrentHashMap<>();
    private final Map<BlockVector, BlockData> owNegCache = new ConcurrentHashMap<>();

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

    public Map<BlockVector, BlockData> getCache(boolean targetIsNether, int sign) {
        if (targetIsNether) {
            return Collections.unmodifiableMap(sign > 0 ? netherPosCache : netherNegCache);
        } else {
            return Collections.unmodifiableMap(sign > 0 ? owPosCache : owNegCache);
        }
    }

    public void updateNetherCache(Map<BlockVector, BlockData> posCache, Map<BlockVector, BlockData> negCache) {
        netherPosCache.clear();
        netherPosCache.putAll(posCache);
        netherNegCache.clear();
        netherNegCache.putAll(negCache);
    }

    public void updateOverworldCache(Map<BlockVector, BlockData> posCache, Map<BlockVector, BlockData> negCache) {
        owPosCache.clear();
        owPosCache.putAll(posCache);
        owNegCache.clear();
        owNegCache.putAll(negCache);
    }

    public boolean hasCache(boolean targetIsNether) {
        return targetIsNether
                ? (!netherPosCache.isEmpty() || !netherNegCache.isEmpty())
                : (!owPosCache.isEmpty() || !owNegCache.isEmpty());
    }
}
