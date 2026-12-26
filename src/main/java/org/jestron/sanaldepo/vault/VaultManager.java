package org.jestron.sanaldepo.vault;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.jestron.sanaldepo.SanalDepo;
import org.jestron.sanaldepo.config.Settings;
import org.jestron.sanaldepo.gui.MenuLayout;
import org.jestron.sanaldepo.gui.VaultHolder;
import org.jestron.sanaldepo.storage.Database;
import org.jestron.sanaldepo.storage.ItemCodec;
import org.jestron.sanaldepo.storage.RecoveryStore;
import org.jestron.sanaldepo.util.Sounds;
import org.jestron.sanaldepo.util.Text;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Depo cekirdegi: onbellek, yukleme, kaydetme, acma/kapama.
 *
 * Is parcacigi modeli:
 *  - Tum durum (onbellek, envanterler) SADECE ana is parcacigindan degistirilir.
 *  - Veritabani, sikistirma ve esya kodlama/cozme TEK bir IO is parcaciginda sirayla yapilir.
 *    "cikista kaydet -> hizli tekrar giriste yukle" sirasi bu yuzden her zaman dogrudur.
 *  - IO is parcacigina yalnizca kendisine ait esya kopyalari verilir.
 *
 * Dupe korumasi:
 *  - Bir depo icin tek bir canli envanter vardir; sahibi + yoneticiler ayni envanteri gorur.
 *  - Envanter, son izleyici kapatana kadar asil kaynaktir; sonra icerik kopyalanip kaydedilir.
 *  - Icerik degistiyse oyuncunun envanter dosyasi da kaydedilir: sunucu cokerse depo ile
 *    envanter ayni ana doner.
 *  - Onbellekten kopmus bir envanterde tum tiklamalar iptal edilir.
 *  - Okunamayan (bozuk) depolar acilmaz ve uzerine asla yazilmaz.
 */
public final class VaultManager {

    public static final String PERM_USE = "sanaldepo.kullan";
    public static final String PERM_ADMIN_VIEW = "sanaldepo.admin.gor";
    public static final String PERM_ADMIN_EDIT = "sanaldepo.admin.duzenle";
    public static final String PERM_RELOAD = "sanaldepo.admin.yenile";
    public static final String PERM_BYPASS_CREATIVE = "sanaldepo.bypass.creative";
    public static final String PERM_BYPASS_WORLD = "sanaldepo.bypass.dunya";
    public static final String PERM_BYPASS_COOLDOWN = "sanaldepo.bypass.bekleme";
    public static final String PERM_BYPASS_BLACKLIST = "sanaldepo.bypass.yasakli";

    private static final String[] VAULT_PERMS = new String[MenuLayout.HARD_CAP + 1];

    static {
        for (int i = 1; i < VAULT_PERMS.length; i++) {
            VAULT_PERMS[i] = "sanaldepo.depo." + i;
        }
    }

    /** Cevrimdisi oyuncu kaydinin (yonetici bakisi) bosta kalinca onbellekte tutulma suresi. */
    private static final long OFFLINE_IDLE_MS = 60_000L;
    private static final int SHUTDOWN_WAIT_SECONDS = 60;

    private static final class ReturnInfo {
        final UUID owner;
        final String name;
        final VaultHolder holder;

        ReturnInfo(UUID owner, String name, VaultHolder holder) {
            this.owner = owner;
            this.name = name;
            this.holder = holder;
        }
    }

    private final SanalDepo plugin;
    private final Database db;
    private final RecoveryStore recovery;
    private final ItemCodec codec;
    private final ExecutorService io;

    private final Map<UUID, PlayerVaults> cache = new HashMap<>();
    /** Izleyici -> su an acik deposu. */
    private final Map<UUID, VaultHolder> viewing = new HashMap<>();
    private final Map<UUID, Long> lastVaultOpen = new HashMap<>();
    private final Map<UUID, Long> lastMenuOpen = new HashMap<>();
    private final Map<UUID, ReturnInfo> menuReturn = new HashMap<>();
    /** Menuye donusu bekleyen oyuncular (bir tik). */
    private final Map<UUID, ReturnInfo> pendingReturn = new HashMap<>();
    /** Coklu sunucu modunda yukleme gecikmesini bekleyen oyuncular. */
    private final Map<UUID, Player> joinGate = new HashMap<>();
    private volatile boolean shuttingDown;
    /** Kapanista veritabanina ulasilamadi: kalan kayitlar beklemeden kurtarma dosyasina yazilir. */
    private volatile boolean dbOffline;

    public VaultManager(SanalDepo plugin, Database db, RecoveryStore recovery) {
        this.plugin = plugin;
        this.db = db;
        this.recovery = recovery;
        this.codec = new ItemCodec(plugin.settings().preferPaperFormat);
        this.io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "SanalDepo-IO");
            t.setDaemon(true);
            return t;
        });
    }

    public boolean isPaperFormat() {
        return codec.isPaperFormat();
    }

    private Settings settings() {
        return plugin.settings();
    }

    /** Ayni MySQL'i birden fazla sunucu paylasiyor (yukleme-gecikmesi-tick > 0). */
    private boolean multiServer() {
        return db.isMySql() && settings().loadDelayTicks > 0;
    }

    /** Ana is parcaciginda calistir. Kapanista sessizce yok sayilir. */
    private void sync(Runnable task) {
        if (shuttingDown || !plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (IllegalPluginAccessException ignored) {
            // eklenti kapaniyor
        }
    }

    // =====================================================================
    //  Yetki / kisitlama
    // =====================================================================

    /** Oyuncunun kullanabilecegi depo sayisi (0..maksimum-hak). OP olsa bile maksimum-hak asilamaz. */
    public int allowedVaults(Player p) {
        if (!p.hasPermission(PERM_USE)) {
            return 0;
        }
        Settings s = settings();
        boolean explicitOnly = !s.opGetsMax && p.isOp();
        for (int n = s.maxVaults; n > s.defaultVaults; n--) {
            String perm = VAULT_PERMS[n];
            if (p.hasPermission(perm) && (!explicitOnly || p.isPermissionSet(perm))) {
                return n;
            }
        }
        return s.defaultVaults;
    }

    private boolean inBlockedMode(Player p) {
        GameMode gm = p.getGameMode();
        return gm == GameMode.SPECTATOR
                || (gm == GameMode.CREATIVE && settings().blockCreative && !p.hasPermission(PERM_BYPASS_CREATIVE));
    }

    private boolean inBlockedWorld(Player p) {
        Settings s = settings();
        return !s.disabledWorlds.isEmpty()
                && s.disabledWorlds.contains(p.getWorld().getName().toLowerCase(Locale.ROOT))
                && !p.hasPermission(PERM_BYPASS_WORLD);
    }

    /** Oyuncunun KENDI deposunu kullanmasi icin dunya / oyun modu kisitlamalari. */
    public boolean checkEnvironment(Player p) {
        String error = inBlockedWorld(p) ? "dunya-engelli" : inBlockedMode(p) ? "creative" : null;
        if (error == null) {
            return true;
        }
        plugin.messages().send(p, error);
        Sounds.play(p, settings(), settings().soundError);
        return false;
    }

    private boolean checkCooldown(Player p, Map<UUID, Long> last) {
        long wait = settings().openCooldownMs;
        if (wait <= 0 || p.hasPermission(PERM_BYPASS_COOLDOWN)) {
            return true;
        }
        long now = System.nanoTime();
        Long prev = last.get(p.getUniqueId());
        if (prev != null && now - prev < TimeUnit.MILLISECONDS.toNanos(wait)) {
            plugin.messages().send(p, "bekle");
            return false;
        }
        last.put(p.getUniqueId(), now);
        return true;
    }

    /** /depo komutunun ust uste calistirilmasini sinirlar. */
    public boolean checkMenuCooldown(Player p) {
        return checkCooldown(p, lastMenuOpen);
    }

    // =====================================================================
    //  Onbellek / yukleme
    // =====================================================================

    /**
     * Oyuncunun depolarini yukler (onbellekte varsa hemen doner).
     * callback ana is parcaciginda cagrilir; yukleme basarisizsa state FAILED olur.
     */
    private void load(UUID uuid, String name, Consumer<PlayerVaults> callback) {
        PlayerVaults pv = cache.get(uuid);
        if (pv != null) {
            if (name != null) {
                pv.name = name;
            }
            pv.touch();
            if (callback == null) {
                return;
            }
            if (pv.state == PlayerVaults.State.LOADING) {
                pv.waiters.add(callback);
            } else {
                callback.accept(pv);
            }
            return;
        }
        if (shuttingDown) {
            return;
        }
        PlayerVaults created = new PlayerVaults(uuid, name);
        cache.put(uuid, created);
        if (callback != null) {
            created.waiters.add(callback);
        }
        io.execute(() -> {
            List<VaultSlot> slots = null;
            Throwable error = null;
            try {
                slots = readVaults(uuid);
            } catch (Throwable t) {
                error = t;
            }
            final List<VaultSlot> fSlots = slots;
            final Throwable fError = error;
            sync(() -> finishLoad(created, fSlots, fError));
        });
    }

    /** IO is parcacigi: tek sorguda oku ve coz. */
    private List<VaultSlot> readVaults(UUID uuid) throws Exception {
        Map<Integer, byte[]> raw = db.loadAll(uuid);
        List<VaultSlot> slots = new ArrayList<>(raw.size());
        for (Map.Entry<Integer, byte[]> e : raw.entrySet()) {
            int number = e.getKey();
            try {
                slots.add(new VaultSlot(number, codec.decode(e.getValue(), VaultSlot.SIZE), false));
            } catch (Throwable t) {
                slots.add(new VaultSlot(number, new ItemStack[VaultSlot.SIZE], true));
                plugin.getLogger().log(Level.SEVERE, "Depo verisi cozulemedi ve kilitlendi (veri silinmedi): "
                        + uuid + " depo #" + number, t);
            }
        }
        return slots;
    }

    private void finishLoad(PlayerVaults pv, List<VaultSlot> slots, Throwable error) {
        if (cache.get(pv.owner) != pv) {
            return;
        }
        if (slots == null) {
            plugin.getLogger().log(Level.SEVERE, "Depolar yuklenemedi: " + pv.name + " (" + pv.owner + ")", error);
            pv.state = PlayerVaults.State.FAILED;
            cache.remove(pv.owner); // bir sonraki denemede bastan yuklensin
        } else {
            for (VaultSlot slot : slots) {
                pv.vaults.put(slot.number, slot);
            }
            pv.state = PlayerVaults.State.READY;
        }
        pv.touch();
        List<Consumer<PlayerVaults>> waiting = new ArrayList<>(pv.waiters);
        pv.waiters.clear();
        for (Consumer<PlayerVaults> c : waiting) {
            try {
                c.accept(pv);
            } catch (Throwable t) {
                plugin.getLogger().log(Level.SEVERE, "Depo acilirken hata", t);
            }
        }
    }

    /** Bekleyen kaydi, acik envanteri olmayan kayit: guvenle atilip veritabanindan tekrar okunabilir. */
    private static boolean isClean(PlayerVaults pv) {
        return pv.state != PlayerVaults.State.LOADING
                && pv.pendingWrites == 0
                && pv.pins == 0
                && !pv.hasOpenHolder()
                && !pv.hasFailedSave();
    }

    private void tryEvict(PlayerVaults pv) {
        if (cache.get(pv.owner) == pv && Bukkit.getPlayer(pv.owner) == null && isClean(pv)) {
            cache.remove(pv.owner);
        }
    }

    /** Periyodik temizlik: cevrimdisi ve bosta kalan kayitlari bellekten atar. */
    public void sweep() {
        long now = System.currentTimeMillis();
        cache.values().removeIf(pv -> (pv.evictAsap || now - pv.lastAccess > OFFLINE_IDLE_MS)
                && Bukkit.getPlayer(pv.owner) == null && isClean(pv));
    }

    // =====================================================================
    //  Kaydetme
    // =====================================================================

    private static ItemStack[] cloneContents(ItemStack[] src) {
        ItemStack[] copy = new ItemStack[VaultSlot.SIZE];
        int n = Math.min(src.length, VaultSlot.SIZE);
        for (int i = 0; i < n; i++) {
            ItemStack it = src[i];
            copy[i] = ItemCodec.isAir(it) ? null : it.clone();
        }
        return copy;
    }

    private static boolean sameContents(ItemStack[] a, ItemStack[] b) {
        for (int i = 0; i < VaultSlot.SIZE; i++) {
            boolean airA = ItemCodec.isAir(a[i]);
            boolean airB = ItemCodec.isAir(b[i]);
            if (airA != airB || (!airA && !a[i].equals(b[i]))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Icerik degistiyse kopyasini kayda gonderir. Degismediyse hicbir sey yapmaz (kopya, kodlama, IO yok).
     *
     * @return icerik son kayittan bu yana degismis mi
     */
    private boolean persist(PlayerVaults pv, VaultSlot slot, ItemStack[] live) {
        if (slot.corrupt) {
            return false;
        }
        boolean changed = !sameContents(live, slot.contents());
        if (!changed && !slot.saveFailed) {
            return false;
        }
        if (changed) {
            slot.setContents(cloneContents(live));
        }
        pv.pendingWrites++;
        SaveTask task = new SaveTask(pv, slot, ++slot.writeSeq, cloneContents(slot.contents()));
        io.execute(task);
        return changed;
    }

    private final class SaveTask implements Runnable {
        private final PlayerVaults pv;
        private final VaultSlot slot;
        private final int number;
        private final int seq;
        private final ItemStack[] items;
        private final long time = System.currentTimeMillis();

        SaveTask(PlayerVaults pv, VaultSlot slot, int seq, ItemStack[] items) {
            this.pv = pv;
            this.slot = slot;
            this.number = slot.number;
            this.seq = seq;
            this.items = items;
        }

        @Override
        public void run() {
            boolean ok = false;
            try {
                byte[] data = codec.encode(items);
                ok = write(data);
            } catch (Throwable t) {
                plugin.getLogger().log(Level.SEVERE, "Depo kodlanamadi: " + pv.owner + " depo #" + number, t);
            }
            final boolean saved = ok;
            sync(() -> {
                pv.pendingWrites--;
                if (slot.writeSeq == seq) {
                    slot.saveFailed = !saved;
                }
                if (pv.evictAsap) {
                    tryEvict(pv);
                }
            });
        }

        private boolean write(byte[] data) {
            if (!dbOffline) {
                try {
                    db.saveVault(pv.owner, number, data, time);
                    recovery.clear(pv.owner, number);
                    return true;
                } catch (Exception e) {
                    if (shuttingDown) {
                        dbOffline = true;
                    }
                    plugin.getLogger().log(Level.SEVERE, "Depo veritabanina yazilamadi: "
                            + pv.owner + " depo #" + number, e);
                }
            }
            try {
                recovery.write(pv.owner, number, data, time);
                plugin.getLogger().warning("Depo kurtarma dosyasina yazildi, veritabani gelince islenecek: "
                        + pv.owner + " depo #" + number);
            } catch (IOException e) {
                plugin.getLogger().log(Level.SEVERE, "Kurtarma dosyasi yazilamadi: " + pv.owner + " depo #" + number, e);
            }
            return false;
        }
    }

    /**
     * Depo ile oyuncu envanterini ayni anda diske isler. Aksi halde sunucu cokerse depo yeni,
     * envanter eski kalir (dupe veya kayip). Bir tik beklenir: imlecteki esya envantere donmus olur.
     */
    private void savePlayerFiles(List<Player> players) {
        if (!settings().savePlayerData || players.isEmpty()) {
            return;
        }
        sync(() -> {
            for (Player p : players) {
                if (Bukkit.getPlayer(p.getUniqueId()) == p) {
                    p.saveData();
                }
            }
        });
    }

    private static List<Player> viewersOf(VaultHolder holder) {
        List<Player> list = new ArrayList<>(2);
        for (HumanEntity v : holder.getInventory().getViewers()) {
            if (v instanceof Player) {
                list.add((Player) v);
            }
        }
        return list;
    }

    /** Otomatik kayit: degisen acik depolar ve basarisiz kayitlar. */
    public void autosave() {
        for (PlayerVaults pv : cache.values()) {
            for (VaultSlot slot : pv.vaults.values()) {
                VaultHolder h = slot.holder;
                if (h == null) {
                    if (slot.saveFailed) {
                        persist(pv, slot, slot.contents());
                    }
                } else if (persist(pv, slot, h.getInventory().getContents())) {
                    savePlayerFiles(viewersOf(h));
                }
            }
        }
    }

    // =====================================================================
    //  Acma / kapama
    // =====================================================================

    /** Depolari hazirlar; oyuncu hala uygunsa action'i calistirir. */
    private void whenReady(Player viewer, UUID owner, String ownerName, Consumer<PlayerVaults> action) {
        if (shuttingDown) {
            return;
        }
        if (joinGate.containsKey(owner)) {
            plugin.messages().send(viewer, "yukleniyor");
            return;
        }
        PlayerVaults cached = cache.get(owner);
        if (cached != null && multiServer() && Bukkit.getPlayer(owner) == null && isClean(cached)) {
            cache.remove(owner); // oyuncu baska sunucuda olabilir: guncel veriyi oku
            cached = null;
        }
        if (cached == null || cached.state == PlayerVaults.State.LOADING) {
            plugin.messages().send(viewer, "yukleniyor");
        }
        load(owner, ownerName, pv -> {
            if (shuttingDown || !viewer.isOnline() || viewer.isDead()) {
                return;
            }
            if (pv.state != PlayerVaults.State.READY) {
                plugin.messages().send(viewer, "yukleme-hatasi");
                Sounds.play(viewer, settings(), settings().soundError);
                return;
            }
            if (!viewer.getUniqueId().equals(owner) && !viewer.hasPermission(PERM_ADMIN_VIEW)) {
                plugin.messages().send(viewer, "yetki-yok");
                return;
            }
            pv.pins++;
            try {
                action.accept(pv);
            } finally {
                pv.pins--;
            }
        });
    }

    /** Depo menusunu acar. Baskasinin menusu icin sanaldepo.admin.gor gerekir. */
    public void openMenu(Player viewer, UUID owner, String ownerName) {
        whenReady(viewer, owner, ownerName, pv ->
                plugin.menu().open(viewer, pv, !viewer.getUniqueId().equals(owner)));
    }

    /**
     * Bir depoyu acar. Baskasinin deposu icin sanaldepo.admin.gor gerekir.
     *
     * @param fromMenu kapaninca menuye donulsun
     */
    public void openVault(Player viewer, UUID owner, String ownerName, int number, boolean fromMenu) {
        boolean self = viewer.getUniqueId().equals(owner);
        if ((self && !checkEnvironment(viewer)) || !checkCooldown(viewer, lastVaultOpen)) {
            return;
        }
        whenReady(viewer, owner, ownerName, pv -> showVault(viewer, pv, number, self, fromMenu));
    }

    private void showVault(Player viewer, PlayerVaults pv, int number, boolean self, boolean fromMenu) {
        Settings s = settings();
        String no = String.valueOf(number);
        if (self) {
            int allowed = allowedVaults(viewer);
            if (number > allowed) {
                plugin.messages().send(viewer, "depo-yok", "%no%", no, "%hak%", String.valueOf(allowed));
                Sounds.play(viewer, s, s.soundLocked);
                return;
            }
        }
        VaultSlot slot = pv.getOrCreate(number);
        if (slot.corrupt) {
            plugin.messages().send(viewer, "depo-bozuk", "%no%", no);
            Sounds.play(viewer, s, s.soundError);
            return;
        }

        UUID viewerId = viewer.getUniqueId();
        if (viewing.containsKey(viewerId)) {
            // Baska (veya ayni) bir depo acik: once kapanisi islensin, sonra guncel icerik acilsin
            viewer.closeInventory();
        }

        VaultHolder holder = slot.holder;
        if (holder == null) {
            String name = pv.name == null ? "?" : pv.name;
            String title = Text.format(self ? s.vaultTitle : s.vaultAdminTitle, "%no%", no, "%oyuncu%", name);
            holder = new VaultHolder(pv.owner, number, VaultSlot.SIZE, title);
            holder.getInventory().setContents(cloneContents(slot.contents()));
            // Karsilastirma tabani: envanterin kendi esya bicimi (degisiklik kontrolu birebir olsun)
            slot.setContents(cloneContents(holder.getInventory().getContents()));
            slot.holder = holder;
        }

        String readOnlyReason = null;
        if (!self) {
            if (!viewer.hasPermission(PERM_ADMIN_EDIT)) {
                readOnlyReason = "salt-okunur";
            } else if (inBlockedMode(viewer)) {
                readOnlyReason = "salt-okunur-mod";
            } else if (multiServer() && Bukkit.getPlayer(pv.owner) == null) {
                readOnlyReason = "salt-okunur-sunucu";
            }
        }
        holder.setReadOnly(viewerId, readOnlyReason != null);
        pv.touch();

        viewer.openInventory(holder.getInventory());

        if (!holder.getInventory().getViewers().contains(viewer)) {
            // Acilis baska bir eklenti tarafindan iptal edildi
            holder.setReadOnly(viewerId, false);
            if (holder.getInventory().getViewers().isEmpty()) {
                slot.holder = null;
            }
            return;
        }
        viewing.put(viewerId, holder);
        if (fromMenu) {
            menuReturn.put(viewerId, new ReturnInfo(pv.owner, pv.name, holder));
        } else {
            menuReturn.remove(viewerId);
        }
        Sounds.play(viewer, s, s.soundVaultOpen);
        if (readOnlyReason != null) {
            plugin.messages().send(viewer, readOnlyReason);
        }
        if (!self && s.logAdminAccess) {
            plugin.getLogger().info(viewer.getName() + " -> " + pv.name + " (" + pv.owner + ") adli oyuncunun #"
                    + number + " deposunu acti [" + (readOnlyReason != null ? "salt okunur" : "duzenleme") + "]");
        }
    }

    /** Envanter hala onbellekteki canli envanter mi? Degilse tiklamalar iptal edilir. */
    public boolean isLive(VaultHolder holder) {
        PlayerVaults pv = cache.get(holder.getOwner());
        VaultSlot slot = pv == null ? null : pv.vaults.get(holder.getNumber());
        return slot != null && slot.holder == holder;
    }

    /**
     * Imlecteki esyayi envantere koyar. Oyun bunu 1.16'da her kapanista, sonraki surumlerde baglanti
     * koptugunda yere atar; baskasi alabilir veya silinir. Sigmayan kismi yine oyun yere atar.
     */
    private static void returnCursor(Player p) {
        ItemStack cursor = p.getItemOnCursor();
        // Olen oyuncunun envanteri az sonra temizlenir: esyayi oyunun yere atmasina birak
        if (cursor.getType().isAir() || p.isDead()) {
            return;
        }
        p.setItemOnCursor(null);
        for (ItemStack rest : p.getInventory().addItem(cursor.clone()).values()) {
            p.setItemOnCursor(rest);
        }
    }

    /** Bir izleyici depoyu kapatti. Son izleyiciyse canli envanter birakilir. */
    public void handleClose(Player player, VaultHolder holder) {
        UUID id = player.getUniqueId();
        returnCursor(player);
        viewing.remove(id, holder);
        holder.setReadOnly(id, false);
        PlayerVaults pv = cache.get(holder.getOwner());
        VaultSlot slot = pv == null ? null : pv.vaults.get(holder.getNumber());
        if (slot == null || slot.holder != holder) {
            return;
        }
        List<Player> affected = viewersOf(holder);
        boolean othersViewing = false;
        boolean listed = false;
        for (Player v : affected) {
            if (v.getUniqueId().equals(id)) {
                listed = true;
            } else {
                othersViewing = true;
            }
        }
        if (!listed) {
            affected.add(player);
        }
        if (persist(pv, slot, holder.getInventory().getContents())) {
            savePlayerFiles(affected);
        }
        if (!othersViewing) {
            slot.holder = null;
        }
        pv.touch();
        if (pv.evictAsap) {
            tryEvict(pv);
        }
    }

    /**
     * Menuden acilan depo kapaninca bir tik sonra menuye doner (araya baska ekran girmediyse).
     *
     * @param byPlayer depoyu oyuncu kendisi kapatti (baska eklenti kapattiysa menu acilmaz)
     */
    public void returnToMenu(Player p, VaultHolder holder, boolean byPlayer) {
        UUID id = p.getUniqueId();
        ReturnInfo ri = menuReturn.get(id);
        if (ri == null || ri.holder != holder) {
            return;
        }
        menuReturn.remove(id);
        if (!byPlayer || !settings().returnToMenu) {
            return;
        }
        pendingReturn.put(id, ri);
        sync(() -> {
            if (pendingReturn.remove(id, ri) && p.isOnline() && !p.isDead()
                    && !(ri.owner.equals(id) && inBlockedWorld(p))) {
                openMenu(p, ri.owner, ri.name);
            }
        });
    }

    /** Oyuncuya baska bir ekran acildi: bekleyen menuye donusu iptal et. */
    public void onInventoryOpen(Player p) {
        pendingReturn.remove(p.getUniqueId());
    }

    /** Kendi deposu acikken engelli bir dunyaya gecen oyuncunun deposunu kapatir. */
    public void handleWorldChange(Player p) {
        VaultHolder h = viewing.get(p.getUniqueId());
        if (h != null && h.getOwner().equals(p.getUniqueId()) && inBlockedWorld(p)) {
            p.closeInventory();
            plugin.messages().send(p, "dunya-engelli");
        }
    }

    // =====================================================================
    //  Giris / cikis
    // =====================================================================

    public void handleJoin(Player p) {
        UUID id = p.getUniqueId();
        String name = p.getName();
        PlayerVaults pv = cache.get(id);
        if (pv != null) {
            pv.evictAsap = false;
        }
        io.execute(() -> {
            try {
                db.savePlayer(id, name);
            } catch (Throwable t) {
                plugin.getLogger().log(Level.WARNING, "Oyuncu kaydi guncellenemedi: " + name, t);
            }
        });
        if (!multiServer()) {
            load(id, name, null);
            return;
        }
        // Onceki sunucunun kaydi bitene kadar kimse bu oyuncunun depolarini acamaz
        joinGate.put(id, p);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!joinGate.remove(id, p)) {
                return;
            }
            PlayerVaults old = cache.get(id);
            if (old != null) {
                for (VaultSlot slot : old.vaults.values()) {
                    if (slot.holder != null) {
                        for (Player v : viewersOf(slot.holder)) {
                            v.closeInventory();
                        }
                    }
                }
                if (isClean(old)) {
                    cache.remove(id);
                }
            }
            load(id, name, null);
        }, settings().loadDelayTicks);
    }

    public void handleQuit(Player p) {
        UUID id = p.getUniqueId();
        // Sunucu cikista envanteri kapatir; yine de acik kalmissa burada islenir
        VaultHolder open = viewing.get(id);
        if (open != null) {
            handleClose(p, open);
        }
        menuReturn.remove(id);
        pendingReturn.remove(id);
        lastVaultOpen.remove(id);
        lastMenuOpen.remove(id);
        joinGate.remove(id);
        PlayerVaults own = cache.get(id);
        if (own != null) {
            own.evictAsap = true;
            sync(() -> tryEvict(own));
        }
    }

    /** Oyuncu adini uuid'ye cevirir (once cevrimici, sonra veritabani). Bulunamazsa null verir. */
    public void resolvePlayer(String name, Consumer<Database.PlayerRecord> callback) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            callback.accept(new Database.PlayerRecord(online.getUniqueId(), online.getName()));
            return;
        }
        if (name.length() > 32 || shuttingDown) {
            callback.accept(null);
            return;
        }
        io.execute(() -> {
            Database.PlayerRecord rec = null;
            try {
                rec = db.findPlayer(name);
            } catch (Throwable t) {
                plugin.getLogger().log(Level.WARNING, "Oyuncu aranamadi: " + name, t);
            }
            final Database.PlayerRecord fRec = rec;
            sync(() -> callback.accept(fRec));
        });
    }

    // =====================================================================
    //  Kapanis
    // =====================================================================

    /** Sunucu kapanisi / eklenti devre disi: her seyi kaydet ve bitmesini bekle. */
    public void shutdown() {
        shuttingDown = true;
        int open = 0;
        for (PlayerVaults pv : cache.values()) {
            for (VaultSlot slot : pv.vaults.values()) {
                VaultHolder h = slot.holder;
                if (h == null) {
                    if (slot.saveFailed) {
                        persist(pv, slot, slot.contents());
                    }
                    continue;
                }
                open++;
                boolean changed = persist(pv, slot, h.getInventory().getContents());
                slot.holder = null; // once kopar, sonra kapat
                for (Player v : viewersOf(h)) {
                    try {
                        returnCursor(v);
                        v.closeInventory();
                        if (changed && settings().savePlayerData) {
                            v.saveData();
                        }
                    } catch (Throwable t) {
                        plugin.getLogger().log(Level.WARNING, "Depo ekrani kapatilamadi: " + v.getName(), t);
                    }
                }
            }
        }
        io.shutdown();
        try {
            if (!io.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)) {
                // Veritabani yanit vermiyor: kalan kayitlari kurtarma dosyalarina yaz
                dbOffline = true;
                List<Runnable> rest = io.shutdownNow();
                io.awaitTermination(10, TimeUnit.SECONDS);
                for (Runnable r : rest) {
                    if (r instanceof SaveTask) {
                        r.run();
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (open > 0) {
            plugin.getLogger().info(open + " acik depo kapatildi ve kaydedildi.");
        }
        cache.clear();
        viewing.clear();
    }
}
