package org.jestron.sanaldepo.config;

import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jestron.sanaldepo.SanalDepo;
import org.jestron.sanaldepo.util.Text;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * mesajlar.yml yoneticisi. Eksik anahtarlar jar icindeki varsayilanlardan okunur;
 * bos birakilan mesaj ("") gonderilmez.
 */
public final class Messages {

    private static final String FILE = "mesajlar.yml";

    private final SanalDepo plugin;
    private YamlConfiguration config;
    private String prefix;

    public Messages(SanalDepo plugin) throws IOException {
        this.plugin = plugin;
        reload();
    }

    public void reload() throws IOException {
        File file = new File(plugin.getDataFolder(), FILE);
        if (!file.exists()) {
            plugin.saveResource(FILE, false);
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        try (InputStream in = plugin.getResource(FILE)) {
            if (in == null) {
                throw new IOException("Jar icinde " + FILE + " yok");
            }
            cfg.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
        this.config = cfg;
        this.prefix = raw("onek");
    }

    private String raw(String key) {
        String s = config.getString(key);
        return s == null ? "" : s;
    }

    public String get(String key, String... placeholders) {
        return Text.format(raw(key), placeholders);
    }

    public void send(CommandSender to, String key, String... placeholders) {
        String msg = raw(key);
        if (!msg.isEmpty()) {
            to.sendMessage(Text.format(prefix + msg, placeholders));
        }
    }

    public void sendList(CommandSender to, String key) {
        for (String line : config.getStringList(key)) {
            to.sendMessage(Text.color(line));
        }
    }
}
