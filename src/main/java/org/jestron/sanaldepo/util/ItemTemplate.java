package org.jestron.sanaldepo.util;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Config'den okunan menu simgesi sablonu.
 */
public final class ItemTemplate {

    private final Material material;
    private final String name;
    private final List<String> lore;

    private ItemTemplate(Material material, String name, List<String> lore) {
        this.material = material;
        this.name = name;
        this.lore = lore;
    }

    /** Eksik anahtarlar jar icindeki varsayilan config'den tamamlanir. */
    public static ItemTemplate read(ConfigurationSection c, String path, Material fallback, Logger log) {
        String raw = c.getString(path + ".malzeme");
        Material mat = raw == null ? fallback : Material.matchMaterial(raw.trim().toUpperCase(Locale.ROOT));
        if (mat == null || !(mat.isItem() || mat.isAir())) {
            log.warning("Gecersiz malzeme '" + raw + "' (" + path + "), kullanilan: " + fallback);
            mat = fallback;
        }
        String name = c.getString(path + ".isim");
        return new ItemTemplate(mat, name == null ? " " : name, c.getStringList(path + ".lore"));
    }

    /** Yer tutucusuz, sabit simge (AIR ise null). */
    public ItemStack build() {
        return build(1, null, lore);
    }

    /**
     * @param skullOwner PLAYER_HEAD ise kafanin sahibi (null olabilir)
     * @param extraLore  sablon lore'unun yerine kullanilacak satirlar (null = sablonunki)
     */
    public ItemStack build(int amount, UUID skullOwner, List<String> extraLore, String... placeholders) {
        if (material.isAir()) {
            return null;
        }
        ItemStack item = new ItemStack(material, Math.max(1, Math.min(amount, material.getMaxStackSize())));
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.setDisplayName(Text.format(name, placeholders));
        List<String> lines = extraLore == null ? lore : extraLore;
        if (!lines.isEmpty()) {
            meta.setLore(Text.format(lines, placeholders));
        }
        meta.addItemFlags(ItemFlag.values());
        if (skullOwner != null && meta instanceof SkullMeta) {
            OfflinePlayer owner = Bukkit.getPlayer(skullOwner);
            ((SkullMeta) meta).setOwningPlayer(owner != null ? owner : Bukkit.getOfflinePlayer(skullOwner));
        }
        item.setItemMeta(meta);
        return item;
    }

    public List<String> getLore() {
        return Collections.unmodifiableList(lore);
    }
}
