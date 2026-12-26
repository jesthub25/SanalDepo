package org.jestron.sanaldepo.storage;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Veritabanina yazilamayan depolar icin diskteki guvenlik agi (plugins/SanalDepo/kurtarma).
 * Yazma basarisiz olunca dosya olusur, sonraki basarili kayitta silinir. Sunucu bu arada
 * kapanir veya cokerse dosyalar bir sonraki acilista veritabanina geri islenir.
 */
public final class RecoveryStore {

    private static final String SUFFIX = ".depo";
    private static final int MAX_BYTES = 256 * 1024 * 1024;

    private final File folder;
    private final Logger log;
    private final Set<String> present = new HashSet<>();

    public RecoveryStore(File dataFolder, Logger log) {
        this.folder = new File(dataFolder, "kurtarma");
        this.log = log;
    }

    private static String key(UUID owner, int vault) {
        return owner + "_" + vault;
    }

    /** @param data null = depo bos (satir silinmeli) */
    public synchronized void write(UUID owner, int vault, byte[] data, long time) throws IOException {
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("Klasor olusturulamadi: " + folder);
        }
        String key = key(owner, vault);
        File tmp = new File(folder, key + ".tmp");
        // FileOutputStream: is parcacigi kesilmis (interrupt) olsa da yazabilir
        try (FileOutputStream fos = new FileOutputStream(tmp);
             DataOutputStream out = new DataOutputStream(fos)) {
            out.writeLong(time);
            out.writeInt(data == null ? -1 : data.length);
            if (data != null) {
                out.write(data);
            }
            out.flush();
            fos.getFD().sync();
        }
        Files.move(tmp.toPath(), new File(folder, key + SUFFIX).toPath(), StandardCopyOption.REPLACE_EXISTING);
        present.add(key);
    }

    public synchronized void clear(UUID owner, int vault) throws IOException {
        String key = key(owner, vault);
        if (present.remove(key)) {
            Files.deleteIfExists(new File(folder, key + SUFFIX).toPath());
        }
    }

    /** Acilista bekleyen kayitlari veritabanina isler. */
    public synchronized void importAll(Database db) throws Exception {
        File[] files = folder.listFiles((dir, name) -> name.endsWith(SUFFIX));
        if (files == null || files.length == 0) {
            return;
        }
        int imported = 0;
        for (File file : files) {
            String base = file.getName().substring(0, file.getName().length() - SUFFIX.length());
            UUID owner;
            int vault;
            long time;
            byte[] data = null;
            try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
                int sep = base.lastIndexOf('_');
                owner = UUID.fromString(base.substring(0, sep));
                vault = Integer.parseInt(base.substring(sep + 1));
                time = in.readLong();
                int len = in.readInt();
                if (len > MAX_BYTES) {
                    throw new IOException("Gecersiz boyut: " + len);
                }
                if (len >= 0) {
                    data = new byte[len];
                    in.readFully(data);
                }
            } catch (IOException | RuntimeException e) {
                log.severe("Kurtarma dosyasi okunamadi, atlandi: " + file.getName() + " (" + e + ")");
                continue;
            }
            if (db.updatedAt(owner, vault) > time) {
                // Veritabaninda daha yeni kayit var: ezme, dosyayi kenara ayir
                Files.move(file.toPath(), new File(folder, base + ".eski").toPath(), StandardCopyOption.REPLACE_EXISTING);
                log.warning("Kurtarma dosyasi veritabanindan eski, islenmedi: " + file.getName());
                continue;
            }
            db.saveVault(owner, vault, data, time);
            Files.deleteIfExists(file.toPath());
            imported++;
        }
        if (imported > 0) {
            log.info(imported + " depo kurtarma dosyasindan veritabanina geri islendi.");
        }
    }
}
