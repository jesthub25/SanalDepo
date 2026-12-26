package org.jestron.sanaldepo.vault;

import org.bukkit.inventory.ItemStack;
import org.jestron.sanaldepo.gui.VaultHolder;
import org.jestron.sanaldepo.storage.ItemCodec;

/**
 * Tek bir deponun bellekteki durumu. Yalnizca ana is parcacigindan erisilir.
 */
public final class VaultSlot {

    public static final int SIZE = 54;

    final int number;

    /**
     * Kayda en son gonderilen icerik. Depo kapaliyken gercek icerik budur; aciksa asil kaynak
     * {@link #holder} envanteridir ve bu dizi "degisti mi" karsilastirmasinda kullanilir.
     */
    private ItemStack[] contents;
    private int used;

    /** Veri cozulemedi: acilmaz ve ASLA uzerine yazilmaz (veri kaybi korumasi). */
    final boolean corrupt;

    /** Son kayit basarisiz oldu, bir sonraki otomatik kayitta tekrar denenir. */
    boolean saveFailed;

    /** Sirali yazma numarasi (eski bir yazmanin sonucu yenisinin durumunu ezmesin). */
    int writeSeq;

    /** Acik canli envanter (yoksa null). Ayni depoyu acan herkes AYNI envanteri gorur. */
    VaultHolder holder;

    VaultSlot(int number, ItemStack[] contents, boolean corrupt) {
        this.number = number;
        this.corrupt = corrupt;
        setContents(contents);
    }

    ItemStack[] contents() {
        return contents;
    }

    void setContents(ItemStack[] items) {
        this.contents = items;
        this.used = ItemCodec.countUsed(items);
    }

    public boolean isCorrupt() {
        return corrupt;
    }

    public int usedSlots() {
        return holder != null ? ItemCodec.countUsed(holder.getInventory().getContents()) : used;
    }
}
