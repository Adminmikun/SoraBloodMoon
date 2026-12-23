package vn.soramc.bloodmoon.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;

import java.io.File;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Adventure 5 MiniMessage & legacy '&' color message manager.
 */
public final class MessageManager {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final SoraBloodMoonPlugin plugin;
    private FileConfiguration messages;

    public MessageManager(SoraBloodMoonPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        this.messages = YamlConfiguration.loadConfiguration(file);
    }

    public Component parse(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        if (raw.contains("&") && !raw.contains("<")) {
            return LEGACY.deserialize(raw).decoration(TextDecoration.ITALIC, false);
        }
        return MINI_MESSAGE.deserialize(raw).decoration(TextDecoration.ITALIC, false);
    }

    public Component get(String path, Map<String, String> placeholders) {
        String raw = messages.getString(path, "<red>Missing message: " + path);
        return parse(applyPlaceholders(raw, placeholders));
    }

    public Component getPrefixed(String path, Map<String, String> placeholders) {
        String prefix = messages.getString("prefix", "<#b30000><bold>[Trăng Máu]</bold> <gray>» <reset>");
        String raw = messages.getString(path, "<red>Missing message: " + path);
        return parse(prefix + applyPlaceholders(raw, placeholders));
    }

    public void send(CommandSender sender, String path) {
        sender.sendMessage(getPrefixed(path, Map.of()));
    }

    public void send(CommandSender sender, String path, Map<String, String> placeholders) {
        sender.sendMessage(getPrefixed(path, placeholders));
    }

    public void sendRaw(CommandSender sender, String miniMessage) {
        sender.sendMessage(parse(miniMessage));
    }

    public void sendActionBar(Player player, String path, Map<String, String> placeholders) {
        player.sendActionBar(get(path, placeholders));
    }

    public void sendTitle(Player player, String titlePath, String subtitlePath, Map<String, String> placeholders) {
        Title title = Title.title(
                get(titlePath, placeholders),
                get(subtitlePath, placeholders),
                Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofMillis(700))
        );
        player.showTitle(title);
    }

    public void broadcastLines(String path, Map<String, String> placeholders) {
        List<String> lines = messages.getStringList(path);
        for (String line : lines) {
            Component comp = parse(applyPlaceholders(line, placeholders));
            Bukkit.getServer().sendMessage(comp);
        }
    }

    public String escape(String text) {
        return text == null ? "" : MINI_MESSAGE.escapeTags(text);
    }

    private String applyPlaceholders(String input, Map<String, String> placeholders) {
        if (placeholders == null || placeholders.isEmpty()) {
            return input;
        }
        String result = input;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            String safeVal = MINI_MESSAGE.escapeTags(entry.getValue() == null ? "" : entry.getValue());
            result = result.replace("%" + entry.getKey() + "%", safeVal);
        }
        return result;
    }
}
