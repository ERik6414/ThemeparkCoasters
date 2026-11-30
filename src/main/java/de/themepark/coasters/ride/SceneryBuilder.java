package de.themepark.coasters.ride;

import de.themepark.coasters.track.TrackNode;
import org.bukkit.Material;
import org.joml.Vector3d;

import java.util.*;

/** Places real blocks around a generated ride: supports, station platform, halls, Kärnan tower, splash pool. */
public final class SceneryBuilder {
    private final Material support;
    private final double base;
    private final Set<Long> trackColumns = new HashSet<>();
    private final BlockRecorder rec;

    public SceneryBuilder(BlockRecorder rec, Material support, double base) {
        this.rec = rec;
        this.support = support;
        this.base = base;
    }

    private int ground() { return (int) Math.floor(base - 1.2); }

    private static long key(int x, int z) { return ((long) x << 32) | (z & 0xFFFFFFFFL); }

    public void indexTrack(List<TrackNode> nodes) {
        for (TrackNode n : nodes) {
            Vector3d p = n.posRef();
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) trackColumns.add(key((int) Math.floor(p.x) + dx, (int) Math.floor(p.z) + dz));
        }
    }

    /** Support columns under every 3rd node of upright, elevated, outdoor track. */
    public void supports(List<TrackNode> nodes, Set<TrackNode> skip) {
        int g = ground();
        for (int i = 0; i < nodes.size(); i += 3) {
            TrackNode n = nodes.get(i);
            if (skip.contains(n)) continue;
            Vector3d p = n.posRef();
            if (p.y - g < 5 || n.up().y < 0.6 || Math.abs(n.direction().y) > 0.8) continue;
            int x = (int) Math.floor(p.x), z = (int) Math.floor(p.z);
            int top = (int) Math.floor(p.y - 2.6);
            for (int y = g + 1; y <= top; y++) rec.set(x, y, z, support, true);
        }
    }

    /** Station platform on both sides of the station straight. */
    public void platform(TrackNode station, double halfLength) {
        int g = ground();
        Vector3d sp = station.pos();
        Vector3d dir = new Vector3d(station.direction().x, 0, station.direction().z).normalize();
        Vector3d side = new Vector3d(dir).cross(0, 1, 0).normalize();
        for (double along = -halfLength; along <= halfLength; along += 0.5) {
            for (double off = 2.6; off <= 6.0; off += 0.5) {
                for (int sgn : new int[]{-1, 1}) {
                    Vector3d q = new Vector3d(sp).add(new Vector3d(dir).mul(along)).add(new Vector3d(side).mul(off * sgn));
                    rec.set((int) Math.floor(q.x), g, (int) Math.floor(q.z), Material.POLISHED_ANDESITE, false);
                }
            }
        }
    }

    /** A simple dark hall (walls + roof) around indoor track nodes (Kärnan "Klippenkeller"). */
    public void hall(List<TrackNode> indoor, Material wall, Material roof) {
        if (indoor.isEmpty()) return;
        int g = ground();
        Set<Long> inside = new HashSet<>();
        Map<Long, Integer> roofY = new HashMap<>();
        for (TrackNode n : indoor) {
            Vector3d p = n.posRef();
            int r = 5;
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > r * r) continue;
                long k = key((int) Math.floor(p.x) + dx, (int) Math.floor(p.z) + dz);
                inside.add(k);
                roofY.merge(k, (int) Math.floor(p.y) + 6, Math::max);
            }
        }
        for (long k : inside) {
            int x = (int) (k >> 32), z = (int) k;
            boolean edge = !inside.contains(key(x + 1, z)) || !inside.contains(key(x - 1, z)) || !inside.contains(key(x, z + 1)) || !inside.contains(key(x, z - 1));
            int top = roofY.get(k);
            rec.set(x, top, z, roof, false);
            if (edge) for (int y = g + 1; y < top; y++) rec.set(x, y, z, wall, true);
        }
    }

    /** Hollow stone tower around everything that runs (nearly) vertically. */
    public void tower(List<TrackNode> nodes) {
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        boolean any = false;
        for (TrackNode n : nodes) {
            if (Math.abs(n.direction().y) > 0.9 && n.posRef().y > base + 6) {
                Vector3d p = n.posRef();
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
                maxY = Math.max(maxY, p.y);
                any = true;
            }
        }
        if (!any) return;
        int m = 6;
        int x0 = (int) Math.floor(minX) - m, x1 = (int) Math.floor(maxX) + m, z0 = (int) Math.floor(minZ) - m, z1 = (int) Math.floor(maxZ) + m;
        int top = (int) Math.floor(maxY) + 8; // 79 m tower over a 73 m lift
        int g = ground();
        for (int y = g + 1; y <= top; y++) {
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
                boolean wall = x == x0 || x == x1 || z == z0 || z == z1;
                if (!wall) continue;
                boolean window = (y % 11 == 5) && ((x + z) % 4 == 0);
                Material mat = window ? Material.IRON_BARS : (y % 13 == 0 ? Material.CHISELED_STONE_BRICKS : ((x + y + z) % 7 == 0 ? Material.CRACKED_STONE_BRICKS : Material.STONE_BRICKS));
                rec.set(x, y, z, mat, false);
            }
        }
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            boolean wall = x == x0 || x == x1 || z == z0 || z == z1;
            if (wall && (x + z) % 2 == 0) rec.set(x, top + 1, z, Material.STONE_BRICK_WALL, false);
        }
    }

    /** Water pool under a splash zone (Krake). */
    public void pool(TrackNode n) {
        int g = ground();
        Vector3d p = n.pos();
        Vector3d dir = new Vector3d(n.direction().x, 0, n.direction().z).normalize();
        Vector3d side = new Vector3d(dir).cross(0, 1, 0).normalize();
        for (double along = -12; along <= 12; along += 0.5) {
            for (double off = -5; off <= 5; off += 0.5) {
                Vector3d q = new Vector3d(p).add(new Vector3d(dir).mul(along)).add(new Vector3d(side).mul(off));
                int x = (int) Math.floor(q.x), z = (int) Math.floor(q.z);
                boolean edge = Math.abs(off) > 4.4 || Math.abs(along) > 11.4;
                rec.set(x, g - 1, z, Material.PRISMARINE_BRICKS, false);
                rec.set(x, g, z, edge ? Material.PRISMARINE_BRICKS : Material.WATER, false);
            }
        }
    }
}
