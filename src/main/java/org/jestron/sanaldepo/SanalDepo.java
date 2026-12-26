package org.jestron.sanaldepo;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.jestron.sanaldepo.command.DepoCommand;
import org.jestron.sanaldepo.config.Messages;
import org.jestron.sanaldepo.config.Settings;
import org.jestron.sanaldepo.gui.MenuGui;
import org.jestron.sanaldepo.listener.InventoryListener;
import org.jestron.sanaldepo.listener.PlayerListener;
import org.jestron.sanaldepo.storage.Database;
import org.jestron.sanaldepo.storage.RecoveryStore;
import org.jestron.sanaldepo.vault.VaultManager;

import java.io.File;
import java.io.IOException;
import java.util.logging.Level;

/**
 * SanalDepo - PlayerVaults mantiginda sanal depo eklentisi.
 *
 * @author Jestron
 */
public final class SanalDepo extends JavaPlugin {

    private static final long SWEEP_INTERVAL_TICKS = 20L * 30L;

    private Settings settings;
    private Messages messages;
    private Database database;
    private VaultManager vaultManager;
    private MenuGui menuGui;
    private BukkitTask autosaveTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            this.settings = readSettings();
            this.messages = new Messages(this);
        } catch (Exception e) {
            getLogger().severe("config.yml okunamadi, eklenti acilmadi. Hatayi duzeltip sunucuyu yeniden baslatin: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        RecoveryStore recovery = new RecoveryStore(getDataFolder(), getLogger());
        this.database = new Database(this, settings);
        try {
            database.connect();
            recovery.importAll(database);
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "Veritabani acilamadi! Eklenti devre disi birakiliyor.", t);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.vaultManager = new VaultManager(this, database, recovery);
        this.menuGui = new MenuGui(this);

        getServer().getPluginManager().registerEvents(new InventoryListener(this), this);
        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);

        PluginCommand cmd = getCommand("depo");
        if (cmd != null) {
            DepoCommand executor = new DepoCommand(this);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        startAutosave();
        Bukkit.getScheduler().runTaskTimer(this, vaultManager::sweep, SWEEP_INTERVAL_TICKS, SWEEP_INTERVAL_TICKS);

        // /reload veya PlugMan sonrasi cevrimici oyunculari hazirla
        for (Player p : Bukkit.getOnlinePlayers()) {
            vaultManager.handleJoin(p);
        }

        getLogger().info("SanalDepo v" + getDescription().getVersion() + " aktif. Veritabani: "
                + (settings.mysql ? "MySQL" : "SQLite") + ", esya formati: "
                + (vaultManager.isPaperFormat() ? "Paper" : "Bukkit") + ", maksimum depo: " + settings.maxVaults);
    }

    @Override
    public void onDisable() {
        if (menuGui != null) {
            menuGui.closeAll();
        }
        if (vaultManager != null) {
            vaultManager.shutdown();
        }
        if (database != null) {
            database.close();
        }
    }

    /**
     * reloadConfig() bozuk bir dosyada hata vermez, varsayilanlara doner (MySQL kullanan sunucu bos bir
     * SQLite ile acilir). Bu yuzden dosya once ayrica dogrulanir.
     */
    private Settings readSettings() throws IOException, InvalidConfigurationException {
        new YamlConfiguration().load(new File(getDataFolder(), "config.yml"));
        reloadConfig();
        return new Settings(this);
    }

    private void startAutosave() {
        if (autosaveTask != null) {
            autosaveTask.cancel();
        }
        long ticks = 20L * 60L * settings.autosaveMinutes;
        autosaveTask = Bukkit.getScheduler().runTaskTimer(this, vaultManager::autosave, ticks, ticks);
    }

    /**
     * Config ve mesajlari yeniler (veritabani bolumu icin sunucu yeniden baslatilmalidir).
     *
     * @return config okunamadiysa false; eski ayarlar kullanilmaya devam eder
     */
    public boolean reloadAll() {
        try {
            saveDefaultConfig();
            this.settings = readSettings();
            this.messages.reload();
        } catch (Exception e) {
            getLogger().severe("Yenileme basarisiz, eski ayarlar kullaniliyor: " + e.getMessage());
            return false;
        }
        startAutosave();
        return true;
    }

    public Settings settings() {
        return settings;
    }

    public Messages messages() {
        return messages;
    }

    public VaultManager vaults() {
        return vaultManager;
    }

    public MenuGui menu() {
        return menuGui;
    }
}
