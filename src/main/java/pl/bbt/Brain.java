package pl.bbt;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.FoodProperties;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.*;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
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
import java.util.Comparator;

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
        if (switch (b.task) {
            case STOP, MINE, WOOD, BUILD, TUNNEL, FARM, PATROL, FISH -> false;
            case DEPOSIT -> b.resume == null;
            default -> true;
        }) {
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
        if (b.target == null && b.task == Bot.Task.DEFEND) b.target = nearestHostile(b, owner.getLocation());
        if (b.target == null && b.task == Bot.Task.PATROL) b.target = nearestHostile(b, b.entity.getLocation());
        if (b.target != null) fight(b, s);
        else work(b, owner, s);
        plugin.bots().sync(b);
    }

    private Location slot(Bot b, Player owner, BotManager.Settings s) {
        List<Bot> group = plugin.bots().of(b.owner).stream().filter(o -> !o.dead && o.formation == b.formation).toList();
        return b.formation.slot(owner.getLocation(), Math.max(0, group.indexOf(b)), group.size(), s.spacing);
    }

    void finish(Bot b) {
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

    private LivingEntity nearestHostile(Bot b, Location center) {
        return center.getNearbyEntitiesByType(Monster.class, 12).stream()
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
            double dmg = (Math.max(1, Gear.weapon(weapon)) + (b.role == Bot.Role.WARRIOR ? 2 : 0)) * plugin.getConfig().getDouble("damage-multiplier");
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
        boolean gathers = switch (b.task) { case MINE, WOOD, COLLECT, TUNNEL, FARM, FISH -> true; default -> false; };
        if (gathers && s.chest != null && s.chest.getWorld() == b.entity.getWorld() && b.full()) {
            b.resume = b.task;
            b.task = Bot.Task.DEPOSIT;
            b.workBlock = s.chest.getBlock();
        }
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
            case TUNNEL, FARM, PATROL, FISH -> plugin.extras().run(b, owner, s);
        }
    }

    boolean reach(Bot b, Location target, double range) {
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
        int result = dig(b, owner, block);
        if (result != 0) b.workBlock = null;
        if (result < 0) b.unreachable.add(block);
    }

    /** 0 = jeszcze kopie, 1 = wykopany, -1 = nie da sie. */
    int dig(Bot b, Player owner, Block block) {
        if (!block.equals(b.digging)) { b.digging = block; b.workTicks = 0; }
        if (block.getType().getHardness() < 0) return -1;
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
            return -1;
        }
        Navigator.face(b, block.getLocation().add(0.5, 0, 0.5));
        b.entity.swingMainHand();
        b.workTicks += Math.max(1, plugin.getConfig().getInt("ai-interval-ticks"));
        double needed = block.getType().getHardness() * (best >= 0 ? 30 / speed : (correct ? 30 : 100)) / b.speedBonus();
        if (b.workTicks < needed) return 0;
        b.digging = null;
        if (!new BlockBreakEvent(block, owner).callEvent()) return -1;
        Collection<ItemStack> drops = block.getDrops(tool, b.entity);
        Location at = block.getLocation().add(0.5, 0.5, 0.5);
        block.setType(Material.AIR);
        for (ItemStack d : drops) {
            ItemStack rest = b.store(d);
            if (rest != null) at.getWorld().dropItemNaturally(at, rest);
        }
        if (best >= 0) b.inv.setItem(Bot.HAND, tool.damage(1, b.entity));
        plugin.bots().addXp(b, 1);
        return 1;
    }

    public boolean loadSchematic(Bot b, String name, Block origin) {
        if (!name.matches("[A-Za-z0-9_-]+")) return false;
        File dir = new File(plugin.getDataFolder(), "schematics");
        File schem = new File(dir, name + ".schem"), yml = new File(dir, name + ".yml");
        List<Schematics.Part> parts = new ArrayList<>();
        try {
            if (schem.exists()) parts = Schematics.load(schem);
            else if (yml.exists()) {
                for (String line : YamlConfiguration.loadConfiguration(yml).getStringList("blocks")) {
                    String[] p = line.split(",");
                    Material m = p.length == 4 ? Material.matchMaterial(p[3].trim()) : null;
                    if (m == null || !m.isBlock()) continue;
                    parts.add(new Schematics.Part(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()),
                            Integer.parseInt(p[2].trim()), m.createBlockData()));
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            plugin.getLogger().warning("Schemat " + name + ": " + e.getMessage());
            return false;
        }
        // najpierw pelne bloki od dolu, potem pochodnie, drzwi itp.
        parts.sort(Comparator.<Schematics.Part>comparingInt(p -> p.data().getMaterial().isSolid() ? 0 : 1)
                .thenComparingInt(Schematics.Part::y));
        b.buildQueue.clear();
        for (Schematics.Part p : parts)
            b.buildQueue.add(Map.entry(origin.getRelative(p.x(), p.y(), p.z()), p.data()));
        return !b.buildQueue.isEmpty();
    }

    /** Ile przedmiotow kosztuje blok; 0 = druga polowa drzwi, lozka lub rosliny. */
    private static int cost(BlockData data) {
        if (data instanceof Bed bed) return bed.getPart() == Bed.Part.HEAD ? 0 : 1;
        if (data instanceof Bisected half && !(data instanceof Stairs) && !(data instanceof TrapDoor))
            return half.getHalf() == Bisected.Half.TOP ? 0 : 1;
        if (data instanceof Slab slab && slab.getType() == Slab.Type.DOUBLE) return 2;
        return 1;
    }

    private void build(Bot b, Player owner) {
        var next = b.buildQueue.peek();
        if (next == null) { owner.sendMessage("§a" + b.nick + ": budowa zakończona."); finish(b); return; }
        Block block = next.getKey();
        BlockData data = next.getValue();
        Material item = data.getPlacementMaterial();
        if (!block.isReplaceable() || !item.isItem() || item.isAir()) { b.buildQueue.poll(); return; }
        int cost = cost(data);
        int have = 0, slot = -1;
        for (int i = 0; i < Bot.STORAGE; i++) {
            ItemStack it = b.get(i);
            if (!Bot.empty(it) && it.getType() == item) { have += it.getAmount(); slot = i; }
        }
        if (have < cost) { restock(b, owner, item); return; }
        if (!reach(b, block.getLocation().add(0.5, 0.5, 0.5), 5)) {
            if (b.stuck >= 3) { b.buildQueue.poll(); b.stuck = 0; }
            return;
        }
        if (plugin.tickCount() < b.waitUntil) return;
        b.waitUntil = plugin.tickCount() + 8;
        BlockState before = block.getState();
        ItemStack hand = b.get(slot).clone();
        block.setBlockData(data, false);
        if (!new BlockPlaceEvent(block, before, block.getRelative(BlockFace.DOWN), hand, owner, true, EquipmentSlot.HAND).callEvent()) {
            before.update(true, false);
        } else {
            for (int n = 0; n < cost; n++) b.take(b.find(i -> i.getType() == item), 1);
            b.entity.swingMainHand();
        }
        b.buildQueue.poll();
    }

    /** Bierze brakujace bloki ze skrzyni ustawionej przez /bbt chest. */
    private void restock(Bot b, Player owner, Material item) {
        Location chest = plugin.bots().settings(b.owner).chest;
        if (chest == null || chest.getWorld() != b.entity.getWorld()
                || !(chest.getBlock().getState(false) instanceof Container c)) {
            owner.sendMessage("§e" + b.nick + ": brakuje " + item + ". Ustaw skrzynię: /bbt chest");
            finish(b);
            return;
        }
        if (!reach(b, chest.clone().add(0.5, 0.5, 0.5), 4)) {
            if (b.stuck >= 3) { owner.sendMessage("§e" + b.nick + ": nie mogę dojść do skrzyni."); finish(b); }
            return;
        }
        if (!mayUse(owner, chest.getBlock())) { finish(b); return; }
        var inv = c.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (Bot.empty(it) || it.getType() != item) continue;
            inv.setItem(i, b.store(it));      // reszta, ktora sie nie zmiescila, wraca
            return;
        }
        owner.sendMessage("§e" + b.nick + ": w skrzyni nie ma już " + item);
        finish(b);
    }

    boolean mayUse(Player owner, Block block) {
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
            boolean keptFood = false, keptSeeds = false;
            for (int i = 0; i < Bot.STORAGE; i++) {
                ItemStack it = b.get(i);
                if (Bot.empty(it) || Gear.isGear(it.getType()) || it.getType() == Material.FISHING_ROD) continue;
                if (it.getType().isEdible() && !keptFood) { keptFood = true; continue; }
                if (it.getType() == Material.WHEAT_SEEDS && !keptSeeds) { keptSeeds = true; continue; }
                Map<Integer, ItemStack> left = c.getInventory().addItem(it.clone());
                b.inv.setItem(i, left.isEmpty() ? null : left.values().iterator().next());
            }
        }
        Bot.Task back = b.resume;
        b.resume = null;
        if (back != null && !b.full()) {
            b.task = back;
            b.workBlock = null;
        } else {
            if (back != null) owner.sendMessage("§e" + b.nick + ": skrzynia pełna lub niedostępna.");
            finish(b);
        }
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
