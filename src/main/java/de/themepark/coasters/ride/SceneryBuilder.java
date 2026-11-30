package de.themepark.coasters.ride;

import de.themepark.coasters.track.Coaster;
import de.themepark.coasters.track.TrackNode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.joml.Vector3d;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Places real blocks around a generated ride: supports, station platform, Kärnan tower, splash pool. */
public final class SceneryBuilder {
    private final Material support;
    private final double base;
    private boolean tower;
    private int placed;
    private final Set<Long> trackColumns = new HashSet<>();

    public SceneryBuilder(Material support, double base) {
        this.support = support;
        this.base = base;
    }

    public SceneryBuilder tower(boolean t) { this.tower = t; return this; }

    public int build(Coaster c, TrackBuilder b, TrackNode station) {
        World w = c.world();
        int ground = (int) Math.floor(base - 1.2);
        List<TrackNode> nodes = b.nodes();
        for (TrackNode n : nodes) {
            Vector3d p = n.posRef();
            trackColumns.add(key((int) Math.floor(p.x), (int) Math.floor(p.z)));
        }
        // supports under every 3rd node of upright, elevated track
        for (int i = 0; i < nodes.size(); i += 3) {
            TrackNode n = nodes.get(i);
            Vector3d p = n.posRef();
            if (p.y - ground < 4 || n.up().y < 0.6) continue;
            int x = (int) Math.floor(p.x), z = (int) Math.floor(p.z);
            int top = (int) Math.floor(p.y - 1.4);
            for (int y = ground + 1; y <= top; y++) set(w, x, y, z, support, true);
        }
        // station platform on both sides of the station straight
        Vector3d sp = station.pos();
        Vector3d dir = station.direction();
        Vector3d side = new Vector3d(dir).cross(0, 1, 0).normalize();
        for (double along = -14; along <= 14; along += 0.5) {
            for (double off = 2.4; off <= 5.5; off += 0.5) {
                for (int sgn : new int[]{-1, 1}) {
                    Vector3d q = new Vector3d(sp).add(new Vector3d(dir).mul(along)).add(new Vector3d(side).mul(off * sgn));
                    set(w, (int) Math.floor(q.x), ground, (int) Math.floor(q.z), Material.POLISHED_ANDESITE, false);
                }
            }
        }
        // splash pool / tower
        for (TrackNode n : nodes) {
            for (String[] s : n.signs()) {
                if (s[1].startsWith("splash")) pool(w, n, ground);
            }
        }
        if (tower) kaernanTower(w, nodes, ground);
        return placed;
    }

    private void pool(World w, TrackNode n, int ground) {
        Vector3d p = n.pos();
        Vector3d dir = n.direction();
        Vector3d side = new Vector3d(dir).cross(0, 1, 0).normalize();
        for (double along = -12; along <= 12; along += 0.5) {
            for (double off = -5; off <= 5; off += 0.5) {
                Vector3d q = new Vector3d(p).add(new Vector3d(dir).mul(along)).add(new Vector3d(side).mul(off));
                int x = (int) Math.floor(q.x), z = (int) Math.floor(q.z);
                boolean edge = Math.abs(off) > 4.4 || Math.abs(along) > 11.4;
                set(w, x, ground - 1, z, Material.PRISMARINE_BRICKS, true);
                set(w, x, ground, z, edge ? Material.PRISMARINE_BRICKS : Material.WATER, true);
            }
        }
    }

    /** Hollow stone tower around the vertical part of the lift (Kärnan). */
    private void kaernanTower(World w, List<TrackNode> nodes, int ground) {
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE, maxY = 0;
        boolean any = false;
        for (TrackNode n : nodes) {
            if (n.direction().y > 0.95 && n.posRef().y > base + 8) {
                Vector3d p = n.posRef();
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
                maxY = Math.max(maxY, p.y);
                any = true;
            }
        }
        if (!any) return;
        int r = 5;
        int x0 = (int) Math.floor((minX + maxX) / 2), z0 = (int) Math.floor((minZ + maxZ) / 2);
        int top = (int) Math.floor(maxY) + 4;
        for (int y = ground + 1; y <= top; y++) {
            for (int x = x0 - r; x <= x0 + r; x++) for (int z = z0 - r; z <= z0 + r; z++) {
                boolean wall = x == x0 - r || x == x0 + r || z == z0 - r || z == z0 + r;
                if (!wall) continue;
                // leave openings where the track passes and some windows
                if (trackColumns.contains(key(x, z)) || trackColumns.contains(key(x + 1, z)) || trackColumns.contains(key(x - 1, z))
                        || trackColumns.contains(key(x, z + 1)) || trackColumns.contains(key(x, z - 1))) continue;
                boolean window = (y % 9 == 4) && ((x + z) % 3 == 0);
                set(w, x, y, z, window ? Material.IRON_BARS : (y % 12 == 0 ? Material.CHISELED_STONE_BRICKS : Material.STONE_BRICKS), true);
            }
        }
        // battlements
        for (int x = x0 - r; x <= x0 + r; x++) for (int z = z0 - r; z <= z0 + r; z++) {
            boolean wall = x == x0 - r || x == x0 + r || z == z0 - r || z == z0 + r;
            if (wall && (x + z) % 2 == 0) set(w, x, top + 1, z, Material.STONE_BRICK_WALL, true);
        }
    }

    private void set(World w, int x, int y, int z, Material m, boolean replaceSolid) {
        if (y < w.getMinHeight() || y >= w.getMaxHeight()) return;
        Block b = w.getBlockAt(x, y, z);
        if (!replaceSolid && b.getType().isSolid()) {
            // platform: only fill air above the ground layer
            b = w.getBlockAt(x, y + 1, z);
            if (!b.getType().isAir()) return;
        }
        if (b.getType() == m) return;
        b.setType(m, false);
        placed++;
    }

    private static long key(int x, int z) { return ((long) x << 32) | (z & 0xFFFFFFFFL); }
}
