package pl.bbt;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Tunele, farma, patrol i lowienie. */
public final class Extras {
    private static final Map<Material, Material> SEEDS = Map.of(Material.WHEAT, Material.WHEAT_SEEDS,
            Material.CARROTS, Material.CARROT, Material.POTATOES, Material.POTATO,
            Material.BEETROOTS, Material.BEETROOT_SEEDS);
    private static final BlockFace[] SIDES = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH,
            BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private final BBTPlugin plugin;

    public Extras(BBTPlugin plugin) { this.plugin = plugin; }

    public void run(Bot b, Player owner, BotManager.Settings s) {
        switch (b.task) {
            case TUNNEL -> tunnel(b, owner);
            case FARM -> farm(b, owner);
            case PATROL -> patrol(b, s);
            case FISH -> fish(b, owner);
            default -> {}
        }
    }

    private void stop(Bot b, Player owner, String why) {
        owner.sendMessage("§e" + b.nick + ": " + why);
        plugin.brain().finish(b);
    }

    private static boolean liquid(Block block) {
        for (BlockFace face : SIDES) {
            Material m = block.getRelative(face).getType();
            if (m == Material.LAVA || m == Material.WATER) return true;
        }
        return false;
    }

    private void tunnel(Bot b, Player owner) {
        if (b.tunnelAt == null || b.tunnelAt.getWorld() != b.entity.getWorld()) { plugin.brain().finish(b); return; }
        Location here = b.tunnelAt.getLocation().add(0.5, 0, 0.5);
        if (b.entity.getLocation().distanceSquared(here) > 2.5) {
            b.destination = here;
            if (b.stuck >= 3) stop(b, owner, "nie mogę dojść do tunelu.");
            return;
        }
        b.destination = null;
        for (Block side : new Block[]{b.tunnelAt, b.tunnelAt.getRelative(BlockFace.UP)}) {
            for (BlockFace face : SIDES) {
                Block ore = side.getRelative(face);
                if (ore.getType().name().endsWith("_ORE") && !b.unreachable.contains(ore)) {
                    if (plugin.brain().dig(b, owner, ore) < 0) b.unreachable.add(ore);
                    return;
                }
            }
        }
        if (b.tunnelLeft <= 0) { stop(b, owner, "tunel gotowy."); return; }
        Block feet = b.tunnelAt.getRelative(b.tunnelDir), head = feet.getRelative(BlockFace.UP);
        if (liquid(feet) || liquid(head) || !feet.getRelative(BlockFace.DOWN).getType().isSolid()) {
            stop(b, owner, "przede mną woda, lawa albo przepaść. Przerywam.");
            return;
        }
        for (Block block : new Block[]{head, feet}) {
            if (block.isPassable()) continue;
            if (plugin.brain().dig(b, owner, block) < 0) stop(b, owner, "nie mogę kopać dalej.");
            return;
        }
        b.tunnelAt = feet;
        b.tunnelLeft--;
        b.stuck = 0;
    }

    private void farm(Bot b, Player owner) {
        Block origin = b.entity.getLocation().getBlock();
        int r = plugin.getConfig().getInt("work-radius");
        if (b.workBlock == null || !ripe(b.workBlock)) {
            if (plugin.tickCount() < b.nextSearch) return;
            b.nextSearch = plugin.tickCount() + 20;
            b.workBlock = null;
            double best = Double.MAX_VALUE;
            for (int x = -r; x <= r; x++)
                for (int y = -3; y <= 3; y++)
                    for (int z = -r; z <= r; z++) {
                        Block c = origin.getRelative(x, y, z);
                        double d = x * x + y * y + z * z;
                        if (d < best && ripe(c) && !b.unreachable.contains(c)) { best = d; b.workBlock = c; }
                    }
            b.destination = null;
            return;     // czeka, az cos dojrzeje
        }
        Block crop = b.workBlock;
        if (!plugin.brain().reach(b, crop.getLocation().add(0.5, 0.5, 0.5), 3)) {
            if (b.stuck >= 3) { b.unreachable.add(crop); b.workBlock = null; b.stuck = 0; }
            return;
        }
        b.workBlock = null;
        if (!new BlockBreakEvent(crop, owner).callEvent()) { b.unreachable.add(crop); return; }
        Material type = crop.getType();
        var drops = crop.getDrops();
        crop.setType(Material.AIR);
        b.entity.swingMainHand();
        for (ItemStack drop : drops) {
            ItemStack rest = b.store(drop);
            if (rest != null) crop.getWorld().dropItemNaturally(crop.getLocation(), rest);
        }
        if (b.role == Bot.Role.FARMER && ThreadLocalRandom.current().nextInt(4) == 0) b.store(new ItemStack(SEEDS.get(type)));
        int seed = b.find(i -> i.getType() == SEEDS.get(type));
        if (seed >= 0) { b.take(seed, 1); crop.setType(type); }
        plugin.bots().addXp(b, 1);
    }

    private static boolean ripe(Block block) {
        return SEEDS.containsKey(block.getType()) && block.getBlockData() instanceof Ageable a && a.getAge() == a.getMaximumAge();
    }

    private void patrol(Bot b, BotManager.Settings s) {
        if (s.patrol.isEmpty()) { plugin.brain().finish(b); return; }
        Location point = s.patrol.get(b.patrolIndex % s.patrol.size()).clone().add(0.5, 0, 0.5);
        if (point.getWorld() != b.entity.getWorld()) { b.patrolIndex++; return; }
        b.destination = point;
        if (b.entity.getLocation().distanceSquared(point) < 4 || b.stuck >= 3) { b.patrolIndex++; b.stuck = 0; }
    }

    private void fish(Bot b, Player owner) {
        int rod = b.find(i -> i.getType() == Material.FISHING_ROD);
        if (rod < 0) { stop(b, owner, "potrzebuję wędki."); return; }
        Block water = null;
        Block origin = b.entity.getLocation().getBlock();
        for (int x = -4; x <= 4 && water == null; x++)
            for (int y = -2; y <= 0 && water == null; y++)
                for (int z = -4; z <= 4 && water == null; z++)
                    if (origin.getRelative(x, y, z).getType() == Material.WATER) water = origin.getRelative(x, y, z);
        if (water == null) { stop(b, owner, "nie ma wody obok."); return; }
        if (rod != Bot.HAND) b.swap(rod, Bot.HAND);
        b.destination = null;
        Navigator.face(b, water.getLocation().add(0.5, 1, 0.5));
        long now = plugin.tickCount();
        long wait = ThreadLocalRandom.current().nextInt(300, 600);
        if (b.role == Bot.Role.FISHER) wait /= 2;
        if (b.waitUntil == 0) {
            b.entity.swingMainHand();
            b.waitUntil = now + wait;
        } else if (now >= b.waitUntil) {
            b.waitUntil = 0;
            b.store(new ItemStack(ThreadLocalRandom.current().nextInt(10) < 7 ? Material.COD : Material.SALMON));
            b.inv.setItem(Bot.HAND, b.get(Bot.HAND).damage(1, b.entity));
            b.entity.getWorld().playSound(b.entity.getLocation(), Sound.ENTITY_FISHING_BOBBER_SPLASH, 1, 1);
            plugin.bots().addXp(b, 3);
        }
    }
}
