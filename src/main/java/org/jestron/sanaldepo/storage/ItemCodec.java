package org.jestron.sanaldepo.storage;

import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Depo icerigini sikistirilmis byte dizisine cevirir ve geri okur.
 *
 * Bicim: [1 byte format] + GZIP(veri)
 *   format 1 = Bukkit nesne akisi (her sunucuda okunur)
 *   format 2 = Paper ItemStack#serializeAsBytes (v1.0.0; sadece okunur)
 *   format 3 = format 2 + adet ayri yazilir (64'ten buyuk yiginlar 1.20.5+ surumlerde de kayipsiz)
 *
 * Durumsuzdur ve yalnizca baskasinin dokunmadigi kopyalarla calisir; IO is parcacigindan cagrilir.
 */
public final class ItemCodec {

    private static final byte FORMAT_BUKKIT = 1;
    private static final byte FORMAT_PAPER_V1 = 2;
    private static final byte FORMAT_PAPER = 3;
    private static final int MAX_SLOTS = 54;
    private static final int MAX_ITEM_BYTES = 8 * 1024 * 1024;
    private static final int SAFE_AMOUNT = 64;

    private final MethodHandle serializeAsBytes;
    private final MethodHandle deserializeBytes;
    private final boolean writePaper;

    public ItemCodec(boolean preferPaper) {
        MethodHandle ser = null;
        MethodHandle de = null;
        try {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            ser = lookup.findVirtual(ItemStack.class, "serializeAsBytes", MethodType.methodType(byte[].class));
            de = lookup.findStatic(ItemStack.class, "deserializeBytes", MethodType.methodType(ItemStack.class, byte[].class));
        } catch (ReflectiveOperationException ignored) {
            // Paper degil: Bukkit formati kullanilir
        }
        this.serializeAsBytes = ser;
        this.deserializeBytes = de;
        this.writePaper = preferPaper && ser != null && de != null;
    }

    public boolean isPaperFormat() {
        return writePaper;
    }

    public static boolean isAir(ItemStack it) {
        return it == null || it.getType().isAir() || it.getAmount() <= 0;
    }

    public static int countUsed(ItemStack[] items) {
        int used = 0;
        for (ItemStack it : items) {
            if (!isAir(it)) {
                used++;
            }
        }
        return used;
    }

    /** @return kodlanmis veri; depo tamamen bossa null */
    public byte[] encode(ItemStack[] items) throws IOException {
        if (countUsed(items) == 0) {
            return null;
        }
        if (writePaper) {
            try {
                return encodePaper(items);
            } catch (Throwable paperError) {
                // Paper bir esyayi reddederse kaydi kaybetmek yerine Bukkit formatini dene
                try {
                    return encodeBukkit(items);
                } catch (Throwable bukkitError) {
                    IOException e = new IOException("Depo iki formatla da kodlanamadi", paperError);
                    e.addSuppressed(bukkitError);
                    throw e;
                }
            }
        }
        return encodeBukkit(items);
    }

    private byte[] encodePaper(ItemStack[] items) throws Throwable {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(1024);
        bos.write(FORMAT_PAPER);
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bos))) {
            out.writeInt(items.length);
            for (ItemStack it : items) {
                if (isAir(it)) {
                    out.writeInt(0);
                    continue;
                }
                int amount = it.getAmount();
                ItemStack single = it;
                if (amount > SAFE_AMOUNT) {
                    single = it.clone();
                    single.setAmount(1);
                }
                byte[] data = (byte[]) serializeAsBytes.invoke(single);
                out.writeInt(data.length);
                out.writeInt(amount);
                out.write(data);
            }
        }
        return bos.toByteArray();
    }

    private static byte[] encodeBukkit(ItemStack[] items) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(1024);
        bos.write(FORMAT_BUKKIT);
        try (BukkitObjectOutputStream out = new BukkitObjectOutputStream(new GZIPOutputStream(bos))) {
            out.writeInt(items.length);
            for (ItemStack it : items) {
                out.writeObject(isAir(it) ? null : it);
            }
        }
        return bos.toByteArray();
    }

    public ItemStack[] decode(byte[] data, int size) throws IOException {
        if (data == null || data.length < 2) {
            throw new IOException("Bos veya kisa veri");
        }
        byte format = data[0];
        try (InputStream raw = new GZIPInputStream(new ByteArrayInputStream(data, 1, data.length - 1))) {
            switch (format) {
                case FORMAT_PAPER:
                case FORMAT_PAPER_V1:
                    return decodePaper(raw, size, format == FORMAT_PAPER);
                case FORMAT_BUKKIT:
                    return decodeBukkit(raw, size);
                default:
                    throw new IOException("Bilinmeyen veri formati: " + format);
            }
        }
    }

    private ItemStack[] decodePaper(InputStream raw, int size, boolean hasAmount) throws IOException {
        if (deserializeBytes == null) {
            throw new IOException("Bu depo Paper formatinda kaydedilmis ama bu sunucu Paper degil");
        }
        ItemStack[] result = new ItemStack[size];
        DataInputStream in = new DataInputStream(raw);
        int len = checkLength(in.readInt());
        for (int i = 0; i < len; i++) {
            int n = in.readInt();
            if (n == 0) {
                continue;
            }
            if (n < 0 || n > MAX_ITEM_BYTES) {
                throw new IOException("Gecersiz esya boyutu: " + n);
            }
            int amount = hasAmount ? in.readInt() : 0;
            byte[] buf = new byte[n];
            in.readFully(buf);
            ItemStack it;
            try {
                it = (ItemStack) deserializeBytes.invoke(buf);
            } catch (Throwable t) {
                throw new IOException("Esya cozulemedi (slot " + i + ")", t);
            }
            if (hasAmount && it != null && it.getAmount() != amount) {
                it.setAmount(amount);
            }
            put(result, i, it);
        }
        return result;
    }

    private static ItemStack[] decodeBukkit(InputStream raw, int size) throws IOException {
        ItemStack[] result = new ItemStack[size];
        BukkitObjectInputStream in = new BukkitObjectInputStream(raw);
        int len = checkLength(in.readInt());
        for (int i = 0; i < len; i++) {
            Object o;
            try {
                o = in.readObject();
            } catch (ClassNotFoundException e) {
                throw new IOException("Esya cozulemedi (slot " + i + ")", e);
            }
            if (o != null && !(o instanceof ItemStack)) {
                throw new IOException("Beklenmeyen nesne (slot " + i + "): " + o.getClass().getName());
            }
            put(result, i, (ItemStack) o);
        }
        return result;
    }

    private static int checkLength(int len) throws IOException {
        if (len < 0 || len > MAX_SLOTS) {
            throw new IOException("Gecersiz slot sayisi: " + len);
        }
        return len;
    }

    private static void put(ItemStack[] arr, int index, ItemStack it) throws IOException {
        if (it == null) {
            return;
        }
        if (isAir(it)) {
            // Kayda hic hava yazilmaz: hava cikmasi esyanin bu surumde taninmadigi anlamina gelir.
            // Esyayi sessizce silmek yerine depoyu kilitle.
            throw new IOException("Esya bu surumde taninmiyor (slot " + index + ")");
        }
        if (index >= arr.length) {
            throw new IOException("Kayitli esya depo boyutunun disinda (slot " + index + ")");
        }
        arr[index] = it;
    }
}
