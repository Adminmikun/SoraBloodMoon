package vn.soramc.bloodmoon.hook;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;

/**
 * Optional Vault Economy hook for 10-kill $2,000 Blood Moon milestone rewards.
 */
public final class VaultHook {

    private final SoraBloodMoonPlugin plugin;
    private Economy economy;

    public VaultHook(SoraBloodMoonPlugin plugin) {
        this.plugin = plugin;
        setup();
    }

    public void setup() {
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
            this.economy = null;
            return;
        }
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp != null) {
            this.economy = rsp.getProvider();
            plugin.getLogger().info("Hooked into Vault Economy: " + economy.getName());
        } else {
            this.economy = null;
        }
    }

    public boolean isAvailable() {
        return economy != null;
    }

    public boolean deposit(OfflinePlayer player, double amount) {
        if (economy == null || amount <= 0.0) {
            return false;
        }
        return economy.depositPlayer(player, amount).transactionSuccess();
    }
}
