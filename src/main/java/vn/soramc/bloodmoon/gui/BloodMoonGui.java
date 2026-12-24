package vn.soramc.bloodmoon.gui;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.config.MessageManager;
import vn.soramc.bloodmoon.event.BloodMoonManager;
import vn.soramc.bloodmoon.mob.BloodMobType;
import vn.soramc.bloodmoon.storage.PlayerStats;
import vn.soramc.bloodmoon.util.TimeUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Unified Java + Bedrock (Geyser) 27-slot GUI for SoraBloodMoon.
 * - Unused slots remain completely EMPTY (no stained glass pane fillers).
 * - Single click behavior (no Left-click vs Right-click split).
 * - Supports in-place inventory refresh so Bedrock clients never auto-close on refresh.
 * - Uses Paper 26.2 TooltipDisplay API and BMP-only Unicode symbols.
 */
public final class BloodMoonGui {

    public static final int SLOT_STATUS = 4;
    public static final int SLOT_PLAYER_STATS = 10;
    public static final int SLOT_MUTANT_INFO = 12;
    public static final int SLOT_APOCALYPSE_INFO = 14;
    public static final int SLOT_LEADERBOARD = 16;
    public static final int SLOT_CLOSE = 22;

    public static final class BloodMoonGuiHolder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }
    }

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final MessageManager messages;

    public BloodMoonGui(SoraBloodMoonPlugin plugin, ConfigManager config, MessageManager messages) {
        this.plugin = plugin;
        this.config = config;
        this.messages = messages;
    }

    public void open(Player player) {
        BloodMoonGuiHolder holder = new BloodMoonGuiHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, messages.parse("<#b30000><bold>☠ SORA BLOOD MOON ☠</bold>"));
        holder.setInventory(inv);
        populate(player, inv);
        player.openInventory(inv);
    }

    /**
     * Populates or refreshes the 27-slot GUI in-place (prevents Bedrock/Geyser same-tick auto-close).
     */
    public void populate(Player player, Inventory inv) {
        inv.clear();
        BloodMoonManager bm = plugin.getBloodMoonManager();
        World world = player.getWorld();
        boolean activeHere = bm.isBloodMoonActive(world);
        boolean activeAny = bm.isAnyBloodMoonActive();

        // Slot 4: Blood Moon Status (click to refresh in-place)
        List<String> statusLore = new ArrayList<>();
        statusLore.add("<gray>Thế giới hiện tại: <#ffaa00>" + messages.escape(world.getName()));
        if (activeHere) {
            statusLore.add("<gray>Trạng thái: <#ff3333><bold>ĐANG DIỄN RA!</bold>");
            statusLore.add("<gray>Thời gian còn lại: <#ffaa00>" + TimeUtil.formatDurationSeconds(bm.getRemainingSeconds(world)));
        } else if (activeAny) {
            statusLore.add("<gray>Trạng thái: <#ff8800>Đang diễn ra ở thế giới khác");
        } else {
            statusLore.add("<gray>Trạng thái: <#55ff55>Bình yên");
            statusLore.add("<gray>Số đêm yên bình đã qua: <white>" + bm.getQuietNights(world));
        }
        statusLore.add("<gray>Vùng Máy Farm đang bị quái nhắm: <#ff5555>" + plugin.getMobFarmDetector().getActiveFarmZoneCount());
        statusLore.add("<gray>Giờ máy chủ: <white>" + TimeUtil.nowFormatted());
        statusLore.add("");
        statusLore.add("<yellow>Nhấn để làm mới thông tin");
        inv.setItem(SLOT_STATUS, buildItem(
                activeHere ? Material.REDSTONE_BLOCK : Material.CLOCK,
                activeHere ? "<#ff2222><bold>☠ TRĂNG MÁU ĐANG LÊN</bold>" : "<#55ff55><bold>☀ TRẠNG THÁI TRĂNG MÁU</bold>",
                statusLore
        ));

        // Slot 10: Player Personal Stats & Kill Milestone Progress (read-only lookup)
        PlayerStats stats = plugin.getStorageManager().getStatsIfPresent(player.getUniqueId());
        PlayerStats.Snapshot snap = stats != null ? stats.snapshot(TimeUtil.todayDateKey()) : null;
        int totalKills = snap != null ? snap.totalKills() : 0;
        int mutantsKilled = snap != null ? snap.mutantsKilled() : 0;
        double moneyEarned = snap != null ? snap.totalMoneyEarned() : 0.0;

        String normalKillText = String.format(Locale.US, "%,.0fđ", config.getNormalKillMoney());
        String mutantKillText = String.format(Locale.US, "%,.0fđ", config.getMutantKillMoney());
        inv.setItem(SLOT_PLAYER_STATS, buildItem(
                Material.DIAMOND_SWORD,
                "<#ffaa00><bold>⚔ THỐNG KÊ SĂN QUÁI CỦA BẠN</bold>",
                List.of(
                        "<gray>Hạ gục đêm nay: <#ff5555>" + bm.getPlayerNightKills(player.getUniqueId()) + " con",
                        "<gray>Tổng quái Trăng Máu đã hạ: <#ffaa00>" + totalKills + " con",
                        "<gray>Mutant / Khổng Lồ đã hạ: <#cc33ff>" + mutantsKilled + " con",
                        "",
                        "<gray>Thưởng mỗi kill: <gold>" + normalKillText + " <dark_gray>| <light_purple>Đặc Biệt/Mutant/Khổng Lồ: <gold>" + mutantKillText,
                        "<gray>Tổng tiền đã nhận: <gold>" + String.format(Locale.US, "%,.0fđ", moneyEarned),
                        "",
                        "<gray><i>Hạ quái Trăng Máu nhận tiền trực tiếp + tăng EXP & rơi đồ hiếm!</i>"
                )
        ));

        // Slot 12: Mutant Mobs & Gear Info (reads live config percentages/multipliers)
        int equipPct = (int) Math.round(config.getEquipChance() * 100.0);
        String expMin = trimDecimal(config.getExpMultiplier(BloodMobType.ENHANCED));
        String expMax = trimDecimal(config.getExpMultiplier(BloodMobType.TITAN_ZOMBIE));
        inv.setItem(SLOT_MUTANT_INFO, buildItem(
                Material.ZOMBIE_HEAD,
                "<#cc0000><bold>☠ QUÁI ĐỘT BIẾN, KHỔNG LỒ & MACE</bold>",
                List.of(
                        "<gray>• <red>" + equipPct + "% quái</red> mang giáp <aqua>Sắt → Netherite</aqua> & <yellow>1–5 Totem</yellow>.",
                        "<gray>• <aqua>Chiến Thần Mace:</aqua> Bay Elytra + lao đập Mace (tối đa 5 độ bền giáp/đòn).",
                        "<gray>• <green>Kỵ Sĩ Giáo & Bẫy Nhện Xe TNT:</green> Lướt giáo zig-zag & thả tơ + xe TNT.",
                        "<gray>• <#00ccff>Đinh Ba Sét & Zombie Netherpot:</#00ccff> Ném Trident gọi sét & tự ném bình hồi máu!",
                        "<gray>• <light_purple>Phù Thủy Hỗ Trợ:</light_purple> Đi theo ném thuốc Hồi Máu / Sức Mạnh / Tàng Hình.",
                        "<gray>• <dark_red>Quái Khổng Lồ (Titan):</dark_red> Cao to gấp 2.55–3.00x, máu cực trâu!",
                        "<gray>• <gold>5 dòng Mutant & Titan:</gold> Zombie, Skeleton, Creeper, Spider, Enderman.",
                        "",
                        "<gray>• Rơi trang bị & vật phẩm hiếm + <green>x" + expMin + " đến x" + expMax + " EXP</green>!"
                )
        ));

        // Slot 14: Apocalypse Farm Breachers & TNT Suicide Bomber Info
        inv.setItem(SLOT_APOCALYPSE_INFO, buildItem(
                Material.TNT,
                "<#ff0044><bold>⚠ PHÁ MÁY FARM & CẢM TỬ TNT</bold>",
                List.of(
                        "<gray>• <yellow>Quái Phá Farm (Cúp/Xẻng):</yellow> Đập xuyên tường/hố máy farm.",
                        "<gray>• <gold>Quái Bắc Block:</gold> Tự xếp cột & bắc cầu leo lên chỗ AFK.",
                        "<gray>  <white>(" + (config.isPlacedBlocksPersist() ? "Block quái đặt lên tồn tại vĩnh viễn!" : "Block tự dọn sau 60 giây.") + ")</white>",
                        "<gray>• <#ff0044>Quái Cảm Tử TNT:</#ff0044> Không phá block, nổ chết player <#ff3333><bold>BỎ QUA TOTEM!</bold></#ff3333>",
                        "",
                        "<green><bold>Quy tắc nhận diện Farm & Bảo vệ Nhà:</bold></green>",
                        "<gray>• Claim GriefPrevention & Nhà dân <green>ĐƯỢC BẢO VỆ 100%</green>!",
                        "<gray>• Giới hạn tối đa <gold>" + config.getMaxBloodMoonsPerRealDay() + " lần Trăng Máu / ngày</gold> (UTC+7).",
                        "<gray>• Khối <aqua>Spawner</aqua> của người chơi <green>LUÔN ĐƯỢC BẢO VỆ</green>!"
                )
        ));

        // Slot 16: Top 5 Blood Moon Hunters (cached in StorageManager)
        List<PlayerStats.Snapshot> top = plugin.getStorageManager().getTopKillers(5);
        List<String> topLore = new ArrayList<>();
        if (top.isEmpty()) {
            topLore.add("<gray>Chưa có dữ liệu thợ săn nào.");
        } else {
            for (int i = 0; i < top.size(); i++) {
                PlayerStats.Snapshot entry = top.get(i);
                topLore.add(String.format(Locale.US, "<gold>#%d <white>%s <dark_gray>- <#ff5555>%d kill <gray>(<gold>%,.0fđ<gray>)",
                        i + 1, messages.escape(entry.name()), entry.totalKills(), entry.totalMoneyEarned()));
            }
        }
        inv.setItem(SLOT_LEADERBOARD, buildItem(
                Material.GOLD_INGOT,
                "<gold><bold>★ TOP THỢ SĂN TRĂNG MÁU</bold>",
                topLore
        ));

        // Slot 22: Close button
        inv.setItem(SLOT_CLOSE, buildItem(
                Material.BARRIER,
                "<red><bold>✖ Đóng Menu</bold>",
                List.of("<gray>Nhấn để đóng giao diện")
        ));
    }

    private ItemStack buildItem(Material material, String title, List<String> loreLines) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.parse(title));
            List<Component> lore = new ArrayList<>(loreLines.size());
            for (String line : loreLines) {
                lore.add(messages.parse(line));
            }
            meta.lore(lore);
            stack.setItemMeta(meta);
        }
        // Paper 26.2 modern TooltipDisplay cleanly hides "+7 Attack Damage" on DIAMOND_SWORD
        stack.setData(DataComponentTypes.TOOLTIP_DISPLAY,
                TooltipDisplay.tooltipDisplay()
                        .addHiddenComponents(DataComponentTypes.ATTRIBUTE_MODIFIERS, DataComponentTypes.ENCHANTMENTS)
                        .build());
        return stack;
    }

    private static String trimDecimal(double v) {
        return (v == Math.floor(v)) ? String.valueOf((int) v) : String.format(Locale.US, "%.1f", v);
    }
}
