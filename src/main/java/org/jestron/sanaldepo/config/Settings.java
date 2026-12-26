package org.jestron.sanaldepo.config;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;
import org.jestron.sanaldepo.SanalDepo;
import org.jestron.sanaldepo.gui.MenuLayout;
import org.jestron.sanaldepo.util.Blacklist;
import org.jestron.sanaldepo.util.ItemTemplate;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * config.yml'nin degismez anlik goruntusu. /depo yenile ile yeniden olusturulur.
 * Dosyada eksik olan her anahtar jar icindeki varsayilan config'den okunur.
 */
public final class Settings {

    private static final Pattern SOUND_KEY = Pattern.compile("([a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Pattern TABLE_PREFIX = Pattern.compile("[A-Za-z0-9_]{0,32}");

    // ---- veritabani ----
    public final boolean mysql;
    public final String tablePrefix;
    public final String sqliteFile;
    public final String mysqlHost;
    public final int mysqlPort;
    public final String mysqlDatabase;
    public final String mysqlUser;
    public final String mysqlPassword;
    public final boolean mysqlSsl;
    public final String mysqlExtra;
    public final int loadDelayTicks;
    public final boolean preferPaperFormat;

    // ---- depo ----
    public final int defaultVaults;
    public final int maxVaults;
    public final boolean opGetsMax;
    public final int autosaveMinutes;
    public final boolean savePlayerData;
    public final long openCooldownMs;
    public final boolean returnToMenu;
    public final boolean blockCreative;
    public final Set<String> disabledWorlds;
    public final Blacklist blacklist;
    public final boolean logAdminAccess;

    // ---- menu ----
    public final String menuTitle;
    public final String menuAdminTitle;
    /** Kenarlar + bos ic slotlar hazir dizilmis; her acilista tekrar olusturulmaz. */
    private final ItemStack[] menuBackground;
    public final boolean numberAsAmount;
    public final ItemTemplate unlockedVault;
    public final boolean showLocked;
    public final ItemTemplate lockedVault;
    public final boolean infoEnabled;
    public final int infoSlot;
    public final ItemTemplate info;
    public final List<String> infoAdminLore;

    // ---- depo ekrani ----
    public final String vaultTitle;
    public final String vaultAdminTitle;

    // ---- sesler ----
    public final String soundMenuOpen;
    public final String soundVaultOpen;
    public final String soundVaultClose;
    public final String soundLocked;
    public final String soundError;
    public final float soundVolume;
    public final float soundPitch;

    public Settings(SanalDepo plugin) {
        FileConfiguration c = plugin.getConfig();
        Logger log = plugin.getLogger();

        String type = text(c, "veritabani.tur").trim().toUpperCase(Locale.ROOT);
        this.mysql = type.equals("MYSQL") || type.equals("MARIADB");
        if (!mysql && !type.equals("SQLITE")) {
            // Yanlis yazilmis turde sessizce bos bir SQLite acmak depolari "silinmis" gosterir
            throw new IllegalArgumentException("veritabani.tur SQLITE veya MYSQL olmali, yazilan: " + type);
        }
        String prefix = text(c, "veritabani.tablo-oneki");
        if (!TABLE_PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("veritabani.tablo-oneki sadece harf, rakam ve _ icerebilir: " + prefix);
        }
        this.tablePrefix = prefix;
        this.sqliteFile = text(c, "veritabani.sqlite.dosya");
        this.mysqlHost = text(c, "veritabani.mysql.host");
        this.mysqlPort = c.getInt("veritabani.mysql.port");
        this.mysqlDatabase = text(c, "veritabani.mysql.veritabani");
        this.mysqlUser = text(c, "veritabani.mysql.kullanici");
        this.mysqlPassword = text(c, "veritabani.mysql.sifre");
        this.mysqlSsl = c.getBoolean("veritabani.mysql.ssl");
        this.mysqlExtra = text(c, "veritabani.mysql.ek-ayarlar");
        this.loadDelayTicks = Math.max(0, c.getInt("veritabani.yukleme-gecikmesi-tick"));
        this.preferPaperFormat = !text(c, "veritabani.esya-formati").trim().equalsIgnoreCase("BUKKIT");

        int max = c.getInt("depo.maksimum-hak");
        if (max < 1 || max > MenuLayout.HARD_CAP) {
            max = Math.max(1, Math.min(MenuLayout.HARD_CAP, max));
            log.warning("depo.maksimum-hak 1-" + MenuLayout.HARD_CAP + " arasinda olmali, " + max + " kullaniliyor.");
        }
        this.maxVaults = max;
        this.defaultVaults = Math.max(0, Math.min(max, c.getInt("depo.varsayilan-hak")));
        this.opGetsMax = c.getBoolean("depo.op-maksimum-alir");
        this.autosaveMinutes = Math.max(1, c.getInt("depo.otomatik-kayit-dakika"));
        this.savePlayerData = c.getBoolean("depo.oyuncu-verisini-kaydet");
        this.openCooldownMs = Math.max(0L, c.getLong("depo.acma-bekleme-ms"));
        this.returnToMenu = c.getBoolean("depo.kapaninca-menuye-don");
        this.blockCreative = c.getBoolean("depo.creative-engelle");

        Set<String> worlds = new HashSet<>();
        for (String w : c.getStringList("depo.engelli-dunyalar")) {
            worlds.add(w.toLowerCase(Locale.ROOT));
        }
        this.disabledWorlds = Collections.unmodifiableSet(worlds);

        Set<Material> blocked = EnumSet.noneOf(Material.class);
        for (String raw : c.getStringList("depo.yasakli-esyalar")) {
            Material m = Material.matchMaterial(raw.trim().toUpperCase(Locale.ROOT));
            if (m == null) {
                log.warning("depo.yasakli-esyalar icinde gecersiz malzeme: " + raw);
            } else {
                blocked.add(m);
            }
        }
        this.blacklist = new Blacklist(blocked);
        this.logAdminAccess = c.getBoolean("depo.admin-erisim-log");

        this.menuTitle = text(c, "menu.baslik");
        this.menuAdminTitle = text(c, "menu.admin-baslik");
        this.menuBackground = background(
                ItemTemplate.read(c, "menu.kenar", Material.GRAY_STAINED_GLASS_PANE, log).build(),
                ItemTemplate.read(c, "menu.kenar-alternatif", Material.BLACK_STAINED_GLASS_PANE, log).build(),
                ItemTemplate.read(c, "menu.kose", Material.LIGHT_BLUE_STAINED_GLASS_PANE, log).build(),
                ItemTemplate.read(c, "menu.bos-slot", Material.AIR, log).build());
        this.numberAsAmount = c.getBoolean("menu.numarayi-adet-olarak-goster");
        this.unlockedVault = ItemTemplate.read(c, "menu.acik-depo", Material.CHEST, log);
        this.showLocked = c.getBoolean("menu.kilitli-depo.goster");
        this.lockedVault = ItemTemplate.read(c, "menu.kilitli-depo", Material.BARRIER, log);

        this.infoEnabled = c.getBoolean("menu.bilgi.aktif");
        int slot = c.getInt("menu.bilgi.slot");
        if (slot < 0 || slot >= MenuLayout.SIZE || !MenuLayout.isBorder(slot)) {
            log.warning("menu.bilgi.slot bir kenar slotu olmali (" + slot + "), 49 kullaniliyor.");
            slot = 49;
        }
        this.infoSlot = slot;
        this.info = ItemTemplate.read(c, "menu.bilgi", Material.PLAYER_HEAD, log);
        this.infoAdminLore = c.getStringList("menu.bilgi.admin-lore");

        this.vaultTitle = text(c, "depo-ekrani.baslik");
        this.vaultAdminTitle = text(c, "depo-ekrani.admin-baslik");

        this.soundMenuOpen = sound(c, "menu-ac", log);
        this.soundVaultOpen = sound(c, "depo-ac", log);
        this.soundVaultClose = sound(c, "depo-kapat", log);
        this.soundLocked = sound(c, "kilitli", log);
        this.soundError = sound(c, "hata", log);
        this.soundVolume = (float) c.getDouble("sesler.ses-seviyesi");
        this.soundPitch = (float) c.getDouble("sesler.perde");
    }

    private static String text(FileConfiguration c, String path) {
        // Ikinci parametreli getString varsayilan config'e bakmaz; bu yuzden tek parametreli hali kullanilir
        String s = c.getString(path);
        return s == null ? "" : s;
    }

    private static String sound(FileConfiguration c, String key, Logger log) {
        String s = text(c, "sesler." + key).trim();
        if (!s.isEmpty() && !SOUND_KEY.matcher(s).matches()) {
            log.warning("Gecersiz ses anahtari sesler." + key + ": '" + s + "' (ornek: block.chest.open), ses kapatildi.");
            return "";
        }
        return s;
    }

    private static ItemStack[] background(ItemStack border, ItemStack alternate, ItemStack corner, ItemStack empty) {
        ItemStack[] items = new ItemStack[MenuLayout.SIZE];
        for (int slot = 0; slot < items.length; slot++) {
            items[slot] = !MenuLayout.isBorder(slot) ? empty
                    : MenuLayout.isCorner(slot) ? corner
                    : MenuLayout.isAlternate(slot) ? alternate : border;
        }
        return items;
    }

    /** Menu arka planinin yeni bir dizisi (simgeler paylasilir, envantere konurken sunucu kopyalar). */
    public ItemStack[] menuBackground() {
        return menuBackground.clone();
    }
}
