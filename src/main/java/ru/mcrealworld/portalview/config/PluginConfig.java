package ru.mcrealworld.portalview.config;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.FileConfiguration;
import ru.mcrealworld.portalview.PortalViewPlugin;

public class PluginConfig {

    private final PortalViewPlugin plugin;

    private String language;
    private String overworldName;
    private String netherName;
    private String overworldRegionPrefix;
    private String netherRegionSuffix;

    private boolean viewEnabled;
    private int activationDistance;
    private int depth;
    private int padding;
    private Material backWallMaterial;
    private boolean showPlayersThroughPortal;
    private long updateIntervalTicks;

    private int portalsPerBatch;
    private long batchDelayTicks;
    private boolean restoreChests;
    private NamespacedKey lootTableKey;
    private int autoTouchIntervalHours;
    private boolean bidirectional;

    public PluginConfig(PortalViewPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig();

        this.language = cfg.getString("language", "ru_RU");
        this.overworldName = cfg.getString("worlds.overworld", "world");
        this.netherName = cfg.getString("worlds.nether", "world_nether");
        this.overworldRegionPrefix = cfg.getString("worlds.overworld-region-prefix", "portal_");
        this.netherRegionSuffix = cfg.getString("worlds.nether-region-suffix", "_n");

        this.viewEnabled = cfg.getBoolean("view.enabled", true);
        this.activationDistance = cfg.getInt("view.activation-distance", 14);
        this.depth = cfg.getInt("view.depth", 14);
        this.padding = cfg.getInt("view.padding", 4);

        String wallMatName = cfg.getString("view.back-wall-material", "NETHERRACK");
        Material mat = Material.matchMaterial(wallMatName);
        this.backWallMaterial = (mat != null && mat.isBlock()) ? mat : Material.AIR;

        this.bidirectional = cfg.getBoolean("view.bidirectional", true);

        this.showPlayersThroughPortal = cfg.getBoolean("view.show-players-through-portal", true);
        this.updateIntervalTicks = Math.max(1L, cfg.getLong("view.update-interval-ticks", 2L));

        this.portalsPerBatch = Math.max(1, cfg.getInt("touch.portals-per-batch", 2));
        this.batchDelayTicks = Math.max(1L, cfg.getLong("touch.batch-delay-ticks", 10L));
        this.restoreChests = cfg.getBoolean("touch.restore-chests", true);

        String rawKey = cfg.getString("touch.loot-table", "minecraft:chests/ruined_portal");
        this.lootTableKey = NamespacedKey.fromString(rawKey);
        if (this.lootTableKey == null) {
            this.lootTableKey = NamespacedKey.minecraft("chests/ruined_portal");
        }

        this.autoTouchIntervalHours = Math.max(0, cfg.getInt("touch.auto-touch-interval-hours", 0));
    }

    public String getLanguage() { return language; }
    public String getOverworldName() { return overworldName; }
    public String getNetherName() { return netherName; }
    public String getOverworldRegionPrefix() { return overworldRegionPrefix; }
    public String getNetherRegionSuffix() { return netherRegionSuffix; }
    public boolean isViewEnabled() { return viewEnabled; }
    public int getActivationDistance() { return activationDistance; }
    public int getDepth() { return depth; }
    public int getPadding() { return padding; }
    public Material getBackWallMaterial() { return backWallMaterial; }
    public boolean isShowPlayersThroughPortal() { return showPlayersThroughPortal; }
    public long getUpdateIntervalTicks() { return updateIntervalTicks; }
    public int getPortalsPerBatch() { return portalsPerBatch; }
    public long getBatchDelayTicks() { return batchDelayTicks; }
    public boolean isRestoreChests() { return restoreChests; }
    public NamespacedKey getLootTableKey() { return lootTableKey; }
    public int getAutoTouchIntervalHours() { return autoTouchIntervalHours; }
    public boolean isBidirectional() { return bidirectional; }
}
