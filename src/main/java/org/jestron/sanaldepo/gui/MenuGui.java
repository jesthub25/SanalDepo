package org.jestron.sanaldepo.gui;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jestron.sanaldepo.SanalDepo;
import org.jestron.sanaldepo.config.Settings;
import org.jestron.sanaldepo.util.Sounds;
import org.jestron.sanaldepo.util.Text;
import org.jestron.sanaldepo.vault.PlayerVaults;
import org.jestron.sanaldepo.vault.VaultManager;
import org.jestron.sanaldepo.vault.VaultSlot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 54 slotluk depo secim menusu.
 */
public final class MenuGui {

    private static final int BAR_LENGTH = 10;

    private final SanalDepo plugin;
    private final Map<UUID, MenuHolder> openMenus = new HashMap<>();
    private final Set<UUID> pendingOpen = new HashSet<>();

    public MenuGui(SanalDepo plugin) {
        this.plugin = plugin;
    }

    public void open(Player viewer, PlayerVaults pv, boolean admin) {
        Settings s = plugin.settings();
        VaultManager vm = plugin.vaults();
        UUID owner = pv.getOwner();
        String name = pv.getName() == null ? "?" : pv.getName();
        Player target = Bukkit.getPlayer(owner);

        // Cevrimdisi oyuncunun yetkileri okunamaz: hak bilinmiyor (-1)
        int allowed = target == null ? -1 : vm.allowedVaults(target);
        int shown = s.maxVaults;
        if (admin) {
            shown = Math.min(MenuLayout.HARD_CAP, Math.max(shown, pv.highestStored()));
        } else {
            if (allowed <= 0) {
                plugin.messages().send(viewer, "hic-depo-yok");
                Sounds.play(viewer, s, s.soundError);
                return;
            }
            if (!s.showLocked) {
                shown = allowed;
            }
        }
        String allowedText = allowed < 0 ? plugin.messages().get("bilinmiyor") : String.valueOf(allowed);
        String max = String.valueOf(s.maxVaults);

        MenuHolder holder = new MenuHolder(owner, name, admin);
        Inventory inv = Bukkit.createInventory(holder, MenuLayout.SIZE, Text.format(admin ? s.menuAdminTitle : s.menuTitle,
                "%oyuncu%", name, "%hak%", allowedText, "%maks%", max));
        holder.setInventory(inv);

        ItemStack[] items = s.menuBackground();
        for (int number = 1; number <= shown; number++) {
            int slot = MenuLayout.INNER_SLOTS[number - 1];
            boolean overLimit = allowed >= 0 && number > allowed;
            items[slot] = icon(s, pv.get(number), number, name, !admin && overLimit, admin && overLimit);
            holder.map(slot, number);
        }
        if (s.infoEnabled) {
            items[s.infoSlot] = s.info.build(1, owner, admin ? s.infoAdminLore : null,
                    "%oyuncu%", name,
                    "%uuid%", owner.toString(),
                    "%durum%", plugin.messages().get(target != null ? "cevrimici" : "cevrimdisi"),
                    "%hak%", allowedText,
                    "%maks%", max,
                    "%kayitli%", String.valueOf(pv.storedCount()),
                    "%toplam%", String.valueOf(pv.totalUsedSlots()));
        }
        inv.setContents(items);

        viewer.openInventory(inv);
        if (inv.getViewers().contains(viewer)) {
            openMenus.put(viewer.getUniqueId(), holder);
            Sounds.play(viewer, s, s.soundMenuOpen);
        }
    }

    private ItemStack icon(Settings s, VaultSlot vault, int number, String owner, boolean locked, boolean overLimit) {
        int used = vault == null ? 0 : vault.usedSlots();
        boolean corrupt = vault != null && vault.isCorrupt();
        List<String> lore = null;
        if (corrupt || overLimit) {
            lore = new ArrayList<>(s.unlockedVault.getLore());
            lore.add("");
            if (corrupt) {
                lore.add(plugin.messages().get("menu-bozuk"));
            }
            if (overLimit) {
                lore.add(plugin.messages().get("menu-hak-disi"));
            }
        }
        return (locked ? s.lockedVault : s.unlockedVault).build(s.numberAsAmount ? number : 1, null, locked ? null : lore,
                "%no%", String.valueOf(number),
                "%dolu%", String.valueOf(used),
                "%bos%", String.valueOf(VaultSlot.SIZE - used),
                "%boyut%", String.valueOf(VaultSlot.SIZE),
                "%yuzde%", String.valueOf(Math.round(used * 100.0F / VaultSlot.SIZE)),
                "%bar%", bar(used),
                "%oyuncu%", owner);
    }

    private static String bar(int used) {
        int filled = used == 0 ? 0 : Math.max(1, Math.round(used * (float) BAR_LENGTH / VaultSlot.SIZE));
        double ratio = used / (double) VaultSlot.SIZE;
        StringBuilder sb = new StringBuilder(ratio < 0.5D ? "&a" : ratio < 0.85D ? "&e" : "&c");
        for (int i = 0; i < BAR_LENGTH; i++) {
            if (i == filled) {
                sb.append("&7");
            }
            sb.append('\u25A0');
        }
        return sb.toString();
    }

    /** Menu tiklamasi (olay zaten iptal edilmis durumda). */
    public void handleClick(Player p, MenuHolder holder, int rawSlot) {
        int number = holder.vaultAt(rawSlot);
        UUID id = p.getUniqueId();
        if (number <= 0 || pendingOpen.contains(id)) {
            return;
        }
        VaultManager vm = plugin.vaults();
        if (!holder.isAdmin() && number > vm.allowedVaults(p)) {
            plugin.messages().send(p, "depo-kilitli");
            Sounds.play(p, plugin.settings(), plugin.settings().soundLocked);
            return;
        }
        pendingOpen.add(id);
        // Tiklama olayinin icinden baska envanter acmak guvenli degil: bir tik sonra ac
        Bukkit.getScheduler().runTask(plugin, () -> {
            pendingOpen.remove(id);
            // Bu arada menu kapandiysa veya baska ekran acildiysa acma
            if (openMenus.get(id) == holder) {
                vm.openVault(p, holder.getOwner(), holder.getOwnerName(), number, true);
            }
        });
    }

    public void onClose(Player p, MenuHolder holder) {
        openMenus.remove(p.getUniqueId(), holder);
    }

    public void onQuit(Player p) {
        openMenus.remove(p.getUniqueId());
        pendingOpen.remove(p.getUniqueId());
    }

    /** Eklenti kapanirken acik menuleri kapatir (korumasiz kalan menuden simge alinmasin). */
    public void closeAll() {
        for (UUID id : new ArrayList<>(openMenus.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.closeInventory();
            }
        }
        openMenus.clear();
        pendingOpen.clear();
    }
}
