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
