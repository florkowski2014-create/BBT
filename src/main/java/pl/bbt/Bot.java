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

    public enum Task { FOLLOW, STOP, ATTACK, DEFEND, COLLECT, MINE, WOOD, BUILD, SMELT, DEPOSIT, RETURN, TUNNEL, FARM, PATROL, FISH }

    public enum Role { NONE, MINER, WARRIOR, FARMER, FISHER }

    public Role role = Role.NONE;
    public int xp;
    public Task resume;
    public Block digging, tunnelAt;
    public org.bukkit.block.BlockFace tunnelDir;
    public int tunnelLeft, patrolIndex;

    public int level() { return Math.min(10, xp / 50); }

    public double speedBonus() { return 1 + level() * 0.05 + (role == Role.MINER ? 0.25 : 0); }

    public boolean full() {
        for (int i = 0; i < STORAGE; i++) if (empty(inv.getItem(i))) return false;
        return true;
    }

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
    public final Deque<Map.Entry<Block, org.bukkit.block.data.BlockData>> buildQueue = new ArrayDeque<>();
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
