package ru.mcrealworld.portalview.command;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ru.mcrealworld.portalview.PortalViewPlugin;

import java.util.List;
import java.util.Map;

public class PortalViewCommand implements CommandExecutor, TabCompleter {

    private final PortalViewPlugin plugin;
    private final ManualPortalAdder manualAdder;
    private static final List<String> SUBCOMMANDS = List.of("importwg", "touch", "add", "remove", "info", "reload");

    public PortalViewCommand(PortalViewPlugin plugin) {
        this.plugin = plugin;
        this.manualAdder = new ManualPortalAdder(plugin);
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
            case "touch" -> {
                if (args.length > 1 && args[1].equalsIgnoreCase("stop")) {
                    plugin.getTouchTask().stopTouch(sender);
                } else {
                    plugin.getTouchTask().startTouch(sender);
                }
            }
            case "add" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("Команда доступна только игрокам.");
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(MiniMessage.miniMessage().deserialize("<gold>[MCRW-PortalView]</gold> <yellow>Использование: /portalview add <название></yellow>"));
                    return true;
                }
                manualAdder.handleAdd(player, args[1]);
            }
            case "remove" -> {
                if (args.length < 2) {
                    sender.sendMessage(MiniMessage.miniMessage().deserialize("<gold>[MCRW-PortalView]</gold> <yellow>Использование: /portalview remove <название></yellow>"));
                    return true;
                }
                plugin.getRenderer().clearAll();
                if (plugin.getPortalStorage().removePair(args[1])) {
                    sender.sendMessage(MiniMessage.miniMessage().deserialize("<gold>[MCRW-PortalView]</gold> <green>Портал <gold>" + args[1] + "</gold> удалён.</green>"));
                } else {
                    sender.sendMessage(MiniMessage.miniMessage().deserialize("<gold>[MCRW-PortalView]</gold> <red>Портал <gold>" + args[1] + "</gold> не найден.</red>"));
                }
            }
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
        if (args.length == 2 && args[0].equalsIgnoreCase("remove")) {
            String input = args[1].toLowerCase();
            return plugin.getPortalStorage().getAllPortals().stream()
                    .map(p -> p.getId())
                    .filter(id -> id.toLowerCase().startsWith(input))
                    .toList();
        }
        return List.of();
    }
}
