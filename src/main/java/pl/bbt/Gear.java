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
