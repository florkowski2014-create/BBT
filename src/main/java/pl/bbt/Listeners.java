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
        if (b == null) {
            Player killer = e.getEntity().getKiller();
            Bot hunter = killer == null ? null : plugin.bots().byEntity(killer);
            if (hunter != null) plugin.bots().addXp(hunter, 5);
            return;
        }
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
