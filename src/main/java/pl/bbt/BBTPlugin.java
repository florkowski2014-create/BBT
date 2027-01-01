package pl.bbt;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

public final class BBTPlugin extends JavaPlugin {
    private BotManager bots;
    private Navigator navigator;
    private Brain brain;
    private Gui gui;
    private Extras extras;
    private long tick;

    public BotManager bots() { return bots; }
    public Navigator navigator() { return navigator; }
    public Brain brain() { return brain; }
    public Gui gui() { return gui; }
    public Extras extras() { return extras; }
    public long tickCount() { return tick; }

    @Override public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "schematics/platform.yml").exists()) saveResource("schematics/platform.yml", false);
        bots = new BotManager(this);
        navigator = new Navigator();
        brain = new Brain(this);
        gui = new Gui(this);
        extras = new Extras(this);
        getServer().getPluginManager().registerEvents(new Listeners(this), this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            bots.load(p.getUniqueId());
            bots.of(p.getUniqueId()).forEach(b -> bots.spawn(b, p.getLocation()));
        }
        Bukkit.getScheduler().runTaskTimer(this, () -> brain.tick(++tick), 1, 1);
        long save = Math.max(10, getConfig().getInt("autosave-seconds")) * 20L;
        Bukkit.getScheduler().runTaskTimer(this, bots::saveAll, save, save);
    }

    @Override public void onDisable() {
        if (bots != null) bots.shutdown();
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Tylko dla graczy."); return true; }
        bots.load(p.getUniqueId());
        if (args.length == 0) { gui.main(p); return true; }
        String a1 = args.length > 1 ? args[1] : null;
        String a2 = args.length > 2 ? args[2] : null;
        var s = bots.settings(p.getUniqueId());
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "add" -> gui.add(p);
            case "remove" -> {
                Bot b = byArg(p, a1);
                if (b == null) gui.list(p, "remove"); else bots.remove(p, b);
            }
            case "list" -> gui.list(p, "panel");
            case "follow", "stop", "summon" -> Orders.give(this, p, bots.selected(p.getUniqueId()), args[0].toLowerCase(Locale.ROOT), null);
            case "command" -> {
                if (a1 == null) gui.orders(p);
                else Orders.give(this, p, bots.selected(p.getUniqueId()), a1.toLowerCase(Locale.ROOT), a2);
            }
            case "select" -> {
                s.selected.clear();
                if (a1 != null && !a1.equalsIgnoreCase("all")) {
                    for (String part : a1.split(",")) {
                        Bot b = byArg(p, part);
                        if (b != null) s.selected.add(b.id);
                    }
                    if (s.selected.isEmpty()) { p.sendMessage("§cNie ma takich botów. Wybrano wszystkie."); return true; }
                }
                p.sendMessage("§aWybrane: " + (s.selected.isEmpty() ? "wszystkie" : s.selected));
            }
            case "formation" -> {
                try { gui.setFormation(p, Formation.valueOf(String.valueOf(a1).toUpperCase(Locale.ROOT))); }
                catch (IllegalArgumentException e) { p.sendMessage("§cline, v, circle, square, columns, file"); }
            }
            case "spacing" -> {
                try {
                    double v = Double.parseDouble(String.valueOf(a1));
                    if (v >= 1 && v <= 8) s.spacing = v;
                    p.sendMessage("§aOdstęp: " + s.spacing);
                } catch (NumberFormatException e) { p.sendMessage("§c/bbt spacing <1-8>"); }
            }
            case "nick", "skin" -> {
                Bot b = byArg(p, a1);
                if (b == null || a2 == null) p.sendMessage("§c/bbt " + args[0] + " <id> <wartość>");
                else if (args[0].equalsIgnoreCase("skin")) bots.skin(p, b, a2);
                else gui.rename(p, b, String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
            }
            case "craft" -> {
                Material m = a1 == null ? null : Material.matchMaterial(a1);
                if (m == null || !m.isItem()) { p.sendMessage("§c/bbt craft <przedmiot>"); return true; }
                for (Bot b : bots.selected(p.getUniqueId())) {
                    if (brain.craft(b, m)) { p.sendMessage("§a" + b.nick + " wytworzył " + m); return true; }
                }
                p.sendMessage("§cBrak składników lub stołu rzemieślniczego obok bota.");
            }
            case "ally" -> {
                OfflinePlayer other = a1 == null ? null : Bukkit.getOfflinePlayerIfCached(a1);
                if (other == null) { p.sendMessage("§cNieznany gracz."); return true; }
                if (!s.allies.remove(other.getUniqueId())) s.allies.add(other.getUniqueId());
                p.sendMessage("§aSojusznik " + a1 + ": " + s.allies.contains(other.getUniqueId()));
            }
            case "work" -> Orders.give(this, p, bots.selected(p.getUniqueId()), "work", null);
            case "chest" -> {
                var block = p.getTargetBlockExact(8);
                if (block == null || !(block.getState() instanceof org.bukkit.block.Container)) { p.sendMessage("§cSpójrz na skrzynię."); return true; }
                s.chest = block.getLocation();
                bots.save(p.getUniqueId());
                p.sendMessage("§aBoty będą tu odkładać przedmioty.");
            }
            case "patrol" -> {
                if ("add".equalsIgnoreCase(a1)) { s.patrol.add(p.getLocation().getBlock().getLocation()); p.sendMessage("§aPunkt " + s.patrol.size()); }
                else if ("clear".equalsIgnoreCase(a1)) { s.patrol.clear(); p.sendMessage("§aTrasa wyczyszczona."); }
                else Orders.give(this, p, bots.selected(p.getUniqueId()), "patrol", null);
                bots.save(p.getUniqueId());
            }
            case "role" -> {
                try {
                    Bot.Role role = Bot.Role.valueOf(String.valueOf(a1).toUpperCase(Locale.ROOT));
                    bots.selected(p.getUniqueId()).forEach(b -> b.role = role);
                    bots.save(p.getUniqueId());
                    p.sendMessage("§aRola: " + role);
                } catch (IllegalArgumentException e) { p.sendMessage("§cminer, warrior, farmer, fisher, none"); }
            }
            case "reload" -> {
                if (p.hasPermission("bbt.admin")) { reloadConfig(); p.sendMessage("§aPrzeładowano."); }
            }
            default -> gui.main(p);
        }
        return true;
    }

    private Bot byArg(Player p, String arg) {
        try { return arg == null ? null : bots.get(p.getUniqueId(), Integer.parseInt(arg.trim())); }
        catch (NumberFormatException e) { return null; }
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = switch (args.length) {
            case 1 -> List.of("add", "remove", "list", "follow", "stop", "summon", "select", "formation", "spacing",
                    "command", "nick", "skin", "craft", "ally", "reload", "work", "chest", "patrol", "role");
            case 2 -> switch (args[0].toLowerCase(Locale.ROOT)) {
                case "formation" -> Arrays.stream(Formation.values()).map(f -> f.name().toLowerCase(Locale.ROOT)).toList();
                case "command" -> List.of("attack", "collect", "mine", "wood", "build", "defend", "return", "smelt", "deposit", "tunnel", "farm", "fish", "patrol");
                case "patrol" -> List.of("add", "clear", "start");
                case "role" -> List.of("miner", "warrior", "farmer", "fisher", "none");
                case "select" -> List.of("all");
                default -> List.of();
            };
            case 3 -> switch (args[1].toLowerCase(Locale.ROOT)) {
                case "collect" -> List.of("all", "food", "gear");
                case "mine" -> List.of("diamond", "iron", "gold", "coal");
                case "build" -> {
                    String[] files = new File(getDataFolder(), "schematics").list();
                    yield files == null ? List.<String>of() : Arrays.stream(files)
                            .filter(n -> n.endsWith(".schem") || n.endsWith(".yml"))
                            .map(n -> n.substring(0, n.lastIndexOf('.'))).toList();
                }
                default -> List.of();
            };
            default -> List.of();
        };
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.startsWith(last)).toList();
    }
}
