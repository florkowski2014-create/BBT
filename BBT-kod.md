# BBT - kod źródłowy

## settings.gradle

```groovy
rootProject.name = 'BBT'
```

## build.gradle

```groovy
plugins { id 'java' }

group = 'pl.bbt'
version = '1.0.0'

repositories {
    mavenCentral()
    maven { url = 'https://repo.papermc.io/repository/maven-public/' }
    maven { url = 'https://maven.citizensnpcs.co/repo' }
}

dependencies {
    compileOnly 'io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT'
    compileOnly('net.citizensnpcs:citizens-main:2.0.41-SNAPSHOT') { exclude group: '*', module: '*' }
}

java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }

tasks.withType(JavaCompile).configureEach { options.encoding = 'UTF-8' }
jar { archiveFileName = 'BBT.jar' }
```

## .github/workflows/build.yml

```yaml
name: Build BBT
on: [push, workflow_dispatch]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: '21' }
      - uses: gradle/actions/setup-gradle@v4
        with: { gradle-version: '8.14' }
      - run: gradle build --no-daemon
      - uses: actions/upload-artifact@v4
        with: { name: BBT, path: build/libs/BBT.jar }
```

## src/main/resources/config.yml

```yaml
max-bots: 10
health: 20.0
damage-multiplier: 1.0
drop-items-on-death: true
# keep = bot zostaje na liscie jako martwy, remove = znika
on-death: keep
allow-pvp: true
owner-can-hurt-bots: false
ai-interval-ticks: 5
teleport-distance: 32
work-radius: 16
autosave-seconds: 60
formations: [LINE, V, CIRCLE, SQUARE, COLUMNS, FILE]
```

## src/main/resources/plugin.yml

```yaml
name: BBT
version: 1.0.0
main: pl.bbt.BBTPlugin
api-version: '1.21.11'
description: Bot Battle Team
depend: [Citizens]
commands:
  bbt:
    description: Bot Battle Team
    permission: bbt.use
permissions:
  bbt.use: { default: true }
  bbt.admin: { default: op }
  bbt.limit.bypass: { default: op }
```

## src/main/resources/schematics/platform.yml

```yaml
# x,y,z,MATERIAL wzgledem bloku nad tym, na ktory patrzysz
blocks:
  - "0,0,0,COBBLESTONE"
  - "1,0,0,COBBLESTONE"
  - "2,0,0,COBBLESTONE"
  - "0,0,1,COBBLESTONE"
  - "1,0,1,COBBLESTONE"
  - "2,0,1,COBBLESTONE"
```

## src/main/java/pl/bbt/BBTPlugin.java

```java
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
    private long tick;

    public BotManager bots() { return bots; }
    public Navigator navigator() { return navigator; }
    public Brain brain() { return brain; }
    public Gui gui() { return gui; }
    public long tickCount() { return tick; }

    @Override public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "schematics/platform.yml").exists()) saveResource("schematics/platform.yml", false);
        bots = new BotManager(this);
        navigator = new Navigator();
        brain = new Brain(this);
        gui = new Gui(this);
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
                    "command", "nick", "skin", "craft", "ally", "reload");
            case 2 -> switch (args[0].toLowerCase(Locale.ROOT)) {
                case "formation" -> Arrays.stream(Formation.values()).map(f -> f.name().toLowerCase(Locale.ROOT)).toList();
                case "command" -> List.of("attack", "collect", "mine", "wood", "build", "defend", "return", "smelt", "deposit");
                case "select" -> List.of("all");
                default -> List.of();
            };
            case 3 -> switch (args[1].toLowerCase(Locale.ROOT)) {
                case "collect" -> List.of("all", "food", "gear");
                case "mine" -> List.of("diamond", "iron", "gold", "coal");
                case "build" -> List.of("platform");
                default -> List.of();
            };
            default -> List.of();
        };
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.startsWith(last)).toList();
    }
}
```

## src/main/java/pl/bbt/Bot.java

```java
package pl.bbt;

import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.*;

public final class Bot {
    public static final int HEAD = 36, CHEST = 37, LEGS = 38, FEET = 39, OFF = 40, HAND = 41, STORAGE = 36;

    public enum Task { FOLLOW, STOP, ATTACK, DEFEND, COLLECT, MINE, WOOD, BUILD, SMELT, DEPOSIT, RETURN }

    public final UUID owner;
    public final int id;
    public String nick;
    public String skinName, skinValue, skinSignature;
    public double health = 20;
    public int food = 20;
    public boolean dead;
    public Task task = Task.FOLLOW;
    public Formation formation = Formation.LINE;
    public Inventory inv;

    // stan tylko w pamieci
    public NPC npc;
    public LivingEntity entity;
    public boolean picking;
    public long nextStuck;
    public LivingEntity target;
    public Location destination;
    public long nextPath, nextAttack, nextEat, shieldDisabledUntil, nextSearch, waitUntil, hungerAt;
    public Block workBlock;
    public int workTicks;
    public Set<Material> wanted = new HashSet<>();
    public String collectMode = "all";
    public final Deque<Map.Entry<Block, Material>> buildQueue = new ArrayDeque<>();
    public final Set<Block> unreachable = new HashSet<>();
    public double lastDistance;
    public int stuck;

    public Bot(UUID owner, int id) {
        this.owner = owner;
        this.id = id;
        this.nick = "Bot " + id;
    }

    public boolean alive() {
        if (dead || npc == null || !npc.isSpawned() || !(npc.getEntity() instanceof LivingEntity living)) return false;
        entity = living;
        return true;
    }

    public static boolean empty(ItemStack i) { return i == null || i.getType().isAir(); }

    public ItemStack get(int slot) { return inv.getItem(slot); }

    public void swap(int a, int b) {
        ItemStack x = inv.getItem(a), y = inv.getItem(b);
        inv.setItem(a, y);
        inv.setItem(b, x);
    }

    /** Dodaje do schowka (sloty 0-35), zwraca to, co sie nie zmiescilo. */
    public ItemStack store(ItemStack item) {
        ItemStack rest = item.clone();
        for (int i = 0; i < STORAGE && rest.getAmount() > 0; i++) {
            ItemStack cur = inv.getItem(i);
            if (empty(cur) || !cur.isSimilar(rest)) continue;
            int move = Math.min(rest.getAmount(), cur.getMaxStackSize() - cur.getAmount());
            if (move <= 0) continue;
            cur.setAmount(cur.getAmount() + move);
            inv.setItem(i, cur);
            rest.setAmount(rest.getAmount() - move);
        }
        for (int i = 0; i < STORAGE && rest.getAmount() > 0; i++) {
            if (empty(inv.getItem(i))) {
                inv.setItem(i, rest.clone());
                rest.setAmount(0);
            }
        }
        return rest.getAmount() > 0 ? rest : null;
    }

    public int find(java.util.function.Predicate<ItemStack> test) {
        for (int i = 0; i <= HAND; i++) {
            ItemStack it = inv.getItem(i);
            if (!empty(it) && test.test(it)) return i;
        }
        return -1;
    }

    public void take(int slot, int amount) {
        ItemStack it = inv.getItem(slot);
        if (empty(it)) return;
        it.setAmount(it.getAmount() - amount);
        inv.setItem(slot, it.getAmount() > 0 ? it : null);
    }
}
```

## src/main/java/pl/bbt/BotManager.java

```java
package pl.bbt;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.MemoryNPCDataStore;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import net.citizensnpcs.trait.SkinTrait;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.*;

public final class BotManager {
    public static final class BotHolder implements InventoryHolder {
        public final Bot bot;
        BotHolder(Bot bot) { this.bot = bot; }
        @Override public Inventory getInventory() { return bot.inv; }
    }

    /** Ustawienia wlasciciela. */
    public static final class Settings {
        public double spacing = 2;
        public boolean assist = true, ranged = true, autoEat = true, returnAfter = true;
        public int eatBelow = 14;
        public final Set<UUID> allies = new HashSet<>();
        public final Set<Integer> selected = new TreeSet<>();   // pusty = wszystkie
    }

    private final BBTPlugin plugin;
    private final Map<UUID, Map<Integer, Bot>> bots = new HashMap<>();
    private final Map<UUID, Settings> settings = new HashMap<>();
    private final Map<NPC, Bot> byNpc = new HashMap<>();
    // osobny rejestr w pamieci: Citizens nie zapisuje tych NPC do saves.yml
    private final NPCRegistry registry = CitizensAPI.createAnonymousNPCRegistry(new MemoryNPCDataStore());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final File dir;

    public BotManager(BBTPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "players");
        dir.mkdirs();
    }

    public Settings settings(UUID owner) { return settings.computeIfAbsent(owner, k -> new Settings()); }
    public Collection<Bot> of(UUID owner) { return bots.getOrDefault(owner, Map.of()).values(); }
    public Bot get(UUID owner, int id) { return bots.getOrDefault(owner, Map.of()).get(id); }
    public Bot byEntity(Entity entity) {
        NPC npc = registry.getNPC(entity);
        return npc == null ? null : byNpc.get(npc);
    }

    public List<Bot> all() {
        List<Bot> list = new ArrayList<>();
        bots.values().forEach(m -> list.addAll(m.values()));
        return list;
    }

    public List<Bot> selected(UUID owner) {
        Set<Integer> sel = settings(owner).selected;
        return of(owner).stream().filter(b -> sel.isEmpty() || sel.contains(b.id)).toList();
    }

    private Inventory newInventory(Bot b) {
        BotHolder holder = new BotHolder(b);
        Inventory inv = Bukkit.createInventory(holder, 45, Component.text("EQ: " + b.nick));
        ItemStack filler = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 42; i < 45; i++) inv.setItem(i, filler);
        return inv;
    }

    public Bot add(Player p) {
        Map<Integer, Bot> map = bots.computeIfAbsent(p.getUniqueId(), k -> new TreeMap<>());
        for (Bot dead : map.values()) {
            if (dead.dead) {            // ozywienie martwego bota (bez przedmiotow)
                dead.dead = false;
                dead.health = plugin.getConfig().getDouble("health");
                dead.food = 20;
                dead.task = Bot.Task.FOLLOW;
                spawn(dead, p.getLocation());
                return dead;
            }
        }
        if (map.size() >= plugin.getConfig().getInt("max-bots") && !p.hasPermission("bbt.limit.bypass")) return null;
        int id = 1;
        while (map.containsKey(id)) id++;
        Bot b = new Bot(p.getUniqueId(), id);
        b.health = plugin.getConfig().getDouble("health");
        b.inv = newInventory(b);
        map.put(id, b);
        spawn(b, p.getLocation());
        save(p.getUniqueId());
        return b;
    }

    public void remove(Player p, Bot b) {
        closeViewers(b);
        for (int i = 0; i <= Bot.HAND; i++) {
            ItemStack it = b.get(i);
            if (Bot.empty(it)) continue;
            b.inv.setItem(i, null);
            p.getInventory().addItem(it).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
        }
        despawn(b);
        bots.get(p.getUniqueId()).remove(b.id);
        settings(p.getUniqueId()).selected.remove(b.id);
        save(p.getUniqueId());
    }

    public void closeViewers(Bot b) {
        new ArrayList<>(b.inv.getViewers()).forEach(v -> v.closeInventory());
    }

    public void spawn(Bot b, Location at) {
        if (b.dead) return;
        despawn(b);
        NPC npc = registry.createNPC(EntityType.PLAYER, b.nick);
        npc.setProtected(false);
        npc.data().set(NPC.Metadata.ITEM_PICKUP, true);      // kontrolowane w Listeners
        npc.data().set(NPC.Metadata.DROPS_ITEMS, false);
        npc.data().set(NPC.Metadata.RESPAWN_DELAY, -1);
        SkinTrait skin = npc.getOrAddTrait(SkinTrait.class);
        if (b.skinValue != null && b.skinSignature != null) skin.setSkinPersistent(b.skinName, b.skinSignature, b.skinValue);
        else skin.setSkinName("MHF_Steve");
        npc.getNavigator().getDefaultParameters().range(64).distanceMargin(0.5);
        if (!npc.spawn(at) || !(npc.getEntity() instanceof LivingEntity living)) {
            npc.destroy();
            return;
        }
        b.npc = npc;
        b.entity = living;
        byNpc.put(npc, b);
        AttributeInstance max = living.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) {
            max.setBaseValue(plugin.getConfig().getDouble("health"));
            living.setHealth(Math.max(1, Math.min(b.health, max.getValue())));
        }
        sync(b);
    }

    public void despawn(Bot b) {
        if (b.npc == null) return;
        if (b.alive()) b.health = b.entity.getHealth();
        byNpc.remove(b.npc);
        b.npc.destroy();
        b.npc = null;
        b.entity = null;
    }

    /** Po zmianie nicku lub skina tworzy NPC od nowa w tym samym miejscu. */
    public void appearance(Bot b) {
        if (b.alive()) spawn(b, b.entity.getLocation());
    }

    /** Pobiera skin asynchronicznie; wynik stosowany na glownym watku. */
    public void skin(Player p, Bot b, String name) {
        if (!name.matches("[A-Za-z0-9_]{3,16}")) { p.sendMessage("§cNiepoprawny nick konta Minecraft."); return; }
        Bukkit.createProfile(name).update().whenComplete((profile, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (get(b.owner, b.id) != b) return;
            if (err == null) {
                for (ProfileProperty prop : profile.getProperties()) {
                    if (!prop.getName().equals("textures")) continue;
                    b.skinName = name;
                    b.skinValue = prop.getValue();
                    b.skinSignature = prop.getSignature();
                    appearance(b);
                    save(b.owner);
                    p.sendMessage("§aUstawiono skin " + name);
                    return;
                }
            }
            p.sendMessage("§cNie udało się pobrać skina: " + name);
        }));
    }

    /** Kopiuje ekwipunek na encje. Zrodlem prawdy jest zawsze b.inv. */
    public void sync(Bot b) {
        if (!b.alive() || b.entity.getEquipment() == null) return;
        for (int i = Bot.HEAD; i <= Bot.HAND; i++) {
            ItemStack want = b.get(i) == null ? new ItemStack(Material.AIR) : b.get(i);
            ItemStack have = b.entity.getEquipment().getItem(Gear.slotOf(i));
            if (!want.equals(have)) b.entity.getEquipment().setItem(Gear.slotOf(i), want.clone(), true);
        }
    }

    public void died(Bot b) {
        closeViewers(b);
        Location at = b.entity.getLocation();
        boolean drop = plugin.getConfig().getBoolean("drop-items-on-death");
        for (int i = 0; i <= Bot.HAND; i++) {
            ItemStack it = b.get(i);
            if (drop && !Bot.empty(it)) at.getWorld().dropItemNaturally(at, it.clone());
            if (drop) b.inv.setItem(i, null);
        }
        NPC npc = b.npc;
        byNpc.remove(npc);
        b.npc = null;
        b.entity = null;
        Bukkit.getScheduler().runTask(plugin, () -> npc.destroy());
        b.dead = true;
        b.health = 0;
        if ("remove".equalsIgnoreCase(plugin.getConfig().getString("on-death")) && drop) bots.get(b.owner).remove(b.id);
        save(b.owner);
        Player p = Bukkit.getPlayer(b.owner);
        if (p != null) p.sendMessage("§c" + b.nick + " zginął.");
    }

    public void load(UUID owner) {
        if (bots.containsKey(owner)) return;
        Map<Integer, Bot> map = new TreeMap<>();
        bots.put(owner, map);
        File f = new File(dir, owner + ".yml");
        if (!f.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        Settings s = settings(owner);
        s.spacing = y.getDouble("spacing", 2);
        s.assist = y.getBoolean("assist", true);
        s.ranged = y.getBoolean("ranged", true);
        s.autoEat = y.getBoolean("autoEat", true);
        s.returnAfter = y.getBoolean("returnAfter", true);
        s.eatBelow = y.getInt("eatBelow", 14);
        y.getStringList("allies").forEach(a -> s.allies.add(UUID.fromString(a)));
        ConfigurationSection all = y.getConfigurationSection("bots");
        if (all == null) return;
        for (String key : all.getKeys(false)) {
            ConfigurationSection c = all.getConfigurationSection(key);
            Bot b = new Bot(owner, Integer.parseInt(key));
            b.nick = c.getString("nick", b.nick);
            b.skinName = c.getString("skinName");
            b.skinValue = c.getString("skinValue");
            b.skinSignature = c.getString("skinSignature");
            b.health = c.getDouble("health", 20);
            b.food = c.getInt("food", 20);
            b.dead = c.getBoolean("dead");
            b.formation = Formation.valueOf(c.getString("formation", "LINE"));
            Bot.Task t = Bot.Task.valueOf(c.getString("task", "FOLLOW"));
            b.task = t == Bot.Task.STOP ? t : Bot.Task.FOLLOW;   // zadania robocze nie wznawiaja sie same
            b.inv = newInventory(b);
            ConfigurationSection items = c.getConfigurationSection("items");
            if (items != null) for (String slot : items.getKeys(false))
                b.inv.setItem(Integer.parseInt(slot), ItemStack.deserializeBytes(Base64.getDecoder().decode(items.getString(slot))));
            map.put(b.id, b);
        }
    }

    private String serialize(UUID owner) {
        YamlConfiguration y = new YamlConfiguration();
        Settings s = settings(owner);
        y.set("spacing", s.spacing);
        y.set("assist", s.assist);
        y.set("ranged", s.ranged);
        y.set("autoEat", s.autoEat);
        y.set("returnAfter", s.returnAfter);
        y.set("eatBelow", s.eatBelow);
        y.set("allies", s.allies.stream().map(UUID::toString).toList());
        for (Bot b : of(owner)) {
            String k = "bots." + b.id + ".";
            if (b.alive()) b.health = b.entity.getHealth();
            y.set(k + "nick", b.nick);
            y.set(k + "skinName", b.skinName);
            y.set(k + "skinValue", b.skinValue);
            y.set(k + "skinSignature", b.skinSignature);
            y.set(k + "health", b.health);
            y.set(k + "food", b.food);
            y.set(k + "dead", b.dead);
            y.set(k + "formation", b.formation.name());
            y.set(k + "task", b.task.name());
            for (int i = 0; i <= Bot.HAND; i++)
                if (!Bot.empty(b.get(i))) y.set(k + "items." + i, Base64.getEncoder().encodeToString(b.get(i).serializeAsBytes()));
        }
        return y.saveToString();
    }

    public void save(UUID owner) {
        if (!bots.containsKey(owner)) return;
        String data = serialize(owner);
        io.execute(() -> {
            try {
                File tmp = new File(dir, owner + ".tmp");
                Files.writeString(tmp.toPath(), data, StandardCharsets.UTF_8);
                Files.move(tmp.toPath(), new File(dir, owner + ".yml").toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                plugin.getLogger().severe("Zapis nieudany: " + e.getMessage());
            }
        });
    }

    public void saveAll() { bots.keySet().forEach(this::save); }

    public void shutdown() {
        all().forEach(this::closeViewers);
        saveAll();
        all().forEach(this::despawn);
        io.shutdown();
        try { io.awaitTermination(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
```

## src/main/java/pl/bbt/Brain.java

```java
package pl.bbt;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.FoodProperties;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.*;

/** Logika AI: walka, jedzenie, zadania. */
public final class Brain {
    private final BBTPlugin plugin;
    private long now;

    public Brain(BBTPlugin plugin) { this.plugin = plugin; }

    public void tick(long tick) {
        now = tick;
        int interval = Math.max(1, plugin.getConfig().getInt("ai-interval-ticks"));
        for (Bot b : plugin.bots().all()) {
            Player owner = Bukkit.getPlayer(b.owner);
            if (owner == null || b.dead) continue;
            if (!b.alive()) {                      // np. wyladowany chunk
                if (tick % 40 == 0) plugin.bots().spawn(b, owner.getLocation());
                continue;
            }
            if ((tick + b.id) % interval == 0) think(b, owner);
            plugin.navigator().move(b, tick);
        }
    }

    private void think(Bot b, Player owner) {
        BotManager.Settings s = plugin.bots().settings(b.owner);
        hunger(b, s);
        if (b.task != Bot.Task.STOP && b.task != Bot.Task.MINE && b.task != Bot.Task.WOOD) {
            boolean far = b.entity.getWorld() != owner.getWorld() || b.entity.getLocation().distanceSquared(owner.getLocation())
                    > Math.pow(plugin.getConfig().getDouble("teleport-distance"), 2);
            if (far && !owner.isFlying() && !owner.isGliding()) {
                b.entity.teleport(slot(b, owner, s));
                b.nextPath = 0;
                b.target = null;
            }
        }
        if (b.target != null && (!b.target.isValid() || b.target.isDead() || b.target.getWorld() != b.entity.getWorld()
                || b.target.getLocation().distanceSquared(b.entity.getLocation()) > 32 * 32 || isAlly(b, b.target))) {
            b.target = null;
            if (b.task == Bot.Task.ATTACK) finish(b);
        }
        if (b.target == null && b.task == Bot.Task.DEFEND) b.target = nearestHostile(b, owner);
        if (b.target != null) fight(b, s);
        else work(b, owner, s);
        plugin.bots().sync(b);
    }

    private Location slot(Bot b, Player owner, BotManager.Settings s) {
        List<Bot> group = plugin.bots().of(b.owner).stream().filter(o -> !o.dead && o.formation == b.formation).toList();
        return b.formation.slot(owner.getLocation(), Math.max(0, group.indexOf(b)), group.size(), s.spacing);
    }

    private void finish(Bot b) {
        BotManager.Settings s = plugin.bots().settings(b.owner);
        b.task = s.returnAfter ? Bot.Task.FOLLOW : Bot.Task.STOP;
        b.workBlock = null;
        b.destination = null;
        b.nextPath = 0;
    }

    public boolean isAlly(Bot b, Entity e) {
        if (e.getUniqueId().equals(b.owner)) return true;
        Bot other = plugin.bots().byEntity(e);
        BotManager.Settings s = plugin.bots().settings(b.owner);
        if (other != null) return other.owner.equals(b.owner) || s.allies.contains(other.owner);
        if (e instanceof Tameable t && t.getOwnerUniqueId() != null)
            return t.getOwnerUniqueId().equals(b.owner) || s.allies.contains(t.getOwnerUniqueId());
        if (e instanceof Player p) {
            if (s.allies.contains(p.getUniqueId())) return true;
            if (!plugin.getConfig().getBoolean("allow-pvp") || !p.getWorld().getPVP()) return true;
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return true;
            var mine = Bukkit.getOfflinePlayer(b.owner);
            var team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(p.getName());
            return team != null && mine.getName() != null && team.hasEntry(mine.getName());
        }
        return false;
    }

    private LivingEntity nearestHostile(Bot b, Player owner) {
        return owner.getLocation().getNearbyEntitiesByType(Monster.class, 12).stream()
                .filter(m -> !isAlly(b, m) && b.entity.hasLineOfSight(m))
                .min(Comparator.comparingDouble(m -> m.getLocation().distanceSquared(b.entity.getLocation())))
                .orElse(null);
    }

    // ---------------- jedzenie ----------------
    private void hunger(Bot b, BotManager.Settings s) {
        if (now >= b.hungerAt) {
            b.hungerAt = now + (b.target != null ? 200 : 600);
            if (b.food > 0) b.food--;
            else if (b.entity.getHealth() > 2) b.entity.damage(1);
        }
        double max = b.entity.getAttribute(Attribute.MAX_HEALTH).getValue();
        boolean hurt = b.entity.getHealth() < max;
        if (s.autoEat && now >= b.nextEat && (b.food <= s.eatBelow || (hurt && b.food < 20))) eat(b);
        if (hurt && b.food >= 18 && now % 40 < plugin.getConfig().getInt("ai-interval-ticks"))
            b.entity.setHealth(Math.min(max, b.entity.getHealth() + 1));
    }

    public boolean eat(Bot b) {
        int slot = b.find(i -> i.getType().isEdible() && i.getType() != Material.ROTTEN_FLESH
                && i.getType() != Material.SPIDER_EYE && i.getType() != Material.PUFFERFISH
                && i.getType() != Material.POISONOUS_POTATO && i.getType() != Material.CHORUS_FRUIT);
        if (slot < 0 || b.food >= 20) return false;
        ItemStack item = b.get(slot);
        FoodProperties food = item.getData(DataComponentTypes.FOOD);
        if (food == null) return false;
        Material type = item.getType();
        b.food = Math.min(20, b.food + food.nutrition());
        b.take(slot, 1);
        if (type.name().endsWith("STEW") || type.name().endsWith("SOUP")) b.store(new ItemStack(Material.BOWL));
        if (type == Material.GOLDEN_APPLE || type == Material.ENCHANTED_GOLDEN_APPLE)
            b.entity.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.REGENERATION, 100, 1));
        b.entity.getWorld().playSound(b.entity.getLocation(), Sound.ENTITY_GENERIC_EAT, 1, 1);
        b.nextEat = now + 32;
        return true;
    }

    // ---------------- walka ----------------
    private void fight(Bot b, BotManager.Settings s) {
        LivingEntity t = b.target;
        double dist = b.entity.getLocation().distance(t.getLocation());
        double max = b.entity.getAttribute(Attribute.MAX_HEALTH).getValue();
        if (b.entity.getHealth() < max * 0.3 && b.find(i -> i.getType().isEdible()) >= 0) {
            Vector away = b.entity.getLocation().toVector().subtract(t.getLocation().toVector()).setY(0);
            if (away.lengthSquared() > 0.01) b.destination = b.entity.getLocation().add(away.normalize().multiply(6));
            if (now >= b.nextEat) eat(b);
            return;
        }
        if (t instanceof Creeper c && c.isIgnited()) {
            Vector away = b.entity.getLocation().toVector().subtract(t.getLocation().toVector()).setY(0);
            if (away.lengthSquared() > 0.01) b.destination = b.entity.getLocation().add(away.normalize().multiply(8));
            return;
        }
        boolean sees = b.entity.hasLineOfSight(t);
        if (s.ranged && dist > 7 && sees && ranged(b, t)) return;
        Gear.holdWeapon(b);
        b.destination = t.getLocation();
        if (dist <= 3.0 && sees && now >= b.nextAttack) {
            ItemStack weapon = b.get(Bot.HAND);
            double dmg = Math.max(1, Gear.weapon(weapon)) * plugin.getConfig().getDouble("damage-multiplier");
            boolean axe = !Bot.empty(weapon) && weapon.getType().name().endsWith("_AXE");
            Navigator.face(b, t.getEyeLocation());
            b.entity.swingMainHand();
            if (t instanceof Player p && axe && p.isBlocking()) p.setCooldown(Material.SHIELD, 100);
            t.damage(dmg, b.entity);
            if (Gear.weapon(weapon) > 0) b.inv.setItem(Bot.HAND, weapon.damage(1, b.entity));
            b.nextAttack = now + (axe ? 20 : 12);
        }
    }

    private boolean ranged(Bot b, LivingEntity t) {
        int bow = b.find(i -> i.getType() == Material.BOW || i.getType() == Material.CROSSBOW);
        int arrow = b.find(i -> i.getType() == Material.ARROW);
        if (bow < 0 || arrow < 0) return false;
        if (bow != Bot.HAND) b.swap(bow, Bot.HAND);
        b.destination = null;
        Navigator.face(b, t.getEyeLocation());
        if (now < b.nextAttack) return true;
        arrow = b.find(i -> i.getType() == Material.ARROW);
        ItemStack weapon = b.get(Bot.HAND);
        Vector aim = t.getEyeLocation().toVector().subtract(b.entity.getEyeLocation().toVector());
        aim.setY(aim.getY() + aim.length() * 0.06);
        Arrow shot = b.entity.launchProjectile(Arrow.class, aim.normalize().multiply(2.4));
        shot.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        shot.setDamage((2 + 0.5 * weapon.getEnchantmentLevel(Enchantment.POWER)) * plugin.getConfig().getDouble("damage-multiplier"));
        b.take(arrow, 1);
        b.inv.setItem(Bot.HAND, weapon.damage(1, b.entity));
        b.entity.getWorld().playSound(b.entity.getLocation(), Sound.ENTITY_ARROW_SHOOT, 1, 1);
        b.nextAttack = now + (weapon.getType() == Material.CROSSBOW ? 30 : 22);
        return true;
    }

    // ---------------- zadania ----------------
    private void work(Bot b, Player owner, BotManager.Settings s) {
        switch (b.task) {
            case FOLLOW, DEFEND, ATTACK -> {
                if (b.task == Bot.Task.ATTACK) { finish(b); return; }
                Location slot = slot(b, owner, s);
                b.destination = slot;
                if (b.entity.getLocation().distanceSquared(slot) < 1) {
                    b.destination = null;
                    b.entity.setRotation(owner.getLocation().getYaw(), 0);
                }
                if (b.stuck >= 3) { b.entity.teleport(owner.getLocation()); b.stuck = 0; }
            }
            case STOP -> b.destination = null;
            case RETURN -> {
                b.destination = owner.getLocation();
                if (b.entity.getWorld() == owner.getWorld() && b.entity.getLocation().distance(owner.getLocation()) < 4) b.task = Bot.Task.FOLLOW;
            }
            case COLLECT -> collect(b, owner);
            case MINE, WOOD -> mine(b, owner);
            case BUILD -> build(b, owner);
            case SMELT -> smelt(b, owner);
            case DEPOSIT -> deposit(b, owner);
        }
    }

    private boolean reach(Bot b, Location target, double range) {
        if (b.entity.getEyeLocation().distance(target) <= range) { b.destination = null; return true; }
        b.destination = target;
        return false;
    }

    private void collect(Bot b, Player owner) {
        Item item = b.entity.getLocation().getNearbyEntitiesByType(Item.class, plugin.getConfig().getDouble("work-radius")).stream()
                .filter(i -> i.getPickupDelay() <= 0 && (i.getOwner() == null || i.getOwner().equals(b.owner)))
                .filter(i -> switch (b.collectMode) {
                    case "food" -> i.getItemStack().getType().isEdible();
                    case "gear" -> Gear.isGear(i.getItemStack().getType());
                    default -> true;
                })
                .filter(i -> !b.unreachable.contains(i.getLocation().getBlock()))
                .min(Comparator.comparingDouble(i -> i.getLocation().distanceSquared(b.entity.getLocation())))
                .orElse(null);
        if (item == null) {
            if (b.collectMode.equals("gear")) Gear.equipBest(b);
            finish(b);
            return;
        }
        if (b.entity.getLocation().distance(item.getLocation()) > 1.6) {
            b.destination = item.getLocation();
            if (b.stuck >= 3) { b.unreachable.add(item.getLocation().getBlock()); b.stuck = 0; }
            return;
        }
        ItemStack stack = item.getItemStack();
        b.picking = true;
        boolean allowed = new EntityPickupItemEvent(b.entity, item, 0).callEvent();
        b.picking = false;
        if (!allowed) { b.unreachable.add(item.getLocation().getBlock()); return; }
        ItemStack rest = b.store(stack);
        if (rest == null) item.remove();
        else { item.setItemStack(rest); b.unreachable.add(item.getLocation().getBlock()); }
        b.entity.getWorld().playSound(b.entity.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.5f, 1);
    }

    private Block search(Bot b) {
        Block origin = b.entity.getLocation().getBlock();
        int r = plugin.getConfig().getInt("work-radius");
        Set<Block> claimed = new HashSet<>();
        plugin.bots().of(b.owner).forEach(o -> { if (o != b && o.workBlock != null) claimed.add(o.workBlock); });
        Block best = null;
        int bestD = Integer.MAX_VALUE;
        for (int x = -r; x <= r; x++)
            for (int z = -r; z <= r; z++) {
                if (!origin.getWorld().isChunkLoaded((origin.getX() + x) >> 4, (origin.getZ() + z) >> 4)) continue;
                for (int y = -6; y <= 8; y++) {
                    int d = x * x + y * y + z * z;
                    if (d >= bestD) continue;
                    Block c = origin.getRelative(x, y, z);
                    if (!b.wanted.contains(c.getType()) || claimed.contains(c) || b.unreachable.contains(c)) continue;
                    if (!exposed(c)) continue;
                    best = c;
                    bestD = d;
                }
            }
        return best;
    }

    private static boolean exposed(Block b) {
        for (BlockFace f : new BlockFace[]{BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST})
            if (b.getRelative(f).isPassable() && b.getRelative(f).getType() != Material.LAVA) return true;
        return false;
    }

    private void mine(Bot b, Player owner) {
        if (b.workBlock != null && !b.wanted.contains(b.workBlock.getType())) b.workBlock = null;
        if (b.workBlock == null) {
            if (now < b.nextSearch) return;
            b.nextSearch = now + 40;
            b.workBlock = search(b);
            b.workTicks = 0;
            b.stuck = 0;
            if (b.workBlock == null) { owner.sendMessage("§e" + b.nick + ": nie widzę więcej takich bloków."); finish(b); return; }
        }
        Block block = b.workBlock;
        if (!reach(b, block.getLocation().add(0.5, 0.5, 0.5), 5)) {
            if (b.stuck >= 3) { b.unreachable.add(block); b.workBlock = null; }
            return;
        }
        int best = -1;
        double speed = 0;
        for (int i = 0; i <= Bot.HAND; i++) {
            ItemStack it = b.get(i);
            if (Bot.empty(it) || !(it.getType().name().endsWith("_PICKAXE") || it.getType().name().endsWith("_AXE")
                    || it.getType().name().endsWith("_SHOVEL")) || !block.isPreferredTool(it)) continue;
            if (Gear.speed(it) > speed) { speed = Gear.speed(it); best = i; }
        }
        if (best >= 0 && best != Bot.HAND) b.swap(best, Bot.HAND);
        ItemStack tool = Bot.empty(b.get(Bot.HAND)) ? new ItemStack(Material.AIR) : b.get(Bot.HAND);
        boolean correct = block.isPreferredTool(tool);
        if (!correct && block.getDrops(tool, b.entity).isEmpty()) {
            owner.sendMessage("§e" + b.nick + ": potrzebuję lepszego narzędzia na " + block.getType());
            finish(b);
            return;
        }
        Navigator.face(b, block.getLocation().add(0.5, 0, 0.5));
        b.entity.swingMainHand();
        b.workTicks += Math.max(1, plugin.getConfig().getInt("ai-interval-ticks"));
        double needed = block.getType().getHardness() * (best >= 0 ? 30 / speed : (correct ? 30 : 100));
        if (b.workTicks < needed) return;
        b.workTicks = 0;
        b.workBlock = null;
        if (!new BlockBreakEvent(block, owner).callEvent()) { b.unreachable.add(block); return; }
        Collection<ItemStack> drops = block.getDrops(tool, b.entity);
        Location at = block.getLocation().add(0.5, 0.5, 0.5);
        block.setType(Material.AIR);
        for (ItemStack d : drops) {
            ItemStack rest = b.store(d);
            if (rest != null) at.getWorld().dropItemNaturally(at, rest);
        }
        if (best >= 0) b.inv.setItem(Bot.HAND, tool.damage(1, b.entity));
    }

    public boolean loadSchematic(Bot b, String name, Block origin) {
        if (!name.matches("[A-Za-z0-9_-]+")) return false;
        File f = new File(plugin.getDataFolder(), "schematics/" + name + ".yml");
        if (!f.exists()) return false;
        b.buildQueue.clear();
        for (String line : YamlConfiguration.loadConfiguration(f).getStringList("blocks")) {
            String[] p = line.split(",");
            if (p.length != 4) continue;
            Material m = Material.matchMaterial(p[3].trim());
            if (m == null || !m.isBlock()) continue;
            try {
                b.buildQueue.add(Map.entry(origin.getRelative(Integer.parseInt(p[0].trim()),
                        Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim())), m));
            } catch (NumberFormatException ignored) {
                plugin.getLogger().warning("Błędna linia schematu: " + line);
            }
        }
        return !b.buildQueue.isEmpty();
    }

    private void build(Bot b, Player owner) {
        var next = b.buildQueue.peek();
        if (next == null) { finish(b); return; }
        Block block = next.getKey();
        Material m = next.getValue();
        if (!block.isReplaceable()) { b.buildQueue.poll(); return; }
        int slot = b.find(i -> i.getType() == m);
        if (slot < 0) { owner.sendMessage("§e" + b.nick + ": brakuje " + m); b.buildQueue.clear(); finish(b); return; }
        if (!reach(b, block.getLocation().add(0.5, 0.5, 0.5), 5)) {
            if (b.stuck >= 3) { b.buildQueue.poll(); b.stuck = 0; }
            return;
        }
        if (now < b.waitUntil) return;
        b.waitUntil = now + 8;
        BlockState before = block.getState();
        ItemStack item = b.get(slot).clone();
        block.setType(m);
        if (!new BlockPlaceEvent(block, before, block.getRelative(BlockFace.DOWN), item, owner, true, EquipmentSlot.HAND).callEvent()) {
            before.update(true, false);
        } else {
            b.take(slot, 1);
            b.entity.swingMainHand();
        }
        b.buildQueue.poll();
    }

    private boolean mayUse(Player owner, Block block) {
        PlayerInteractEvent e = new PlayerInteractEvent(owner, Action.RIGHT_CLICK_BLOCK,
                owner.getInventory().getItemInMainHand(), block, BlockFace.UP, EquipmentSlot.HAND);
        e.callEvent();
        return e.useInteractedBlock() != org.bukkit.event.Event.Result.DENY;
    }

    private static FurnaceRecipe recipeFor(ItemStack input) {
        Iterator<Recipe> it = Bukkit.recipeIterator();
        while (it.hasNext())
            if (it.next() instanceof FurnaceRecipe r && r.getInputChoice().test(input)) return r;
        return null;
    }

    private void smelt(Bot b, Player owner) {
        if (b.workBlock == null || !(b.workBlock.getState(false) instanceof Furnace furnace)) { finish(b); return; }
        if (!reach(b, b.workBlock.getLocation().add(0.5, 0.5, 0.5), 4)) return;
        if (now < b.waitUntil) return;
        b.waitUntil = now + 40;
        if (!mayUse(owner, b.workBlock)) { finish(b); return; }
        FurnaceInventory inv = furnace.getInventory();
        ItemStack result = inv.getResult();
        if (!Bot.empty(result)) inv.setResult(b.store(result));
        if (Bot.empty(inv.getSmelting())) {
            int in = b.find(i -> recipeFor(i) != null && !i.getType().isEdible() && !Gear.isGear(i.getType())
                    && (i.getType().name().startsWith("RAW_") || i.getType().name().endsWith("_ORE")
                    || i.getType() == Material.SAND || i.getType() == Material.COBBLESTONE));
            if (in < 0) in = b.find(i -> i.getType().isEdible() && recipeFor(i) != null);
            if (in < 0) { finish(b); return; }
            inv.setSmelting(b.get(in).clone());
            b.inv.setItem(in, null);
        }
        if (Bot.empty(inv.getFuel())) {
            int fuel = b.find(i -> i.getType() == Material.COAL || i.getType() == Material.CHARCOAL
                    || i.getType().name().endsWith("_PLANKS"));
            if (fuel >= 0) { inv.setFuel(b.get(fuel).clone()); b.inv.setItem(fuel, null); }
            else if (furnace.getBurnTime() <= 0) { owner.sendMessage("§e" + b.nick + ": brak paliwa."); finish(b); }
        }
    }

    private void deposit(Bot b, Player owner) {
        if (b.workBlock == null || !(b.workBlock.getState(false) instanceof Container c)) { finish(b); return; }
        if (!reach(b, b.workBlock.getLocation().add(0.5, 0.5, 0.5), 4)) return;
        if (mayUse(owner, b.workBlock)) {
            for (int i = 0; i < Bot.STORAGE; i++) {
                ItemStack it = b.get(i);
                if (Bot.empty(it) || Gear.isGear(it.getType()) || it.getType().isEdible()) continue;
                Map<Integer, ItemStack> left = c.getInventory().addItem(it.clone());
                b.inv.setItem(i, left.isEmpty() ? null : left.values().iterator().next());
            }
        }
        finish(b);
    }

    /** Crafting z przedmiotow bota. Zwraca false, gdy brakuje skladnikow lub stolu. */
    public boolean craft(Bot b, Material result) {
        if (!b.alive()) return false;
        for (Recipe r : Bukkit.getRecipesFor(new ItemStack(result))) {
            List<RecipeChoice> need = new ArrayList<>();
            boolean large;
            if (r instanceof ShapedRecipe s) {
                for (String row : s.getShape())
                    for (char ch : row.toCharArray()) {
                        RecipeChoice c = s.getChoiceMap().get(ch);
                        if (c != null) need.add(c);
                    }
                large = s.getShape().length > 2 || s.getShape()[0].length() > 2;
            } else if (r instanceof ShapelessRecipe s) {
                need.addAll(s.getChoiceList());
                large = need.size() > 4;
            } else continue;
            if (large && !tableNearby(b)) continue;
            int[] used = new int[Bot.STORAGE];
            boolean ok = true;
            for (RecipeChoice c : need) {
                boolean found = false;
                for (int i = 0; i < Bot.STORAGE && !found; i++) {
                    ItemStack it = b.get(i);
                    if (!Bot.empty(it) && it.getAmount() > used[i] && c.test(it)) { used[i]++; found = true; }
                }
                ok &= found;
            }
            if (!ok) continue;
            for (int i = 0; i < Bot.STORAGE; i++) {
                if (used[i] == 0) continue;
                Material m = b.get(i).getType();
                int n = used[i];
                b.take(i, n);
                if (m == Material.MILK_BUCKET) b.store(new ItemStack(Material.BUCKET, n));
            }
            ItemStack rest = b.store(r.getResult());
            if (rest != null) b.entity.getWorld().dropItemNaturally(b.entity.getLocation(), rest);
            return true;
        }
        return false;
    }

    private boolean tableNearby(Bot b) {
        Block o = b.entity.getLocation().getBlock();
        for (int x = -4; x <= 4; x++)
            for (int y = -2; y <= 2; y++)
                for (int z = -4; z <= 4; z++)
                    if (o.getRelative(x, y, z).getType() == Material.CRAFTING_TABLE) return true;
        return false;
    }
}
```

## src/main/java/pl/bbt/Formation.java

```java
package pl.bbt;

import org.bukkit.Location;
import org.bukkit.util.Vector;

public enum Formation {
    LINE("Linia"), V("V"), CIRCLE("Koło"), SQUARE("Kwadrat"), COLUMNS("Dwie kolumny"), FILE("Jeden za drugim");

    public final String label;

    Formation(String label) { this.label = label; }

    /** Pozycja i-tego bota (z n) wzgledem wlasciciela. */
    public Location slot(Location owner, int i, int n, double s) {
        double right = 0, back = 0;
        switch (this) {
            case LINE -> { right = (i - (n - 1) / 2.0) * s; back = s; }
            case V -> { int k = i / 2 + 1; right = (i % 2 == 0 ? -k : k) * s; back = k * s; }
            case CIRCLE -> {
                double a = 2 * Math.PI * i / Math.max(1, n);
                double r = Math.max(s, n * s / (2 * Math.PI));
                right = Math.cos(a) * r; back = Math.sin(a) * r;
            }
            case SQUARE -> {
                int side = (int) Math.ceil(Math.sqrt(n));
                right = (i % side - (side - 1) / 2.0) * s; back = (i / side + 1) * s;
            }
            case COLUMNS -> { right = (i % 2 == 0 ? -0.5 : 0.5) * s; back = (i / 2 + 1) * s; }
            case FILE -> back = (i + 1) * s;
        }
        double yaw = Math.toRadians(owner.getYaw());
        Vector forward = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        Vector side = new Vector(-forward.getZ(), 0, forward.getX());
        return owner.clone().add(side.multiply(right)).add(forward.multiply(-back));
    }
}
```

## src/main/java/pl/bbt/Gear.java

```java
package pl.bbt;

import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Ocena i dobor wyposazenia. */
public final class Gear {
    private Gear() {}

    private static int tier(Material m) {
        String n = m.name();
        if (n.startsWith("NETHERITE")) return 6;
        if (n.startsWith("DIAMOND")) return 5;
        if (n.startsWith("IRON")) return 4;
        if (n.startsWith("COPPER") || n.startsWith("CHAINMAIL")) return 3;
        if (n.startsWith("STONE") || n.startsWith("TURTLE")) return 2;
        return 1;
    }

    public static double weapon(ItemStack i) {
        if (Bot.empty(i)) return 0;
        String n = i.getType().name();
        int t = tier(i.getType());
        double base = 0;
        if (n.endsWith("_SWORD")) base = 3.5 + t * 0.75;
        else if (n.endsWith("_AXE")) base = 4 + t * 0.7;
        return base == 0 ? 0 : base + 0.5 * i.getEnchantmentLevel(Enchantment.SHARPNESS);
    }

    public static double armor(ItemStack i) {
        if (Bot.empty(i) || armorSlot(i.getType()) < 0) return 0;
        return tier(i.getType()) * 10 + i.getEnchantmentLevel(Enchantment.PROTECTION);
    }

    public static int armorSlot(Material m) {
        String n = m.name();
        if (n.endsWith("_HELMET")) return Bot.HEAD;
        if (n.endsWith("_CHESTPLATE") || m == Material.ELYTRA) return Bot.CHEST;
        if (n.endsWith("_LEGGINGS")) return Bot.LEGS;
        if (n.endsWith("_BOOTS")) return Bot.FEET;
        return -1;
    }

    public static boolean isGear(Material m) {
        String n = m.name();
        return armorSlot(m) >= 0 || n.endsWith("_SWORD") || n.endsWith("_AXE") || n.endsWith("_PICKAXE")
                || n.endsWith("_SHOVEL") || m == Material.BOW || m == Material.CROSSBOW
                || m == Material.SHIELD || m.name().endsWith("ARROW");
    }

    public static void equipBest(Bot b) {
        for (int i = 0; i < Bot.STORAGE; i++) {
            ItemStack it = b.get(i);
            if (Bot.empty(it)) continue;
            int slot = armorSlot(it.getType());
            if (slot >= 0 && armor(it) > armor(b.get(slot))) b.swap(i, slot);
            else if (it.getType() == Material.SHIELD && Bot.empty(b.get(Bot.OFF))) b.swap(i, Bot.OFF);
        }
        holdWeapon(b);
    }

    public static void holdWeapon(Bot b) {
        int best = -1;
        double score = weapon(b.get(Bot.HAND));
        for (int i = 0; i < Bot.STORAGE; i++) {
            if (weapon(b.get(i)) > score) { score = weapon(b.get(i)); best = i; }
        }
        if (best >= 0) b.swap(best, Bot.HAND);
    }

    /** Predkosc narzedzia wobec bloku; 1 = reka. */
    public static double speed(ItemStack tool) {
        if (Bot.empty(tool)) return 1;
        String n = tool.getType().name();
        if (n.startsWith("GOLDEN")) return 12;
        return switch (tier(tool.getType())) { case 6 -> 9; case 5 -> 8; case 4 -> 6; case 3 -> 5; case 2 -> 4; default -> 2; };
    }

    public static EquipmentSlot slotOf(int i) {
        return switch (i) {
            case Bot.HEAD -> EquipmentSlot.HEAD;
            case Bot.CHEST -> EquipmentSlot.CHEST;
            case Bot.LEGS -> EquipmentSlot.LEGS;
            case Bot.FEET -> EquipmentSlot.FEET;
            case Bot.OFF -> EquipmentSlot.OFF_HAND;
            default -> EquipmentSlot.HAND;
        };
    }
}
```

## src/main/java/pl/bbt/Gui.java

```java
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
                {"smelt", null, "Przepal w piecu", "FURNACE"}, {"deposit", null, "Odłóż do skrzyni", "CHEST"}};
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
```

## src/main/java/pl/bbt/Listeners.java

```java
package pl.bbt;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.function.Consumer;

public final class Listeners implements Listener {
    private final BBTPlugin plugin;

    public Listeners(BBTPlugin plugin) { this.plugin = plugin; }

    @EventHandler public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.bots().load(p.getUniqueId());
        plugin.bots().of(p.getUniqueId()).forEach(b -> plugin.bots().spawn(b, p.getLocation()));
    }

    @EventHandler public void quit(PlayerQuitEvent e) {
        var id = e.getPlayer().getUniqueId();
        plugin.gui().prompts.remove(id);
        plugin.bots().of(id).forEach(plugin.bots()::closeViewers);
        plugin.bots().save(id);
        plugin.bots().of(id).forEach(plugin.bots()::despawn);
    }

    @EventHandler(priority = EventPriority.LOWEST) public void chat(AsyncChatEvent e) {
        Consumer<String> answer = plugin.gui().prompts.remove(e.getPlayer().getUniqueId());
        if (answer == null) return;
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        if (!text.equalsIgnoreCase("anuluj")) Bukkit.getScheduler().runTask(plugin, () -> answer.accept(text));
    }

    @EventHandler public void click(InventoryClickEvent e) {
        var holder = e.getView().getTopInventory().getHolder();
        if (holder instanceof Gui.Menu menu) {
            e.setCancelled(true);
            var action = menu.actions.get(e.getRawSlot());
            // otwieranie innego okna dopiero w nastepnym ticku
            if (action != null && e.getWhoClicked() instanceof Player p)
                Bukkit.getScheduler().runTask(plugin, () -> action.accept(p));
        } else if (holder instanceof BotManager.BotHolder h) {
            if (!e.getWhoClicked().getUniqueId().equals(h.bot.owner) || h.bot.dead
                    || (e.getRawSlot() >= 42 && e.getRawSlot() < 45)) e.setCancelled(true);
            else Bukkit.getScheduler().runTask(plugin, () -> plugin.bots().sync(h.bot));
        }
    }

    @EventHandler public void drag(InventoryDragEvent e) {
        var holder = e.getView().getTopInventory().getHolder();
        if (holder instanceof Gui.Menu) e.setCancelled(true);
        else if (holder instanceof BotManager.BotHolder h) {
            if (e.getRawSlots().stream().anyMatch(s -> s >= 42 && s < 45)) e.setCancelled(true);
            else Bukkit.getScheduler().runTask(plugin, () -> plugin.bots().sync(h.bot));
        }
    }

    @EventHandler public void interact(PlayerInteractEntityEvent e) {
        Bot b = plugin.bots().byEntity(e.getRightClicked());
        if (b == null) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND && e.getPlayer().getUniqueId().equals(b.owner)) plugin.gui().panel(e.getPlayer(), b);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void damage(EntityDamageEvent e) {
        Bot b = plugin.bots().byEntity(e.getEntity());
        LivingEntity attacker = null;
        if (e instanceof EntityDamageByEntityEvent by) {
            Entity d = by.getDamager();
            if (d instanceof Projectile pr && pr.getShooter() instanceof LivingEntity s) attacker = s;
            else if (d instanceof LivingEntity l) attacker = l;
            // sojusznicy nie dostaja od botow (takze strzalami)
            if (attacker != null) {
                Bot source = plugin.bots().byEntity(attacker);
                if (source != null && plugin.brain().isAlly(source, e.getEntity())) { e.setCancelled(true); return; }
            }
        }
        if (b != null) {
            if (attacker != null) {
                if (attacker.getUniqueId().equals(b.owner) && !plugin.getConfig().getBoolean("owner-can-hurt-bots")) {
                    e.setCancelled(true);
                    return;
                }
                long now = plugin.tickCount();
                ItemStack shield = b.get(Bot.OFF);
                boolean front = attacker.getLocation().toVector().subtract(b.entity.getLocation().toVector())
                        .dot(b.entity.getLocation().getDirection()) > 0;
                if (!Bot.empty(shield) && shield.getType() == org.bukkit.Material.SHIELD && front
                        && now >= b.shieldDisabledUntil && Math.random() < 0.5) {
                    e.setCancelled(true);
                    b.entity.getWorld().playSound(b.entity.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1, 1);
                    b.inv.setItem(Bot.OFF, shield.damage(Math.max(1, (int) e.getDamage()), b.entity));
                    var held = attacker.getEquipment();
                    if (held != null && held.getItemInMainHand().getType().name().endsWith("_AXE")) b.shieldDisabledUntil = now + 100;
                }
                if (!plugin.brain().isAlly(b, attacker) && b.task != Bot.Task.STOP && b.target == null) b.target = attacker;
                if (e.isCancelled()) return;
            }
            // zuzycie zbroi
            if (attacker != null) for (int i = Bot.HEAD; i <= Bot.FEET; i++) {
                ItemStack a = b.get(i);
                if (!Bot.empty(a)) b.inv.setItem(i, a.damage(1, b.entity));
            }
            return;
        }
        // wlasciciel atakuje lub jest atakowany
        if (attacker == null || !(e.getEntity() instanceof LivingEntity victim)) return;
        if (attacker instanceof Player p && plugin.bots().byEntity(p) == null) assist(p, victim);
        if (victim instanceof Player p && plugin.bots().byEntity(p) == null) assist(p, attacker);
    }

    private void assist(Player owner, LivingEntity target) {
        if (!plugin.bots().settings(owner.getUniqueId()).assist) return;
        for (Bot b : plugin.bots().of(owner.getUniqueId())) {
            if (b.alive() && b.target == null && (b.task == Bot.Task.FOLLOW || b.task == Bot.Task.DEFEND)
                    && !plugin.brain().isAlly(b, target)) b.target = target;
        }
    }

    @EventHandler public void death(EntityDeathEvent e) {
        Bot b = plugin.bots().byEntity(e.getEntity());
        if (b == null) return;
        if (e instanceof PlayerDeathEvent death) death.deathMessage(null);
        e.getDrops().clear();            // przedmioty wypadaja tylko z b.inv
        e.setDroppedExp(0);
        plugin.bots().died(b);
    }

    // boty nie podnosza nic same - tylko na rozkaz (Brain.collect)
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent e) {
        Bot b = plugin.bots().byEntity(e.getEntity());
        if (b != null && !b.picking) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void arrowPickup(PlayerPickupArrowEvent e) {
        if (plugin.bots().byEntity(e.getPlayer()) != null) e.setCancelled(true);
    }

    @EventHandler public void portal(EntityPortalEvent e) {
        if (plugin.bots().byEntity(e.getEntity()) != null) e.setCancelled(true);
    }
}
```

## src/main/java/pl/bbt/Navigator.java

```java
package pl.bbt;

import org.bukkit.Location;

/** Ruch przez pathfinding Citizens. */
public final class Navigator {
    /** Wywolywane co tick. */
    public void move(Bot b, long now) {
        if (!b.alive()) return;
        var nav = b.npc.getNavigator();
        Location at = b.entity.getLocation();
        if (b.destination == null || at.getWorld() != b.destination.getWorld()
                || at.distanceSquared(b.destination) < 0.25) {
            if (nav.isNavigating()) nav.cancelNavigation();
            return;
        }
        if (now >= b.nextStuck) {
            b.nextStuck = now + 20;
            double distance = at.distance(b.destination);
            b.stuck = Math.abs(b.lastDistance - distance) < 0.3 && distance > 2 ? b.stuck + 1 : 0;
            b.lastDistance = distance;
        }
        if (now < b.nextPath) return;
        b.nextPath = now + 10;
        Location current = nav.isNavigating() ? nav.getTargetAsLocation() : null;
        if (current == null || current.getWorld() != b.destination.getWorld()
                || current.distanceSquared(b.destination) > 0.5) nav.setTarget(b.destination.clone());
    }

    public static void face(Bot b, Location to) {
        b.npc.faceLocation(to);
    }
}
```

## src/main/java/pl/bbt/Orders.java

```java
package pl.bbt;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.Furnace;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.util.*;

/** Wspolne wykonanie rozkazow dla GUI i komend. */
public final class Orders {
    private Orders() {}

    public static void give(BBTPlugin plugin, Player p, List<Bot> bots, String order, String arg) {
        if (bots.isEmpty()) { p.sendMessage("§cNie masz botów (lub wybór jest pusty)."); return; }
        Set<Material> wanted = new HashSet<>();
        Block look = p.getTargetBlockExact(32);
        LivingEntity victim = null;
        switch (order) {
            case "follow", "stop", "return", "defend", "collect" -> {}
            case "summon" -> {}
            case "attack" -> {
                if (!(p.getTargetEntity(48) instanceof LivingEntity l)) { p.sendMessage("§cSpójrz na cel."); return; }
                victim = l;
            }
            case "wood" -> wanted.addAll(Tag.LOGS.getValues());
            case "mine" -> {
                String what = arg == null ? "diamond" : arg.toLowerCase(Locale.ROOT);
                for (String n : new String[]{what, what + "_ore", "deepslate_" + what + "_ore", "nether_" + what + "_ore"}) {
                    Material m = Material.matchMaterial(n);
                    if (m != null && m.isBlock()) wanted.add(m);
                }
                // "diamond" nie jest blokiem, "diamond_ore" juz tak
                if (wanted.isEmpty()) { p.sendMessage("§cNieznany blok: " + what); return; }
            }
            case "build" -> { if (look == null) { p.sendMessage("§cSpójrz na blok."); return; } }
            case "smelt" -> {
                if (look == null || !(look.getState(false) instanceof Furnace)) { p.sendMessage("§cSpójrz na piec."); return; }
            }
            case "deposit" -> {
                if (look == null || !(look.getState(false) instanceof Container)) { p.sendMessage("§cSpójrz na skrzynię."); return; }
            }
            default -> { p.sendMessage("§cNieznany rozkaz."); return; }
        }
        boolean builderChosen = false;
        for (Bot b : bots) {
            if (!b.alive()) continue;
            b.target = null;
            b.workBlock = null;
            b.destination = null;
            b.nextPath = 0;
            b.unreachable.clear();
            b.buildQueue.clear();
            b.stuck = 0;
            switch (order) {
                case "follow" -> b.task = Bot.Task.FOLLOW;
                case "stop" -> b.task = Bot.Task.STOP;
                case "return" -> b.task = Bot.Task.RETURN;
                case "defend" -> b.task = Bot.Task.DEFEND;
                case "summon" -> { b.entity.teleport(p.getLocation()); b.task = Bot.Task.FOLLOW; }
                case "attack" -> {
                    if (plugin.brain().isAlly(b, victim)) continue;
                    b.task = Bot.Task.ATTACK;
                    b.target = victim;
                }
                case "collect" -> { b.task = Bot.Task.COLLECT; b.collectMode = arg == null ? "all" : arg.toLowerCase(Locale.ROOT); }
                case "mine", "wood" -> { b.task = order.equals("mine") ? Bot.Task.MINE : Bot.Task.WOOD; b.wanted = new HashSet<>(wanted); }
                case "build" -> {
                    if (builderChosen) continue;    // jeden budowniczy na schemat
                    if (!plugin.brain().loadSchematic(b, arg == null ? "platform" : arg, look.getRelative(0, 1, 0))) {
                        p.sendMessage("§cBrak lub błędny schemat.");
                        return;
                    }
                    builderChosen = true;
                    b.task = Bot.Task.BUILD;
                }
                case "smelt" -> { b.task = Bot.Task.SMELT; b.workBlock = look; }
                case "deposit" -> { b.task = Bot.Task.DEPOSIT; b.workBlock = look; }
                default -> {}
            }
        }
        p.sendMessage("§aRozkaz wydany: " + order);
    }
}
```

## README.md

````markdown
# BBT – Bot Battle Team (Paper 1.21.11, Java 21)

**Stan: kod nie był kompilowany ani testowany na serwerze.** Przy pierwszym buildzie mogą wyjść błędy.

## Budowanie BBT.jar
- GitHub: wrzuć zawartość folderu do nowego repozytorium (razem z `.github`), zakładka Actions > Build BBT > pobierz artefakt `BBT`.
- Lokalnie (JDK 21 i Gradle 8.14): `gradle build`, plik w `build/libs/BBT.jar`.

## Instalacja
Skopiuj `BBT.jar` do `plugins/` i uruchom serwer. Wymaga pluginu **Citizens** w wersji obsługującej 1.21.11 (wrzuć go do `plugins/` razem z BBT).

## Komendy
`/bbt` (GUI), `add`, `remove [id]`, `list`, `follow`, `stop`, `summon`, `select all|1,2,3`,
`formation line|v|circle|square|columns|file`, `spacing 1-8`, `nick <id> <nick>`, `skin <id> <konto>`,
`command attack|defend|return|wood|smelt|deposit`, `command collect all|food|gear`,
`command mine diamond|iron|gold|<blok>`, `command build <schemat>`, `craft <przedmiot>`,
`ally <gracz>`, `reload`.

## Uprawnienia
`bbt.use` (wszyscy), `bbt.admin` (reload), `bbt.limit.bypass` (bez limitu).

## Architektura
BotManager (dane, encje, zapis), Brain (AI), Navigator (pathfinding Citizens), Orders, Gui, Listeners.
Bot to NPC Citizens typu gracz (w osobnym rejestrze, bez zapisu w saves.yml); prawdziwym ekwipunkiem jest inwentarz pluginu, encja pokazuje jego kopię.

## Ograniczenia
- Kopanie: tylko odsłonięte bloki w zasięgu; boty nie drążą tuneli i nie budują wież do wysokich drzew.
- Budowanie: własny format YAML (nie .schem), jeden budowniczy, domyślne ustawienie bloków.
- Crafting: jeden przepis naraz, bez automatycznego wytwarzania półproduktów.
- Boty nie otwierają drzwi i nie przechodzą przez portale (teleportują się do właściciela).
- Blok tarczą to 50% szans z przodu, bez animacji blokowania.
- Gracze mogą ranić boty tylko tam, gdzie włączone jest PvP.
- Ataki botów na graczy: wtyczki ochrony terenu mogą ich nie rozpoznawać; w razie potrzeby `allow-pvp: false`.
- Po twardym crashu serwera stan cofa się do ostatniego zapisu, co może zduplikować przedmioty.
````
