package pl.bbt;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Czyta pliki .schem (Sponge, jak w WorldEdit) oraz .yml. */
public final class Schematics {
    public record Part(int x, int y, int z, BlockData data) {}

    private static final int MAX_VOLUME = 100_000;

    private Schematics() {}

    public static List<Part> load(File file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(file))))) {
            if (in.readByte() != 10) throw new IOException("to nie jest plik .schem");
            in.readUTF();
            Map<?, ?> root = (Map<?, ?>) read(in, 10, 0);
            if (root.get("Schematic") instanceof Map<?, ?> inner) root = inner;          // wersja 3
            Map<?, ?> blocks = root.get("Blocks") instanceof Map<?, ?> v3 ? v3 : root;
            if (!(blocks.get("Palette") instanceof Map<?, ?> palette)) throw new IOException("brak palety (stary format .schematic?)");
            byte[] data = (byte[]) blocks.get(blocks == root ? "BlockData" : "Data");
            int width = ((Number) root.get("Width")).intValue() & 0xffff;
            int height = ((Number) root.get("Height")).intValue() & 0xffff;
            int length = ((Number) root.get("Length")).intValue() & 0xffff;
            long volume = (long) width * height * length;
            if (data == null || volume > MAX_VOLUME) throw new IOException("schemat pusty lub za duży");

            Map<Integer, BlockData> states = new HashMap<>();
            for (Map.Entry<?, ?> e : palette.entrySet()) {
                try { states.put(((Number) e.getValue()).intValue(), Bukkit.createBlockData((String) e.getKey())); }
                catch (IllegalArgumentException unknown) { /* nieznany blok zostanie pominiety */ }
            }
            List<Part> parts = new ArrayList<>();
            int pos = 0;
            for (int i = 0; i < volume && pos < data.length; i++) {
                int id = 0, shift = 0, b;
                do {
                    b = data[pos++];
                    id |= (b & 127) << shift;
                    shift += 7;
                } while ((b & 128) != 0 && pos < data.length);
                BlockData state = states.get(id);
                if (state == null || state.getMaterial().isAir()) continue;
                parts.add(new Part(i % width, i / (width * length), (i / width) % length, state));
            }
            return parts;
        }
    }

    private static Object read(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 32) throw new IOException("zbyt głębokie NBT");
        switch (type) {
            case 1: return in.readByte();
            case 2: return in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: { byte[] a = new byte[size(in)]; in.readFully(a); return a; }
            case 8: return in.readUTF();
            case 9: {
                int t = in.readByte(), n = in.readInt();
                List<Object> list = new ArrayList<>();
                for (int i = 0; i < n; i++) list.add(read(in, t, depth + 1));
                return list;
            }
            case 10: {
                Map<String, Object> map = new HashMap<>();
                for (int t = in.readByte(); t != 0; t = in.readByte()) {
                    String name = in.readUTF();
                    map.put(name, read(in, t, depth + 1));
                }
                return map;
            }
            case 11: { int n = size(in); for (int i = 0; i < n; i++) in.readInt(); return null; }
            case 12: { int n = size(in); for (int i = 0; i < n; i++) in.readLong(); return null; }
            default: throw new IOException("nieznany typ NBT " + type);
        }
    }

    private static int size(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 2_000_000) throw new IOException("zbyt duża tablica");
        return n;
    }
}
