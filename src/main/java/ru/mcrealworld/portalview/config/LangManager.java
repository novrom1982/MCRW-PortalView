package ru.mcrealworld.portalview.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import ru.mcrealworld.portalview.PortalViewPlugin;

import java.io.File;
import java.util.List;
import java.util.Map;

public class LangManager {

    private final PortalViewPlugin plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private YamlConfiguration langConfig;
    private String prefix;

    public LangManager(PortalViewPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        saveDefaultLang("ru_RU.yml");
        saveDefaultLang("en_US.yml");

        String langName = plugin.getPluginConfig().getLanguage() + ".yml";
        File langFile = new File(plugin.getDataFolder(), "lang/" + langName);
        if (!langFile.exists()) {
            langFile = new File(plugin.getDataFolder(), "lang/ru_RU.yml");
        }
        this.langConfig = YamlConfiguration.loadConfiguration(langFile);
        this.prefix = langConfig.getString("prefix", "<gold>[MCRW-PortalView]</gold> ");
    }

    private void saveDefaultLang(String fileName) {
        File target = new File(plugin.getDataFolder(), "lang/" + fileName);
        if (!target.exists()) {
            plugin.saveResource("lang/" + fileName, false);
        }
    }

    public Component get(String path) {
        return get(path, Map.of());
    }

    public Component get(String path, Map<String, String> placeholders) {
        String raw = langConfig.getString(path, "<red>Missing lang key: " + path + "</red>");
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            raw = raw.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return miniMessage.deserialize(prefix + raw);
    }

    public void send(CommandSender sender, String path) {
        sender.sendMessage(get(path));
    }

    public void send(CommandSender sender, String path, Map<String, String> placeholders) {
        sender.sendMessage(get(path, placeholders));
    }

    public void sendList(CommandSender sender, String path) {
        List<String> lines = langConfig.getStringList(path);
        for (String line : lines) {
            sender.sendMessage(miniMessage.deserialize(line));
        }
    }
}
