package org.jestron.sanaldepo.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jestron.sanaldepo.SanalDepo;
import org.jestron.sanaldepo.config.Messages;
import org.jestron.sanaldepo.gui.MenuLayout;
import org.jestron.sanaldepo.vault.VaultManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * /depo                    -> depo menusu
 * /depo <numara>           -> depoyu direkt ac
 * /depo <oyuncu>           -> (yonetici) oyuncunun depo menusu
 * /depo <oyuncu> <numara>  -> (yonetici) oyuncunun deposu
 * /depo yenile             -> config + mesajlar
 * /depo yardim             -> yardim
 */
public final class DepoCommand implements CommandExecutor, TabCompleter {

    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    private final SanalDepo plugin;

    public DepoCommand(SanalDepo plugin) {
        this.plugin = plugin;
    }

    /** @return 1..max arasinda ise numara, degilse 0 */
    private static int vaultNumber(String s, int max) {
        if (s.length() > 4 || !DIGITS.matcher(s).matches()) {
            return 0;
        }
        int n = Integer.parseInt(s);
        return n <= max ? n : 0;
    }

    private static boolean isHelp(String low) {
        return low.equals("yardim") || low.equals("yard\u0131m") || low.equals("help") || low.equals("?");
    }

    private static boolean isReload(String low) {
        return low.equals("yenile") || low.equals("reload");
    }

    private void help(CommandSender sender) {
        Messages m = plugin.messages();
        m.sendList(sender, "yardim");
        if (sender.hasPermission(VaultManager.PERM_ADMIN_VIEW)) {
            m.sendList(sender, "yardim-admin");
        }
        if (sender.hasPermission(VaultManager.PERM_RELOAD)) {
            m.sendList(sender, "yardim-yenile");
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Messages m = plugin.messages();
        String first = args.length == 0 ? "" : args[0];
        String low = first.toLowerCase(Locale.ROOT);

        if (args.length == 1 && isHelp(low)) {
            help(sender);
            return true;
        }
        if (args.length == 1 && isReload(low)) {
            if (!sender.hasPermission(VaultManager.PERM_RELOAD)) {
                m.send(sender, "yetki-yok");
            } else {
                m.send(sender, plugin.reloadAll() ? "yenilendi" : "yenileme-hatasi");
            }
            return true;
        }
        if (!(sender instanceof Player)) {
            m.send(sender, "sadece-oyuncu");
            help(sender);
            return true;
        }
        Player p = (Player) sender;
        boolean admin = p.hasPermission(VaultManager.PERM_ADMIN_VIEW);

        if (args.length == 0) {
            openOwnMenu(p);
        } else if (DIGITS.matcher(first).matches() && (args.length == 1 || !admin)) {
            openOwnVault(p, first);
        } else if (admin) {
            openOther(p, first, args.length >= 2 ? args[1] : null);
        } else {
            help(p);
        }
        return true;
    }

    private void openOwnMenu(Player p) {
        VaultManager vm = plugin.vaults();
        if (!p.hasPermission(VaultManager.PERM_USE)) {
            plugin.messages().send(p, "yetki-yok");
        } else if (vm.checkEnvironment(p) && vm.checkMenuCooldown(p)) {
            vm.openMenu(p, p.getUniqueId(), p.getName());
        }
    }

    private void openOwnVault(Player p, String raw) {
        int max = plugin.settings().maxVaults;
        int number = vaultNumber(raw, max);
        if (!p.hasPermission(VaultManager.PERM_USE)) {
            plugin.messages().send(p, "yetki-yok");
        } else if (number == 0) {
            plugin.messages().send(p, "gecersiz-numara", "%maks%", String.valueOf(max));
        } else {
            plugin.vaults().openVault(p, p.getUniqueId(), p.getName(), number, false);
        }
    }

    private void openOther(Player admin, String name, String rawNumber) {
        int number = 0;
        if (rawNumber != null) {
            number = vaultNumber(rawNumber, MenuLayout.HARD_CAP);
            if (number == 0) {
                plugin.messages().send(admin, "gecersiz-numara", "%maks%", String.valueOf(MenuLayout.HARD_CAP));
                return;
            }
        }
        final int vault = number;
        VaultManager vm = plugin.vaults();
        vm.resolvePlayer(name, rec -> {
            if (!admin.isOnline()) {
                return;
            }
            if (rec == null) {
                plugin.messages().send(admin, "oyuncu-bulunamadi", "%oyuncu%", name);
            } else if (rec.uuid.equals(admin.getUniqueId())) {
                // Kendi adi: normal kurallar gecerli (OP olsa bile hak siniri)
                if (rawNumber == null) {
                    openOwnMenu(admin);
                } else {
                    openOwnVault(admin, rawNumber);
                }
            } else if (rawNumber == null) {
                vm.openMenu(admin, rec.uuid, rec.name);
            } else {
                vm.openVault(admin, rec.uuid, rec.name, vault, false);
            }
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        boolean admin = sender.hasPermission(VaultManager.PERM_ADMIN_VIEW);
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            if (sender instanceof Player) {
                addNumbers(options, plugin.vaults().allowedVaults((Player) sender));
            }
            options.add("yardim");
            if (sender.hasPermission(VaultManager.PERM_RELOAD)) {
                options.add("yenile");
            }
            if (admin) {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    options.add(online.getName());
                }
            }
        } else if (args.length == 2 && admin && Bukkit.getPlayerExact(args[0]) != null
                || args.length == 2 && admin && !DIGITS.matcher(args[0]).matches()
                && !isHelp(args[0].toLowerCase(Locale.ROOT)) && !isReload(args[0].toLowerCase(Locale.ROOT))) {
            addNumbers(options, plugin.settings().maxVaults);
        } else {
            return Collections.emptyList();
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        options.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(prefix));
        return options;
    }

    private static void addNumbers(List<String> options, int max) {
        for (int i = 1; i <= max; i++) {
            options.add(String.valueOf(i));
        }
    }
}
