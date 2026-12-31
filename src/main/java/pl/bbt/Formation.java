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
