package ru.mcrealworld.portalview.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.mcrealworld.portalview.PortalViewPlugin;

import java.util.List;
import java.util.Map;

public class PortalViewCommand implements CommandExecutor, TabCompleter {

    private final PortalViewPlugin plugin;
    private static final List<String> SUBCOMMANDS = List.of("importwg", "touch", "info", "reload");

    public PortalViewCommand(PortalViewPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("mcrw.portalview.admin")) {
            plugin.getLangManager().send(sender, "no-permission");
            return true;
        }

        if (args.length == 0) {
            plugin.getLangManager().sendList(sender, "usage");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "importwg" -> plugin.getWgImporter().runImport(sender);
            case "touch" -> plugin.getTouchTask().startTouch(sender);
            case "info" -> plugin.getLangManager().send(sender, "info", Map.of(
                    "count", String.valueOf(plugin.getPortalStorage().size()),
                    "view", String.valueOf(plugin.getPluginConfig().isViewEnabled())
            ));
            case "reload" -> {
                plugin.getRenderer().clearAll();
                plugin.getPluginConfig().reload();
                plugin.getLangManager().reload();
                plugin.getPortalStorage().load();
                plugin.getMoveListener().startViewTask();
                plugin.getTouchTask().startAutoScheduler();
                plugin.getLangManager().send(sender, "reloaded");
            }
            default -> plugin.getLangManager().sendList(sender, "usage");
        }

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (!sender.hasPermission("mcrw.portalview.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            String input = args[0].toLowerCase();
            return SUBCOMMANDS.stream()
                    .filter(s -> s.startsWith(input))
                    .toList();
        }
        return List.of();
    }
}
