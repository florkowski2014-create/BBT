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
            case "follow", "stop", "return", "defend", "collect", "farm", "fish", "work" -> {}
            case "patrol" -> {
                if (plugin.bots().settings(p.getUniqueId()).patrol.isEmpty()) { p.sendMessage("§cNajpierw /bbt patrol add"); return; }
            }
            case "tunnel" -> {}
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
        boolean builderChosen = false, tunnellerChosen = false;
        for (Bot b : bots) {
            if (!b.alive()) continue;
            b.target = null;
            b.workBlock = null;
            b.destination = null;
            b.nextPath = 0;
            b.unreachable.clear();
            b.buildQueue.clear();
            b.stuck = 0;
            b.resume = null;
            b.waitUntil = 0;
            String action = order;
            if (order.equals("work")) {
                action = switch (b.role) {
                    case MINER -> "mine";
                    case FARMER -> "farm";
                    case FISHER -> "fish";
                    case WARRIOR -> "defend";
                    default -> "follow";
                };
                if (action.equals("mine")) {
                    b.wanted = new HashSet<>();
                    for (Material m : Material.values()) if (m.isBlock() && m.name().endsWith("_ORE")) b.wanted.add(m);
                    b.task = Bot.Task.MINE;
                    continue;
                }
            }
            switch (action) {
                case "farm" -> b.task = Bot.Task.FARM;
                case "fish" -> b.task = Bot.Task.FISH;
                case "patrol" -> b.task = Bot.Task.PATROL;
                case "tunnel" -> {
                    if (tunnellerChosen) continue;     // jeden bot na tunel
                    tunnellerChosen = true;
                    int length = 32;
                    try { if (arg != null) length = Math.max(1, Math.min(128, Integer.parseInt(arg))); }
                    catch (NumberFormatException e) { p.sendMessage("§eZła długość, kopię 32."); }
                    b.tunnelAt = p.getLocation().getBlock();
                    b.tunnelDir = p.getFacing();
                    b.tunnelLeft = length;
                    b.task = Bot.Task.TUNNEL;
                }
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
