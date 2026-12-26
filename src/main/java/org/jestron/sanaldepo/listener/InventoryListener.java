package org.jestron.sanaldepo.listener;

import org.bukkit.Bukkit;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryInteractEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jestron.sanaldepo.SanalDepo;
import org.jestron.sanaldepo.gui.MenuHolder;
import org.jestron.sanaldepo.gui.VaultHolder;
import org.jestron.sanaldepo.util.Blacklist;
import org.jestron.sanaldepo.util.Sounds;
import org.jestron.sanaldepo.vault.VaultManager;

import java.lang.reflect.Method;

/**
 * Menu ve depo envanterlerinin tum tiklama / surukleme / kapama olaylari.
 * Not: 1.21'de sinif iken arayuze donusen InventoryView'a dokunulmaz (getView() kullanilmaz).
 */
public final class InventoryListener implements Listener {

    /** Paper: InventoryCloseEvent#getReason (Spigot'ta yok). */
    private static final Method CLOSE_REASON = findCloseReason();

    private final SanalDepo plugin;

    public InventoryListener(SanalDepo plugin) {
        this.plugin = plugin;
    }

    private static Method findCloseReason() {
        try {
            return InventoryCloseEvent.class.getMethod("getReason");
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    /**
     * Eklentinin envanterlerinin sahibini verir, digerleri icin null.
     * Gercek sandik/firinlarda getHolder() her tiklamada blogun tam kopyasini cikarir; konumu olan
     * envanterler bu yuzden getHolder() cagrilmadan elenir.
     */
    private static InventoryHolder ownHolder(Inventory inv) {
        return inv.getLocation() != null ? null : inv.getHolder();
    }

    private static void deny(InventoryInteractEvent e) {
        e.setCancelled(true);
        e.setResult(Event.Result.DENY);
    }

    /** @return bu envanterde esya oynatmaya izin yoksa true (olay iptal edilmistir) */
    private boolean denyVault(InventoryInteractEvent e, VaultHolder vault) {
        HumanEntity who = e.getWhoClicked();
        if (!plugin.vaults().isLive(vault)) {
            deny(e);
            Bukkit.getScheduler().runTask(plugin, who::closeInventory);
            return true;
        }
        if (vault.isReadOnly(who.getUniqueId())) {
            deny(e);
            return true;
        }
        return false;
    }

    private void denyBlacklisted(InventoryInteractEvent e) {
        deny(e);
        Player p = (Player) e.getWhoClicked();
        plugin.messages().send(p, "yasakli-esya");
        Sounds.play(p, plugin.settings(), plugin.settings().soundError);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getInventory();
        InventoryHolder h = ownHolder(top);
        if (h instanceof MenuHolder) {
            deny(e);
            plugin.menu().handleClick((Player) e.getWhoClicked(), (MenuHolder) h, e.getRawSlot());
        } else if (h instanceof VaultHolder && !denyVault(e, (VaultHolder) h) && insertsBlacklisted(e, top)) {
            denyBlacklisted(e);
        }
    }

    private boolean insertsBlacklisted(InventoryClickEvent e, Inventory top) {
        Blacklist bl = plugin.settings().blacklist;
        HumanEntity p = e.getWhoClicked();
        int raw = e.getRawSlot();
        if (bl.isEmpty() || raw < 0 || p.hasPermission(VaultManager.PERM_BYPASS_BLACKLIST)) {
            return false;
        }
        if (raw >= top.getSize()) {
            // alt envanterden shift ile depoya aktarma
            return e.isShiftClick() && bl.blocks(e.getCurrentItem());
        }
        if (e.getClick() == ClickType.NUMBER_KEY) {
            return e.getHotbarButton() >= 0 && bl.blocks(p.getInventory().getItem(e.getHotbarButton()));
        }
        if (e.getClick() == ClickType.SWAP_OFFHAND) {
            return bl.blocks(p.getInventory().getItemInOffHand());
        }
        return bl.blocks(e.getCursor());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent e) {
        Inventory top = e.getInventory();
        InventoryHolder h = ownHolder(top);
        if (h instanceof MenuHolder) {
            deny(e);
            return;
        }
        if (!(h instanceof VaultHolder) || denyVault(e, (VaultHolder) h)) {
            return;
        }
        Blacklist bl = plugin.settings().blacklist;
        if (bl.isEmpty() || e.getWhoClicked().hasPermission(VaultManager.PERM_BYPASS_BLACKLIST)
                || !bl.blocks(e.getOldCursor())) {
            return;
        }
        for (int raw : e.getRawSlots()) {
            if (raw < top.getSize()) {
                denyBlacklisted(e);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        InventoryHolder h = ownHolder(e.getInventory());
        if (h instanceof VaultHolder) {
            Player p = (Player) e.getPlayer();
            VaultHolder vault = (VaultHolder) h;
            plugin.vaults().handleClose(p, vault);
            plugin.vaults().returnToMenu(p, vault, closedByPlayer(e));
            Sounds.play(p, plugin.settings(), plugin.settings().soundVaultClose);
        } else if (h instanceof MenuHolder) {
            plugin.menu().onClose((Player) e.getPlayer(), (MenuHolder) h);
        }
    }

    private static boolean closedByPlayer(InventoryCloseEvent e) {
        if (CLOSE_REASON == null) {
            return true;
        }
        try {
            return "PLAYER".equals(String.valueOf(CLOSE_REASON.invoke(e)));
        } catch (ReflectiveOperationException ex) {
            return true;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        plugin.vaults().onInventoryOpen((Player) e.getPlayer());
    }
}
