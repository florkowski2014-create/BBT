package pl.bbt;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.*;
import java.util.function.Consumer;

public final class Gui {
    public static final class Menu implements InventoryHolder {
        public final Map<Integer, Consumer<Player>> actions = new HashMap<>();
        private Inventory inv;
        @Override public Inventory getInventory() { return inv; }

        void button(int slot, ItemStack icon, String name, Consumer<Player> action, String... lore) {
            var meta = icon.getItemMeta();
            meta.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
            meta.lore(Arrays.stream(lore).map(l -> (Component) Component.text(l)).toList());
            icon.setItemMeta(meta);
            inv.setItem(slot, icon);
            actions.put(slot, action);
        }

        void button(int slot, Material m, String name, Consumer<Player> action, String... lore) {
            button(slot, new ItemStack(m), name, action, lore);
        }
    }

    private final BBTPlugin plugin;
    /** Gracz -> akcja czekajaca na wpis na czacie. */
    public final Map<UUID, Consumer<String>> prompts = new java.util.concurrent.ConcurrentHashMap<>();

    public Gui(BBTPlugin plugin) { this.plugin = plugin; }

    private Menu create(String title, int size) {
        Menu m = new Menu();
        m.inv = Bukkit.createInventory(m, size, Component.text(title));
        return m;
    }

    private BotManager mgr() { return plugin.bots(); }

    public void main(Player p) {
        Menu m = create("BBT - Bot Battle Team", 27);
        m.button(0, Material.LIME_DYE, "Dodaj bota", x -> { add(x); main(x); });
        m.button(1, Material.RED_DYE, "Usuń bota", x -> list(x, "remove"));
        m.button(2, Material.BOOK, "Moje boty", x -> list(x, "panel"));
        m.button(3, Material.NAME_TAG, "Ustaw nick i skin", x -> list(x, "panel"));
        m.button(4, Material.CHEST, "Ekwipunek bota", x -> list(x, "inv"));
        m.button(5, Material.IRON_CHESTPLATE, "Wyposażenie: załóż najlepsze", x -> {
            mgr().selected(x.getUniqueId()).forEach(b -> { Gear.equipBest(b); mgr().sync(b); });
        });
        m.button(6, Material.ARMOR_STAND, "Formacja", this::formations);
        m.button(7, Material.GOAT_HORN, "Rozkazy", this::orders);
        m.button(8, Material.IRON_SWORD, "Ustawienia walki", this::combat);
        m.button(12, Material.COOKED_BEEF, "Ustawienia jedzenia", this::food);
        m.button(13, Material.BARRIER, "Zatrzymaj wszystkie", x -> Orders.give(plugin, x, List.copyOf(mgr().of(x.getUniqueId())), "stop", null));
        m.button(14, Material.ENDER_PEARL, "Przywołaj wszystkie", x -> Orders.give(plugin, x, List.copyOf(mgr().of(x.getUniqueId())), "summon", null));
        p.openInventory(m.getInventory());
    }

    public void add(Player p) {
        Bot b = mgr().add(p);
        p.sendMessage(b == null ? "§cOsiągnięto limit botów." : "§aDodano: " + b.nick);
    }

    public void list(Player p, String mode) {
        Menu m = create(mode.equals("remove") ? "Usuń bota" : "Moje boty", 54);
        int slot = 0;
        for (Bot b : mgr().of(p.getUniqueId())) {
            if (slot >= 45) break;
            m.button(slot++, b.dead ? Material.SKELETON_SKULL : Material.PLAYER_HEAD, "#" + b.id + " " + b.nick, x -> {
                if (mgr().get(x.getUniqueId(), b.id) != b) return;
                switch (mode) {
                    case "remove" -> confirm(x, b);
                    case "inv" -> x.openInventory(b.inv);
                    default -> panel(x, b);
                }
            }, b.dead ? "Martwy - użyj Dodaj bota" : "HP " + Math.round(b.alive() ? b.entity.getHealth() : b.health)
                    + " | głód " + b.food, "Zadanie: " + b.task);
        }
        m.button(49, Material.ARROW, "Wróć", this::main);
        p.openInventory(m.getInventory());
    }

    private void confirm(Player p, Bot b) {
        Menu m = create("Usunąć " + b.nick + "?", 9);
        m.button(2, Material.LIME_WOOL, "Tak, usuń (przedmioty wrócą do ciebie)", x -> {
            if (mgr().get(x.getUniqueId(), b.id) == b) mgr().remove(x, b);
            list(x, "panel");
        });
        m.button(6, Material.RED_WOOL, "Nie", x -> list(x, "panel"));
        p.openInventory(m.getInventory());
    }

    private void prompt(Player p, String question, Consumer<String> answer) {
        p.closeInventory();
        p.sendMessage("§e" + question + " (wpisz na czacie, 'anuluj' aby przerwać)");
        prompts.put(p.getUniqueId(), answer);
    }

    public void rename(Player p, Bot b, String name) {
        String clean = name.replace("§", "").trim();
        if (clean.isEmpty() || clean.length() > 24) { p.sendMessage("§cNick: 1-24 znaki."); return; }
        b.nick = clean;
        mgr().appearance(b);
        mgr().save(b.owner);
        p.sendMessage("§aNowy nick: " + clean);
    }

    public void panel(Player p, Bot b) {
        Menu m = create(b.nick, 27);
        m.button(10, Material.NAME_TAG, "Zmień nick", x -> prompt(x, "Nowy nick bota", t -> rename(x, b, t)));
        m.button(11, Material.PAINTING, "Zmień skin", x -> prompt(x, "Nick konta Minecraft ze skinem", t -> mgr().skin(x, b, t)));
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        if (b.skinName != null && head.getItemMeta() instanceof SkullMeta sm) {
            var profile = Bukkit.createProfile(UUID.randomUUID(), "bbt");
            profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty("textures", b.skinValue, b.skinSignature));
            sm.setPlayerProfile(profile);
            head.setItemMeta(sm);
        }
        m.button(12, head, "Aktualny skin: " + (b.skinName == null ? "domyślny" : b.skinName), x -> {});
        m.button(13, Material.CHEST, "Ekwipunek / zbroja", x -> x.openInventory(b.inv));
        m.button(14, Material.IRON_CHESTPLATE, "Załóż najlepszą zbroję", x -> { Gear.equipBest(b); mgr().sync(b); });
        m.button(15, Material.GOAT_HORN, "Wydaj rozkaz", x -> {
            var sel = mgr().settings(x.getUniqueId()).selected;
            sel.clear();
            sel.add(b.id);
            x.sendMessage("§eWybrano " + b.nick + ". /bbt select all przywraca wszystkie.");
            orders(x);
        });
        m.button(16, Material.RED_DYE, "Usuń bota", x -> confirm(x, b));
        m.button(19, Material.EXPERIENCE_BOTTLE, "Rola: " + b.role, x -> {
            Bot.Role[] roles = Bot.Role.values();
            b.role = roles[(b.role.ordinal() + 1) % roles.length];
            mgr().save(b.owner);
            panel(x, b);
        }, "Poziom " + b.level() + " (XP " + b.xp + ")");
        m.button(22, Material.ARROW, "Wróć", x -> list(x, "panel"));
        p.openInventory(m.getInventory());
    }

    public void orders(Player p) {
        Menu m = create("Rozkazy", 27);
        String[][] o = {
                {"follow", null, "Idź za mną", "LEAD"}, {"stop", null, "Stój", "BARRIER"}, {"return", null, "Wróć", "COMPASS"},
                {"attack", null, "Atakuj cel, na który patrzysz", "DIAMOND_SWORD"}, {"defend", null, "Broń mnie", "SHIELD"},
                {"collect", "all", "Zbieraj wszystko", "HOPPER"}, {"collect", "food", "Zbieraj jedzenie", "BREAD"},
                {"collect", "gear", "Załóż set z ziemi", "DIAMOND_CHESTPLATE"}, {"wood", null, "Ścinaj drzewa", "IRON_AXE"},
                {"mine", "diamond", "Kop diamenty", "DIAMOND_ORE"}, {"mine", "iron", "Kop żelazo", "IRON_ORE"},
                {"mine", "gold", "Kop złoto", "GOLD_ORE"}, {"build", "platform", "Buduj platformę", "BRICKS"},
                {"smelt", null, "Przepal w piecu", "FURNACE"}, {"deposit", null, "Odłóż do skrzyni", "CHEST"}, {"tunnel", null, "Kop tunel (32)", "STONE_PICKAXE"},
                {"farm", null, "Farm", "WHEAT"}, {"patrol", null, "Patroluj", "SPYGLASS"},
                {"fish", null, "Łów ryby", "FISHING_ROD"}, {"work", null, "Praca według roli", "EXPERIENCE_BOTTLE"}};
        for (int i = 0; i < o.length; i++) {
            String[] e = o[i];
            m.button(i, Material.valueOf(e[3]), e[2], x -> {
                x.closeInventory();
                Orders.give(plugin, x, mgr().selected(x.getUniqueId()), e[0], e[1]);
            });
        }
        m.button(22, Material.ARROW, "Wróć", this::main);
        p.openInventory(m.getInventory());
    }

    public void setFormation(Player p, Formation f) {
        if (!plugin.getConfig().getStringList("formations").contains(f.name())) { p.sendMessage("§cFormacja wyłączona."); return; }
        mgr().selected(p.getUniqueId()).forEach(b -> { b.formation = f; b.task = Bot.Task.FOLLOW; });
        mgr().save(p.getUniqueId());
        p.sendMessage("§aFormacja: " + f.label);
    }

    private void formations(Player p) {
        Menu m = create("Formacja", 27);
        var s = mgr().settings(p.getUniqueId());
        Formation[] all = Formation.values();
        for (int i = 0; i < all.length; i++) {
            Formation f = all[i];
            m.button(i, Material.ARMOR_STAND, f.label, x -> setFormation(x, f));
        }
        m.button(10, Material.RED_DYE, "Odstęp -", x -> { s.spacing = Math.max(1, s.spacing - 0.5); formations(x); }, "" + s.spacing);
        m.button(11, Material.LIME_DYE, "Odstęp +", x -> { s.spacing = Math.min(8, s.spacing + 0.5); formations(x); }, "" + s.spacing);
        m.button(12, Material.LEVER, "Powrót po zadaniu: " + yes(s.returnAfter), x -> { s.returnAfter = !s.returnAfter; formations(x); });
        m.button(22, Material.ARROW, "Wróć", this::main);
        p.openInventory(m.getInventory());
    }

    private static String yes(boolean b) { return b ? "TAK" : "NIE"; }

    private void combat(Player p) {
        Menu m = create("Walka", 9);
        var s = mgr().settings(p.getUniqueId());
        m.button(2, Material.DIAMOND_SWORD, "Pomagaj, gdy atakuję: " + yes(s.assist), x -> { s.assist = !s.assist; combat(x); });
        m.button(4, Material.BOW, "Łuk i kusza: " + yes(s.ranged), x -> { s.ranged = !s.ranged; combat(x); });
        m.button(8, Material.ARROW, "Wróć", this::main);
        p.openInventory(m.getInventory());
    }

    private void food(Player p) {
        Menu m = create("Jedzenie", 9);
        var s = mgr().settings(p.getUniqueId());
        m.button(2, Material.BREAD, "Automatyczne jedzenie: " + yes(s.autoEat), x -> { s.autoEat = !s.autoEat; food(x); });
        m.button(4, Material.COOKED_BEEF, "Jedz przy głodzie <= " + s.eatBelow, x -> {
            s.eatBelow = s.eatBelow >= 18 ? 6 : s.eatBelow + 2;
            food(x);
        });
        m.button(6, Material.APPLE, "Zjedzcie teraz", x -> mgr().selected(x.getUniqueId()).stream()
                .filter(Bot::alive).forEach(b -> plugin.brain().eat(b)));
        m.button(8, Material.ARROW, "Wróć", this::main);
        p.openInventory(m.getInventory());
    }
}
