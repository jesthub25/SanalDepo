package org.jestron.sanaldepo.util;

import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.block.ShulkerBox;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;

/**
 * Yasakli esya listesi. Shulker kutusu ve kese (bundle) iclerine de bakar.
 */
public final class Blacklist {

    private static final int MAX_DEPTH = 4;
    /** BundleMeta#getItems - 1.17+ (1.16.5'te yok). */
    private static final Class<?> BUNDLE_META;
    private static final Method BUNDLE_ITEMS;

    static {
        Class<?> type = null;
        Method items = null;
        try {
            type = Class.forName("org.bukkit.inventory.meta.BundleMeta");
            items = type.getMethod("getItems");
        } catch (ReflectiveOperationException ignored) {
            type = null;
        }
        BUNDLE_META = type;
        BUNDLE_ITEMS = items;
    }

    private final Set<Material> materials;

    public Blacklist(Set<Material> materials) {
        this.materials = materials;
    }

    public boolean isEmpty() {
        return materials.isEmpty();
    }

    public boolean blocks(ItemStack item) {
        return blocks(item, 0);
    }

    private boolean blocks(ItemStack item, int depth) {
        if (item == null || item.getAmount() <= 0) {
            return false;
        }
        if (materials.contains(item.getType())) {
            return true;
        }
        if (depth >= MAX_DEPTH || !item.hasItemMeta()) {
            return false;
        }
        for (ItemStack inner : contentsOf(item.getItemMeta())) {
            if (blocks(inner, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Iterable<ItemStack> contentsOf(ItemMeta meta) {
        if (meta instanceof BlockStateMeta && ((BlockStateMeta) meta).hasBlockState()) {
            BlockState state = ((BlockStateMeta) meta).getBlockState();
            if (state instanceof ShulkerBox) {
                return ((ShulkerBox) state).getInventory();
            }
        } else if (BUNDLE_META != null && BUNDLE_META.isInstance(meta)) {
            try {
                return (Collection<ItemStack>) BUNDLE_ITEMS.invoke(meta);
            } catch (ReflectiveOperationException ignored) {
                // icerik okunamadi
            }
        }
        return Collections.emptyList();
    }
}
