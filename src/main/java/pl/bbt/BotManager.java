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
        public Location chest;
        public final List<Location> patrol = new ArrayList<>();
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
        npc.data().set(NPC.Metadata.PICKUP_ITEMS, true);      // kontrolowane w Listeners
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
            max.setBaseValue(plugin.getConfig().getDouble("health") + b.level());
            living.setHealth(Math.max(1, Math.min(b.health, max.getValue())));
        }
        sync(b);
    }

    public void addXp(Bot b, int amount) {
        int before = b.level();
        b.xp += amount;
        if (b.level() == before || !b.alive()) return;
        AttributeInstance max = b.entity.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) max.setBaseValue(plugin.getConfig().getDouble("health") + b.level());
        Player p = Bukkit.getPlayer(b.owner);
        if (p != null) p.sendMessage("§a" + b.nick + " ma poziom " + b.level());
    }

    private static String text(Location l) {
        return l == null || l.getWorld() == null ? null
                : l.getWorld().getName() + "," + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }

    private static Location parse(String s) {
        if (s == null) return null;
        String[] p = s.split(",");
        var world = Bukkit.getWorld(p[0]);
        return world == null ? null : new Location(world, Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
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
        s.chest = parse(y.getString("chest"));
        for (String point : y.getStringList("patrol")) {
            Location l = parse(point);
            if (l != null) s.patrol.add(l);
        }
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
            b.role = Bot.Role.valueOf(c.getString("role", "NONE"));
            b.xp = c.getInt("xp");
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
        y.set("chest", text(s.chest));
        y.set("patrol", s.patrol.stream().map(BotManager::text).filter(Objects::nonNull).toList());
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
            y.set(k + "role", b.role.name());
            y.set(k + "xp", b.xp);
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
