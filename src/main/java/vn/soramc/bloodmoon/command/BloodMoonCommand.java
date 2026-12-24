package vn.soramc.bloodmoon.command;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.config.MessageManager;
import vn.soramc.bloodmoon.event.BloodMoonManager;
import vn.soramc.bloodmoon.farm.FarmZone;
import vn.soramc.bloodmoon.farm.MobFarmDetector;
import vn.soramc.bloodmoon.gui.BloodMoonGui;
import vn.soramc.bloodmoon.mob.BloodMobType;
import vn.soramc.bloodmoon.storage.PlayerStats;
import vn.soramc.bloodmoon.util.TimeUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Command executor & tab completer for /sorabloodmoon (/bloodmoon, /bm, /trangmau).
 */
public final class BloodMoonCommand implements CommandExecutor, TabCompleter {

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final MessageManager messages;
    private final BloodMoonManager bloodMoon;
    private final MobFarmDetector farmDetector;
    private final BloodMoonGui gui;

    public BloodMoonCommand(SoraBloodMoonPlugin plugin, ConfigManager config, MessageManager messages,
                            BloodMoonManager bloodMoon, MobFarmDetector farmDetector, BloodMoonGui gui) {
        this.plugin = plugin;
        this.config = config;
        this.messages = messages;
        this.bloodMoon = bloodMoon;
        this.farmDetector = farmDetector;
        this.gui = gui;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("sorabloodmoon.use")) {
            messages.send(sender, "commands.no-permission");
            return true;
        }

        if (args.length == 0) {
            if (sender instanceof Player player) {
                gui.open(player);
            } else {
                sendInfo(sender);
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "info", "status" -> {
                sendInfo(sender);
                return true;
            }
            case "gui" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "commands.player-only");
                    return true;
                }
                gui.open(player);
                return true;
            }
            case "start" -> {
                if (!checkAdmin(sender)) return true;
                handleStart(sender, args);
                return true;
            }
            case "stop" -> {
                if (!checkAdmin(sender)) return true;
                handleStop(sender, args);
                return true;
            }
            case "spawn" -> {
                if (!checkAdmin(sender)) return true;
                handleSpawn(sender, args);
                return true;
            }
            case "farm" -> {
                if (!checkAdmin(sender)) return true;
                handleFarm(sender, args);
                return true;
            }
            case "stats" -> {
                if (!checkAdmin(sender)) return true;
                handleStats(sender, args);
                return true;
            }
            case "reload" -> {
                if (!checkAdmin(sender)) return true;
                plugin.reloadAll();
                messages.send(sender, "commands.reloaded");
                return true;
            }
            default -> {
                sendHelp(sender, label);
                return true;
            }
        }
    }

    private boolean checkAdmin(CommandSender sender) {
        if (!sender.hasPermission("sorabloodmoon.admin")) {
            messages.send(sender, "commands.no-permission");
            return false;
        }
        return true;
    }

    private void sendInfo(CommandSender sender) {
        World world = sender instanceof Player p ? p.getWorld() : resolveDefaultWorld();
        boolean active = world != null && bloodMoon.isBloodMoonActive(world);
        messages.sendRaw(sender, "<#b30000><bold>━━━ ☠ SORA BLOOD MOON ☠ ━━━</bold>");
        if (world != null) {
            messages.sendRaw(sender, "<gray>Thế giới: <#ffaa00>" + messages.escape(world.getName())
                    + " <dark_gray>| <gray>Trạng thái: " + (active ? "<#ff3333><bold>ĐANG DIỄN RA</bold>" : "<green>Bình yên"));
            if (active) {
                messages.sendRaw(sender, "<gray>Còn lại: <#ffaa00>" + TimeUtil.formatDurationSeconds(bloodMoon.getRemainingSeconds(world)));
            }
        }
        int maxPerDay = config.getMaxBloodMoonsPerRealDay();
        if (maxPerDay > 0) {
            messages.sendRaw(sender, "<gray>Số lần Trăng Máu hôm nay (UTC+7): <#ffaa00>"
                    + bloodMoon.getTodayBloodMoonRunCount() + "/" + maxPerDay);
        }
        messages.sendRaw(sender, "<gray>Vùng Máy Farm đang kích hoạt: <#ff5555>" + farmDetector.getActiveFarmZoneCount());
        if (sender instanceof Player p) {
            PlayerStats stats = plugin.getStorageManager().getStatsIfPresent(p.getUniqueId());
            int total = stats != null ? stats.getTotalKills() : 0;
            double money = stats != null ? stats.getTotalMoneyEarned() : 0.0;
            if (config.isKillMilestoneEnabled()) {
                int req = config.getKillsRequiredForReward();
                int prog = stats != null ? stats.getMilestoneProgress() : 0;
                messages.sendRaw(sender, "<gray>Tiến độ của bạn: <#55ff55>" + prog + "/" + req
                        + " <gray>(Tổng: <#ffaa00>" + total + " kill<gray>, Tiền: <gold>"
                        + String.format(Locale.US, "%,.0fđ", money) + "<gray>)");
            } else {
                messages.sendRaw(sender, "<gray>Thống kê của bạn: <#ffaa00>" + total
                        + " kill <dark_gray>| <gray>Tiền đã nhận: <gold>"
                        + String.format(Locale.US, "%,.0fđ", money)
                        + " <dark_gray>(<gray>Thường: <gold>"
                        + String.format(Locale.US, "%,.0fđ", config.getNormalKillMoney())
                        + "<gray>, Đặc Biệt/Mutant/Khổng Lồ: <gold>"
                        + String.format(Locale.US, "%,.0fđ", config.getMutantKillMoney()) + "<dark_gray>)");
            }
        }
        messages.sendRaw(sender, "<gray>Giờ server: <white>" + TimeUtil.nowFormatted());
    }

    private void handleStart(CommandSender sender, String[] args) {
        World world = args.length >= 2 ? Bukkit.getWorld(args[1]) : (sender instanceof Player p ? p.getWorld() : resolveDefaultWorld());
        if (world == null) {
            messages.send(sender, "commands.world-not-found", Map.of("world", args.length >= 2 ? args[1] : "world"));
            return;
        }
        if (!config.isWorldAllowed(world.getName())) {
            messages.send(sender, "commands.world-excluded", Map.of("world", world.getName()));
            return;
        }
        if (bloodMoon.isBloodMoonActive(world)) {
            messages.send(sender, "commands.already-active", Map.of("world", world.getName()));
            return;
        }
        int duration = config.getDefaultManualDurationSeconds();
        boolean force = false;
        if (args.length >= 3) {
            if ("force".equalsIgnoreCase(args[2])) {
                force = true;
            } else {
                try {
                    duration = Math.max(0, Integer.parseInt(args[2]));
                } catch (NumberFormatException e) {
                    messages.send(sender, "commands.invalid-number", Map.of("value", args[2]));
                    return;
                }
            }
        }
        if (args.length >= 4 && "force".equalsIgnoreCase(args[3])) {
            force = true;
        }
        if (!force && bloodMoon.hasReachedDailyRealTimeLimit()) {
            messages.send(sender, "commands.daily-limit-reached", Map.of(
                    "used", String.valueOf(bloodMoon.getTodayBloodMoonRunCount()),
                    "max", String.valueOf(config.getMaxBloodMoonsPerRealDay()),
                    "world", world.getName()
            ));
            return;
        }
        if (!bloodMoon.startBloodMoon(world, duration, true, force)) {
            messages.send(sender, "commands.world-excluded", Map.of("world", world.getName()));
            return;
        }
        messages.send(sender, "commands.started", Map.of("world", world.getName()));
        if (sender instanceof Player player && player.getWorld().equals(world)) {
            if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
                messages.send(player, "commands.admin-creative-hint");
            }
            if (!farmDetector.isLocationEligible(player.getLocation())) {
                messages.send(player, "commands.admin-safe-radius-hint", Map.of("radius", String.valueOf(config.getSpawnSafeRadius())));
            }
        }
    }

    private void handleStop(CommandSender sender, String[] args) {
        World world = args.length >= 2 ? Bukkit.getWorld(args[1]) : (sender instanceof Player p ? p.getWorld() : resolveDefaultWorld());
        if (world == null) {
            messages.send(sender, "commands.world-not-found", Map.of("world", args.length >= 2 ? args[1] : "world"));
            return;
        }
        if (!bloodMoon.isBloodMoonActive(world)) {
            messages.send(sender, "commands.not-active", Map.of("world", world.getName()));
            return;
        }
        bloodMoon.endBloodMoon(world, true);
        messages.send(sender, "commands.stopped", Map.of("world", world.getName()));
    }

    private void handleSpawn(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "commands.player-only");
            return;
        }
        if (args.length < 2) {
            messages.send(sender, "commands.unknown-mob-type");
            return;
        }
        if (!config.isWorldAllowed(player.getWorld().getName())) {
            messages.send(sender, "commands.world-excluded", Map.of("world", player.getWorld().getName()));
            return;
        }
        BloodMobType type = BloodMobType.fromString(args[1]);
        if (type == null) {
            messages.send(sender, "commands.unknown-mob-type");
            return;
        }
        long nightId = player.getWorld().getFullTime() / 24000L;
        var spawned = plugin.getBloodMobFactory().spawnSpecificMob(player.getLocation(), type, nightId);
        if (spawned != null && !bloodMoon.isBloodMoonActive(player.getWorld())) {
            plugin.getBloodMobFactory().markAdminTestSpawn(spawned);
        }
        messages.send(sender, "commands.spawned", Map.of("type", type.name()));
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            messages.send(player, "commands.admin-creative-hint");
        }
    }

    private void handleFarm(CommandSender sender, String[] args) {
        if (args.length < 2) {
            messages.sendRaw(sender, "<yellow>Dùng: /bm farm <scan|list|add|protect|remove|clear>");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> {
                List<FarmZone> zones = farmDetector.getAllZones();
                messages.sendRaw(sender, "<#ffaa00><bold>Danh sách vùng Farm / Bảo vệ (" + zones.size() + "):</bold>");
                if (zones.isEmpty()) {
                    messages.sendRaw(sender, "<gray>Chưa có vùng nào.");
                } else {
                    for (FarmZone z : zones) {
                        messages.sendRaw(sender, "<gray>• <white>" + messages.escape(z.formatSummary()));
                    }
                }
            }
            case "clear" -> {
                int removed = farmDetector.clearAutoZones();
                messages.send(sender, "commands.farm-cleared", Map.of("count", String.valueOf(removed)));
            }
            case "scan" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "commands.player-only");
                    return;
                }
                MobFarmDetector.ScanReport r = farmDetector.inspectLocation(player.getLocation());
                messages.sendRaw(sender, "<#b30000><bold>━━━ Kiểm Tra Vùng Máy Farm ━━━</bold>");
                messages.sendRaw(sender, "<gray>Thế giới hợp lệ: " + boolBadge(r.worldAllowed())
                        + " <dark_gray>| <gray>Vị trí Spawn: "
                        + (r.inSpawnSafeRadius() ? "<aqua>TRONG VÙNG SPAWN AN TOÀN" : "<gray>Ngoài Spawn"));
                messages.sendRaw(sender, "<gray>GriefPrevention Claim: "
                        + (r.inGriefPreventionClaim()
                        ? "<aqua>CÓ (Chủ: " + messages.escape(r.claimOwner()) + ")"
                        : "<gray>Không"));
                messages.sendRaw(sender, "<gray>Điểm chết gần đây: <yellow>" + r.recentDeathScore() + "/" + config.getDeathScoreThreshold()
                        + " <dark_gray>| <gray>Quái kẹt cụm: <yellow>" + r.trappedMobCount() + "/" + config.getStuckMobThreshold());
                messages.sendRaw(sender, "<gray>Cấu trúc: Spawner=<aqua>" + r.structure().spawnerCount()
                        + "</aqua>, FarmScore=<yellow>" + r.structure().farmBlockScore()
                        + "</yellow>, HomeScore=<green>" + r.structure().homeBlockScore()
                        + "</green>, Ocean/Sky=<gold>" + r.structure().oceanOrSkyFarm());
                messages.sendRaw(sender, "<gray>FarmZone khớp: <white>" + (r.matchedFarmZone() != null
                        ? messages.escape(r.matchedFarmZone().formatSummary()) : "Không"));
                messages.sendRaw(sender, "<gray>SafeZone khớp: <white>" + (r.matchedSafeZone() != null
                        ? messages.escape(r.matchedSafeZone().formatSummary()) : "Không"));
                messages.sendRaw(sender, "<gray>Kết luận: " + (r.breachAllowedNow()
                        ? "<red><bold>QUÁI ĐƯỢC PHÉP PHÁ & BẮC BLOCK TẠI ĐÂY (Trừ Spawner)</bold>"
                        : "<green><bold>AN TOÀN — QUÁI KHÔNG ĐƯỢC PHÁ/ĐẶT BLOCK</bold>"));
            }
            case "add", "protect" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "commands.player-only");
                    return;
                }
                int rxz = config.getFarmZoneRadiusXZ();
                int ry = config.getFarmZoneRadiusY();
                if (args.length >= 3) {
                    try {
                        rxz = Math.max(4, Math.min(64, Integer.parseInt(args[2])));
                    } catch (NumberFormatException e) {
                        messages.send(sender, "commands.invalid-number", Map.of("value", args[2]));
                        return;
                    }
                }
                if (args.length >= 4) {
                    try {
                        ry = Math.max(4, Math.min(80, Integer.parseInt(args[3])));
                    } catch (NumberFormatException e) {
                        messages.send(sender, "commands.invalid-number", Map.of("value", args[3]));
                        return;
                    }
                }
                FarmZone.ZoneType type = action.equals("protect") ? FarmZone.ZoneType.PROTECTED_SAFE : FarmZone.ZoneType.MANUAL_FARM;
                FarmZone created = farmDetector.addManualZone(player.getLocation(), rxz, ry, type);
                String locStr = created.getWorldName() + " (" + created.getCenterX() + "," + created.getCenterY() + "," + created.getCenterZ() + ")";
                messages.send(sender, action.equals("protect") ? "commands.farm-protected" : "commands.farm-added", Map.of(
                        "loc", locStr,
                        "rxz", String.valueOf(rxz),
                        "ry", String.valueOf(ry)
                ));
            }
            case "remove" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "commands.player-only");
                    return;
                }
                FarmZone removed = farmDetector.removeZoneAt(player.getLocation());
                if (removed == null) {
                    messages.send(sender, "commands.farm-not-found");
                } else {
                    messages.send(sender, "commands.farm-removed");
                }
            }
            default -> messages.sendRaw(sender, "<yellow>Dùng: /bm farm <scan|list|add|protect|remove|clear>");
        }
    }

    private void handleStats(CommandSender sender, String[] args) {
        if (args.length < 2) {
            messages.sendRaw(sender, "<yellow>Dùng: /bm stats <tên_người_chơi>");
            return;
        }
        PlayerStats stats = plugin.getStorageManager().findStatsByName(args[1]);
        if (stats == null) {
            messages.sendRaw(sender, "<red>Không tìm thấy dữ liệu Trăng Máu cho người chơi <yellow>" + messages.escape(args[1]));
            return;
        }
        PlayerStats.Snapshot snap = stats.snapshot(TimeUtil.todayDateKey());
        messages.sendRaw(sender, "<#ffaa00><bold>Thống kê Trăng Máu: " + messages.escape(snap.name()) + "</bold>");
        messages.sendRaw(sender, "<gray>• Tổng quái đã hạ: <#ff5555>" + snap.totalKills()
                + " <gray>(Mutant: <#cc33ff>" + snap.mutantsKilled() + "<gray>)");
        messages.sendRaw(sender, "<gray>• Tiến độ mốc thưởng: <#55ff55>" + snap.milestoneProgress() + "/" + config.getKillsRequiredForReward());
        messages.sendRaw(sender, "<gray>• Tổng tiền đã nhận: <gold>$" + String.format(Locale.US, "%,.0f", snap.totalMoneyEarned())
                + " <gray>(Hôm nay UTC+7: <gold>$" + String.format(Locale.US, "%,.0f", snap.dailyMoneyEarned()) + "<gray>)");
    }

    private void sendHelp(CommandSender sender, String label) {
        String safeLabel = messages.escape(label);
        messages.sendRaw(sender, "<#b30000><bold>━━━ Lệnh SoraBloodMoon ━━━</bold>");
        messages.sendRaw(sender, "<yellow>/" + safeLabel + " <gray>- Mở GUI thông tin Trăng Máu");
        messages.sendRaw(sender, "<yellow>/" + safeLabel + " info <gray>- Xem trạng thái nhanh");
        if (sender.hasPermission("sorabloodmoon.admin")) {
            messages.sendRaw(sender, "<gold>/" + safeLabel + " start [world] [giây|force] [force] <gray>- Bật Trăng Máu ngay");
            messages.sendRaw(sender, "<gold>/" + safeLabel + " stop [world] <gray>- Tắt Trăng Máu");
            messages.sendRaw(sender, "<gold>/" + safeLabel + " spawn <loại_quái> <gray>- Triệu hồi quái đặc biệt");
            messages.sendRaw(sender, "<gold>/" + safeLabel + " farm <scan|list|add|protect|remove|clear> <gray>- Quản lý vùng máy farm");
            messages.sendRaw(sender, "<gold>/" + safeLabel + " stats <player> <gray>- Xem thống kê người chơi");
            messages.sendRaw(sender, "<gold>/" + safeLabel + " reload <gray>- Tải lại cấu hình");
        }
    }

    private World resolveDefaultWorld() {
        for (String name : config.getEnabledWorlds()) {
            World w = Bukkit.getWorld(name);
            if (w != null) return w;
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
    }

    private String boolBadge(boolean val) {
        return val ? "<green>OK" : "<red>KHÔNG";
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.add("info");
            out.add("gui");
            if (sender.hasPermission("sorabloodmoon.admin")) {
                out.addAll(List.of("start", "stop", "spawn", "farm", "stats", "reload"));
            }
            return filterPrefix(out, args[0]);
        }
        if (!sender.hasPermission("sorabloodmoon.admin")) {
            return List.of();
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "start", "stop" -> filterPrefix(Bukkit.getWorlds().stream().map(World::getName).toList(), args[1]);
                case "spawn" -> filterPrefix(Arrays.stream(BloodMobType.values()).map(Enum::name).toList(), args[1]);
                case "farm" -> filterPrefix(List.of("scan", "list", "add", "protect", "remove", "clear"), args[1]);
                case "stats" -> filterPrefix(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
                default -> List.of();
            };
        }
        if (sub.equals("start")) {
            if (args.length == 3) {
                return filterPrefix(List.of("600", "300", "force"), args[2]);
            }
            if (args.length == 4 && !"force".equalsIgnoreCase(args[2])) {
                return filterPrefix(List.of("force"), args[3]);
            }
        }
        return List.of();
    }

    private List<String> filterPrefix(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }
}
