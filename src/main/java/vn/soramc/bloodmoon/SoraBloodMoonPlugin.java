package vn.soramc.bloodmoon;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import vn.soramc.bloodmoon.command.BloodMoonCommand;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.config.MessageManager;
import vn.soramc.bloodmoon.event.BloodMoonManager;
import vn.soramc.bloodmoon.farm.MobFarmDetector;
import vn.soramc.bloodmoon.gui.BloodMoonGui;
import vn.soramc.bloodmoon.hook.GriefPreventionHook;
import vn.soramc.bloodmoon.hook.PlaceholderHook;
import vn.soramc.bloodmoon.hook.VaultHook;
import vn.soramc.bloodmoon.listener.BloodMoonListener;
import vn.soramc.bloodmoon.mob.ApocalypseAIController;
import vn.soramc.bloodmoon.mob.BloodMobFactory;
import vn.soramc.bloodmoon.mob.MutantAbilityController;
import vn.soramc.bloodmoon.mob.TotemBypassManager;
import vn.soramc.bloodmoon.reward.RewardManager;
import vn.soramc.bloodmoon.storage.StorageManager;

import java.io.File;
import java.sql.SQLException;
import java.util.logging.Level;

/**
 * Main entrypoint for SoraBloodMoon (Paper / Leaf 26.2, Java 25).
 */
public final class SoraBloodMoonPlugin extends JavaPlugin {

    private ConfigManager configManager;
    private MessageManager messageManager;
    private StorageManager storageManager;
    private VaultHook vaultHook;
    private GriefPreventionHook griefPreventionHook;
    private PlaceholderHook placeholderHook;

    private MobFarmDetector mobFarmDetector;
    private BloodMobFactory bloodMobFactory;
    private TotemBypassManager totemBypassManager;
    private BloodMoonManager bloodMoonManager;
    private ApocalypseAIController apocalypseAI;
    private MutantAbilityController mutantAbilities;
    private RewardManager rewardManager;
    private BloodMoonGui bloodMoonGui;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.configManager = new ConfigManager(this);
        this.messageManager = new MessageManager(this);

        this.storageManager = new StorageManager(new File(getDataFolder(), "data.db"), getLogger());
        try {
            this.storageManager.initialize();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Failed to initialize SQLite WAL database! Disabling SoraBloodMoon.", e);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        this.vaultHook = new VaultHook(this);
        this.griefPreventionHook = new GriefPreventionHook(this);

        this.mobFarmDetector = new MobFarmDetector(this, configManager, griefPreventionHook);
        this.mobFarmDetector.loadManualZones(storageManager.loadManualZones());

        this.bloodMobFactory = new BloodMobFactory(this, configManager, messageManager);
        this.totemBypassManager = new TotemBypassManager();
        this.bloodMoonManager = new BloodMoonManager(this, configManager, messageManager);
        this.apocalypseAI = new ApocalypseAIController(this, configManager, bloodMobFactory, mobFarmDetector, totemBypassManager);
        this.mutantAbilities = new MutantAbilityController(this, configManager, bloodMobFactory);
        this.rewardManager = new RewardManager(this, configManager, messageManager, storageManager, vaultHook);
        this.bloodMoonGui = new BloodMoonGui(this, configManager, messageManager);

        Bukkit.getPluginManager().registerEvents(
                new BloodMoonListener(this, configManager, bloodMoonManager, bloodMobFactory,
                        mobFarmDetector, totemBypassManager, rewardManager, bloodMoonGui),
                this
        );

        PluginCommand cmd = getCommand("sorabloodmoon");
        if (cmd != null) {
            BloodMoonCommand executor = new BloodMoonCommand(
                    this, configManager, messageManager, bloodMoonManager, mobFarmDetector, bloodMoonGui
            );
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            this.placeholderHook = new PlaceholderHook(this);
            this.placeholderHook.register();
            getLogger().info("Registered PlaceholderAPI expansion: %sorabloodmoon_*%");
        }

        bloodMoonManager.startScheduler();
        apocalypseAI.start();
        mutantAbilities.start();

        getLogger().info("SoraBloodMoon v" + getPluginMeta().getVersion() + " enabled (UTC+7 / Paper-Leaf 26.2).");
    }

    @Override
    public void onDisable() {
        if (apocalypseAI != null) {
            apocalypseAI.stop();
        }
        if (mutantAbilities != null) {
            mutantAbilities.stop();
        }
        if (bloodMoonManager != null) {
            bloodMoonManager.shutdown();
        }
        if (placeholderHook != null) {
            placeholderHook.unregister();
        }
        if (storageManager != null) {
            storageManager.shutdown();
        }
    }

    public void reloadAll() {
        configManager.reload();
        messageManager.reload();
        vaultHook.setup();
        apocalypseAI.start();
        mutantAbilities.start();
        bloodMoonManager.startScheduler();
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public MessageManager getMessageManager() {
        return messageManager;
    }

    public StorageManager getStorageManager() {
        return storageManager;
    }

    public VaultHook getVaultHook() {
        return vaultHook;
    }

    public GriefPreventionHook getGriefPreventionHook() {
        return griefPreventionHook;
    }

    public MobFarmDetector getMobFarmDetector() {
        return mobFarmDetector;
    }

    public BloodMobFactory getBloodMobFactory() {
        return bloodMobFactory;
    }

    public BloodMoonManager getBloodMoonManager() {
        return bloodMoonManager;
    }

    public ApocalypseAIController getApocalypseAIController() {
        return apocalypseAI;
    }
}
