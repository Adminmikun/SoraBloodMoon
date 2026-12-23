package vn.soramc.bloodmoon.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.storage.PlayerStats;
import vn.soramc.bloodmoon.util.TimeUtil;

import java.util.Locale;

/**
 * Thread-safe PlaceholderAPI expansion providing %sorabloodmoon_*% placeholders.
 * Safe to invoke from async chat/TAB/scoreboard threads.
 */
public final class PlaceholderHook extends PlaceholderExpansion {

    private final SoraBloodMoonPlugin plugin;

    public PlaceholderHook(SoraBloodMoonPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "sorabloodmoon";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Adminmikun";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        return switch (params.toLowerCase(Locale.ROOT)) {
            case "active" -> String.valueOf(plugin.getBloodMoonManager().isAnyBloodMoonActive());
            case "status" -> plugin.getBloodMoonManager().isAnyBloodMoonActive() ? "Đang diễn ra" : "Bình yên";
            case "time_left" -> {
                long secs = plugin.getBloodMoonManager().getPrimaryRemainingSeconds();
                yield secs > 0 ? TimeUtil.formatDurationSeconds(secs) : "--:--";
            }
            case "farm_zones" -> String.valueOf(plugin.getMobFarmDetector().getActiveFarmZoneCount());
            case "kills" -> {
                if (player == null) yield "0";
                PlayerStats s = plugin.getStorageManager().getStatsIfPresent(player.getUniqueId());
                yield s == null ? "0" : String.valueOf(s.getTotalKills());
            }
            case "night_kills" -> {
                if (player == null) yield "0";
                yield String.valueOf(plugin.getBloodMoonManager().getPlayerNightKills(player.getUniqueId()));
            }
            case "progress" -> {
                int req = plugin.getConfigManager().getKillsRequiredForReward();
                if (player == null) yield "0/" + req;
                PlayerStats s = plugin.getStorageManager().getStatsIfPresent(player.getUniqueId());
                yield (s == null ? 0 : s.getMilestoneProgress()) + "/" + req;
            }
            case "money_earned" -> {
                if (player == null) yield "0";
                PlayerStats s = plugin.getStorageManager().getStatsIfPresent(player.getUniqueId());
                yield s == null ? "0" : String.format(Locale.US, "%,.0f", s.getTotalMoneyEarned());
            }
            case "mutants_killed" -> {
                if (player == null) yield "0";
                PlayerStats s = plugin.getStorageManager().getStatsIfPresent(player.getUniqueId());
                yield s == null ? "0" : String.valueOf(s.getMutantsKilled());
            }
            default -> null;
        };
    }
}
