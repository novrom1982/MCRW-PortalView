package ru.mcrealworld.portalview;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import ru.mcrealworld.portalview.command.PortalViewCommand;
import ru.mcrealworld.portalview.config.LangManager;
import ru.mcrealworld.portalview.config.PluginConfig;
import ru.mcrealworld.portalview.hook.WorldGuardImporter;
import ru.mcrealworld.portalview.listener.PlayerMoveListener;
import ru.mcrealworld.portalview.storage.PortalStorage;
import ru.mcrealworld.portalview.task.PortalTouchTask;
import ru.mcrealworld.portalview.view.PortalViewRenderer;

public class PortalViewPlugin extends JavaPlugin {

    private PluginConfig pluginConfig;
    private LangManager langManager;
    private PortalStorage portalStorage;
    private PortalViewRenderer renderer;
    private WorldGuardImporter wgImporter;
    private PortalTouchTask touchTask;
    private PlayerMoveListener moveListener;

    @Override
    public void onEnable() {
        this.pluginConfig = new PluginConfig(this);
        this.langManager = new LangManager(this);
        this.portalStorage = new PortalStorage(this);
        this.portalStorage.load();

        this.renderer = new PortalViewRenderer(this);
        this.wgImporter = new WorldGuardImporter(this);
        this.touchTask = new PortalTouchTask(this);
        this.moveListener = new PlayerMoveListener(this);

        getServer().getPluginManager().registerEvents(moveListener, this);

        PluginCommand cmd = getCommand("portalview");
        if (cmd != null) {
            PortalViewCommand executor = new PortalViewCommand(this);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        moveListener.startViewTask();
        touchTask.startAutoScheduler();

        // После старта сервера прогреваем кэш блоков Незера для уже сохранённых порталов
        if (portalStorage.size() > 0) {
            getServer().getScheduler().runTaskLater(this, () -> touchTask.startTouch(getServer().getConsoleSender()), 40L);
        }

        getLogger().info("MCRW-PortalView v" + getPluginMeta().getVersion() + " enabled! Loaded portals: " + portalStorage.size());
    }

    @Override
    public void onDisable() {
        if (moveListener != null) {
            moveListener.stopViewTask();
        }
        if (touchTask != null) {
            touchTask.stopAutoScheduler();
        }
        if (renderer != null) {
            renderer.clearAll();
        }
    }

    public PluginConfig getPluginConfig() { return pluginConfig; }
    public LangManager getLangManager() { return langManager; }
    public PortalStorage getPortalStorage() { return portalStorage; }
    public PortalViewRenderer getRenderer() { return renderer; }
    public WorldGuardImporter getWgImporter() { return wgImporter; }
    public PortalTouchTask getTouchTask() { return touchTask; }
    public PlayerMoveListener getMoveListener() { return moveListener; }
}
