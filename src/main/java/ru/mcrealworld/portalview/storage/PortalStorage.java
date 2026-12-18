package ru.mcrealworld.portalview.storage;

import org.bukkit.Axis;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import ru.mcrealworld.portalview.PortalViewPlugin;
import ru.mcrealworld.portalview.model.ChestData;
import ru.mcrealworld.portalview.model.PortalFrame;
import ru.mcrealworld.portalview.model.PortalPair;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class PortalStorage {

    private final PortalViewPlugin plugin;
    private final File file;
    private final Map<String, PortalPair> portals = new LinkedHashMap<>();
    private final Map<Long, List<PortalPair>> overworldChunkIndex = new ConcurrentHashMap<>();
    private final Map<Long, List<PortalPair>> netherChunkIndex = new ConcurrentHashMap<>();

    public PortalStorage(PortalViewPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "portals.yml");
    }

    public void load() {
        portals.clear();
        overworldChunkIndex.clear();
        netherChunkIndex.clear();
        if (!file.exists()) return;

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = cfg.getConfigurationSection("portals");
        if (root == null) return;

        for (String id : root.getKeys(false)) {
            ConfigurationSection sec = root.getConfigurationSection(id);
            if (sec == null) continue;

            PortalFrame ow = readFrame(sec.getConfigurationSection("overworld"));
            PortalFrame nether = readFrame(sec.getConfigurationSection("nether"));
            if (ow == null || nether == null) continue;

            ChestData chest = readChest(sec.getConfigurationSection("chest"));
            boolean manual = sec.getBoolean("manual", false);
            registerPair(new PortalPair(id, ow, nether, chest, manual));
        }
    }

    public void saveAsync() {
        YamlConfiguration cfg = new YamlConfiguration();
        for (PortalPair pair : portals.values()) {
            String base = "portals." + pair.getId();
            writeFrame(cfg, base + ".overworld", pair.getOverworldFrame());
            writeFrame(cfg, base + ".nether", pair.getNetherFrame());
            if (pair.getChestData() != null) {
                writeChest(cfg, base + ".chest", pair.getChestData());
            }
            if (pair.isManual()) {
                cfg.set(base + ".manual", true);
            }
        }

        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                if (!plugin.getDataFolder().exists()) {
                    plugin.getDataFolder().mkdirs();
                }
                File tmp = new File(plugin.getDataFolder(), "portals.yml.tmp");
                cfg.save(tmp);
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                plugin.getLogger().severe("Не удалось сохранить portals.yml: " + e.getMessage());
            }
        });
    }

    public void replaceAll(Collection<PortalPair> newPairs) {
        List<PortalPair> preservedManual = portals.values().stream()
                .filter(PortalPair::isManual)
                .toList();

        portals.clear();
        overworldChunkIndex.clear();
        netherChunkIndex.clear();

        for (PortalPair manualPair : preservedManual) {
            registerPair(manualPair);
        }
        for (PortalPair pair : newPairs) {
            if (!portals.containsKey(pair.getId())) {
                registerPair(pair);
            }
        }
        saveAsync();
    }

    public void upsertPair(PortalPair pair) {
        removePairFromIndex(portals.get(pair.getId()));
        registerPair(pair);
        saveAsync();
    }

    public boolean removePair(String id) {
        PortalPair removed = portals.remove(id);
        if (removed == null) return false;
        removePairFromIndex(removed);
        saveAsync();
        return true;
    }

    private void removePairFromIndex(PortalPair old) {
        if (old == null) return;
        PortalFrame ow = old.getOverworldFrame();
        List<PortalPair> owList = overworldChunkIndex.get(getChunkKey(ow.getChunkX(), ow.getChunkZ()));
        if (owList != null) owList.remove(old);

        PortalFrame nf = old.getNetherFrame();
        List<PortalPair> nfList = netherChunkIndex.get(getChunkKey(nf.getChunkX(), nf.getChunkZ()));
        if (nfList != null) nfList.remove(old);
    }
    private void registerPair(PortalPair pair) {
        portals.put(pair.getId(), pair);

        PortalFrame ow = pair.getOverworldFrame();
        long owKey = getChunkKey(ow.getChunkX(), ow.getChunkZ());
        overworldChunkIndex.computeIfAbsent(owKey, k -> new ArrayList<>()).add(pair);

        PortalFrame nf = pair.getNetherFrame();
        long nfKey = getChunkKey(nf.getChunkX(), nf.getChunkZ());
        netherChunkIndex.computeIfAbsent(nfKey, k -> new ArrayList<>()).add(pair);
    }

    public List<PortalPair> getNearbyPortals(boolean isNetherWorld, int chunkX, int chunkZ, int chunkRadius) {
        Map<Long, List<PortalPair>> index = isNetherWorld ? netherChunkIndex : overworldChunkIndex;
        List<PortalPair> result = new ArrayList<>();
        for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
            for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
                List<PortalPair> list = index.get(getChunkKey(chunkX + dx, chunkZ + dz));
                if (list != null) {
                    result.addAll(list);
                }
            }
        }
        return result;
    }

    public Collection<PortalPair> getAllPortals() {
        return Collections.unmodifiableCollection(portals.values());
    }

    public int size() {
        return portals.size();
    }

    public static long getChunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xffffffffL);
    }

    private PortalFrame readFrame(ConfigurationSection sec) {
        if (sec == null) return null;
        String world = sec.getString("world");
        if (world == null) return null;
        Axis axis;
        try {
            axis = Axis.valueOf(sec.getString("axis", "X"));
        } catch (IllegalArgumentException e) {
            axis = Axis.X;
        }
        return new PortalFrame(
                world,
                sec.getInt("min-x"), sec.getInt("min-y"), sec.getInt("min-z"),
                sec.getInt("max-x"), sec.getInt("max-y"), sec.getInt("max-z"),
                axis
        );
    }

    private void writeFrame(YamlConfiguration cfg, String path, PortalFrame f) {
        cfg.set(path + ".world", f.worldName());
        cfg.set(path + ".min-x", f.minX());
        cfg.set(path + ".min-y", f.minY());
        cfg.set(path + ".min-z", f.minZ());
        cfg.set(path + ".max-x", f.maxX());
        cfg.set(path + ".max-y", f.maxY());
        cfg.set(path + ".max-z", f.maxZ());
        cfg.set(path + ".axis", f.axis().name());
    }

    private ChestData readChest(ConfigurationSection sec) {
        if (sec == null) return null;
        String world = sec.getString("world");
        if (world == null) return null;
        BlockFace face;
        try {
            face = BlockFace.valueOf(sec.getString("facing", "NORTH"));
        } catch (IllegalArgumentException e) {
            face = BlockFace.NORTH;
        }
        return new ChestData(world, sec.getInt("x"), sec.getInt("y"), sec.getInt("z"), face);
    }

    private void writeChest(YamlConfiguration cfg, String path, ChestData c) {
        cfg.set(path + ".world", c.worldName());
        cfg.set(path + ".x", c.x());
        cfg.set(path + ".y", c.y());
        cfg.set(path + ".z", c.z());
        cfg.set(path + ".facing", c.facing().name());
    }
}
