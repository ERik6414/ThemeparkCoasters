package de.themepark.coasters.ride;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Places blocks for a ride and remembers what was there before, so the ride can be removed again. */
public final class BlockRecorder {
    private final World world;
    private final Map<Long, String[]> changes = new LinkedHashMap<>(); // key -> {x,y,z,previousBlockData}
    private int placed;

    public BlockRecorder(World world) { this.world = world; }

    public World world() { return world; }
    public int placed() { return placed; }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    public boolean isSet(int x, int y, int z) { return changes.containsKey(key(x, y, z)); }

    /** Set a block. {@code onlyAir}: do not replace existing solid blocks. */
    public void set(int x, int y, int z, Material m, boolean onlyAir) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight()) return;
        Block b = world.getBlockAt(x, y, z);
        if (onlyAir && !b.getType().isAir() && b.getType() != Material.SHORT_GRASS) return;
        if (b.getType() == m) return;
        long k = key(x, y, z);
        changes.putIfAbsent(k, new String[]{String.valueOf(x), String.valueOf(y), String.valueOf(z), b.getBlockData().getAsString()});
        b.setType(m, false);
        placed++;
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        List<String> lines = new ArrayList<>();
        if (Files.exists(file)) lines.addAll(Files.readAllLines(file, StandardCharsets.UTF_8));
        for (String[] c : changes.values()) lines.add(String.join(";", c));
        Files.write(file, lines, StandardCharsets.UTF_8);
    }

    /** Restore everything recorded in a log file (newest first). */
    public static int restore(World w, Path file) throws IOException {
        if (!Files.exists(file)) return 0;
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        Collections.reverse(lines);
        int n = 0;
        for (String l : lines) {
            String[] p = l.split(";", 4);
            if (p.length < 4) continue;
            try {
                w.getBlockAt(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])).setBlockData(Bukkit.createBlockData(p[3]), false);
                n++;
            } catch (Exception ignored) { }
        }
        Files.deleteIfExists(file);
        return n;
    }
}
