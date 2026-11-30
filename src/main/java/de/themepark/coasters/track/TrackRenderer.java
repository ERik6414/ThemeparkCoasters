package de.themepark.coasters.track;

import de.themepark.coasters.util.MathUtil;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.*;

/**
 * Draws coaster track (two running rails, a spine tube and cross ties) with block display entities, like custom track
 * models in TC-Coasters but without needing a resource pack. Entities are not persistent: they are spawned when a chunk
 * loads and vanish when it unloads.
 */
public final class TrackRenderer implements Listener {
    private final Plugin plugin;
    private final TrackNetwork net;
    private final Map<TrackConnection, List<Piece>> pieces = new HashMap<>();
    private final Map<Long, List<Piece>> byChunk = new HashMap<>();
    private final Set<TrackConnection> pending = new LinkedHashSet<>();
    private boolean enabled;
    public static final String TAG = "tpc_track";

    private static final class Piece {
        final TrackConnection conn;
        final World world;
        final Vector3d origin;
        final Quaterniond rot;
        final Vector3f translation;
        final Vector3f scale;
        final Material material;
        final long chunk;
        BlockDisplay entity;

        Piece(TrackConnection conn, World world, Vector3d origin, Quaterniond rot, Vector3f translation, Vector3f scale, Material material) {
            this.conn = conn;
            this.world = world;
            this.origin = origin;
            this.rot = rot;
            this.translation = translation;
            this.scale = scale;
            this.material = material;
            this.chunk = chunkKey(world, (int) Math.floor(origin.x) >> 4, (int) Math.floor(origin.z) >> 4);
        }
    }

    public TrackRenderer(Plugin plugin, TrackNetwork net, boolean enabled) {
        this.plugin = plugin;
        this.net = net;
        this.enabled = enabled;
        net.onChange(this::queue);
        net.onRemove(c -> { clear(c); pending.remove(c); });
    }

    public boolean enabled() { return enabled; }

    public void setEnabled(boolean e) {
        this.enabled = e;
        if (!e) clearAll(); else rebuildAll();
    }

    private static long chunkKey(World w, int cx, int cz) {
        return ((long) cx & 0xFFFFFFFL) << 28 | ((long) cz & 0xFFFFFFFL) ^ ((long) w.getUID().hashCode() << 56);
    }

    public void queue(Collection<TrackConnection> cs) { pending.addAll(cs); }

    /** Called every tick: re-renders a limited number of changed connections. */
    public void tick() {
        if (pending.isEmpty()) return;
        int budget = 64;
        Iterator<TrackConnection> it = pending.iterator();
        while (it.hasNext() && budget-- > 0) {
            TrackConnection c = it.next();
            it.remove();
            clear(c);
            if (enabled && c.a().connections().contains(c)) build(c);
        }
    }

    public void rebuildAll() {
        clearAll();
        for (Coaster co : net.allCoasters()) pending.addAll(co.connections());
    }

    public void rebuild(Coaster co) {
        for (TrackConnection c : co.connections()) pending.add(c);
    }

    public void clearAll() {
        for (List<Piece> l : pieces.values()) for (Piece p : l) removeEntity(p);
        pieces.clear();
        byChunk.clear();
    }

    /** Remove stray track displays left behind (e.g. after a crash) in loaded chunks. */
    public int purgeStray(World w) {
        int n = 0;
        for (BlockDisplay d : w.getEntitiesByClass(BlockDisplay.class)) {
            if (d.getScoreboardTags().contains(TAG)) { d.remove(); n++; }
        }
        return n;
    }

    private void clear(TrackConnection c) {
        List<Piece> l = pieces.remove(c);
        if (l == null) return;
        for (Piece p : l) {
            removeEntity(p);
            List<Piece> cl = byChunk.get(p.chunk);
            if (cl != null) { cl.remove(p); if (cl.isEmpty()) byChunk.remove(p.chunk); }
        }
    }

    private void removeEntity(Piece p) {
        if (p.entity != null) { p.entity.remove(); p.entity = null; }
    }

    private void build(TrackConnection c) {
        Coaster.TrackStyle style = c.a().coaster().style();
        if (!style.visible()) return;
        World w = c.a().world();
        double len = c.length();
        List<Piece> out = new ArrayList<>();
        double half = style.gauge() / 2.0;
        // --- rails and spine: adaptive straight segments
        double step = 0.5;
        double s0 = 0;
        while (s0 < len - 1e-6) {
            Vector3d a = c.posAt(s0);
            Vector3d dir0 = c.dirAt(s0);
            Vector3d up0 = c.upAt(s0);
            double s1 = Math.min(len, s0 + step);
            while (s1 < len - 1e-6 && s1 - s0 < 4.0) {
                double next = Math.min(len, s1 + step);
                Vector3d dn = c.dirAt(next), un = c.upAt(next);
                if (dn.dot(dir0) < 0.9994 || un.dot(up0) < 0.9990) break;
                s1 = next;
            }
            Vector3d b = c.posAt(s1);
            double mid = (s0 + s1) / 2;
            Vector3d f = MathUtil.safeNormalize(new Vector3d(b).sub(a), dir0);
            Vector3d u = MathUtil.orthoUp(f, c.upAt(mid));
            Vector3d r = new Vector3d(u).cross(f).normalize();
            Quaterniond q = boxRotation(r, u, f);
            double segLen = a.distance(b) + 0.06;
            // running rails
            addBox(out, c, w, a, q, new Vector3d(r).mul(half).sub(new Vector3d(u).mul(0.1)), 0.18, 0.18, segLen, style.rail());
            addBox(out, c, w, a, q, new Vector3d(r).mul(-half).sub(new Vector3d(u).mul(0.1)), 0.18, 0.18, segLen, style.rail());
            // spine
            addBox(out, c, w, a, q, new Vector3d(u).mul(-0.55), 0.34, 0.34, segLen, style.spine());
            s0 = s1;
        }
        // --- ties
        double tie = Math.max(0.5, style.tieSpacing());
        for (double s = tie / 2; s < len; s += tie) {
            Vector3d p = c.posAt(s);
            Vector3d f = c.dirAt(s);
            Vector3d u = MathUtil.orthoUp(f, c.upAt(s));
            Vector3d r = new Vector3d(u).cross(f).normalize();
            Quaterniond q = boxRotation(r, u, f);
            // horizontal tie between the rails and a vertical web down to the spine
            addCentered(out, c, w, p, q, new Vector3d(u).mul(-0.22), style.gauge() + 0.12, 0.12, 0.16, style.tie());
            addCentered(out, c, w, p, q, new Vector3d(u).mul(-0.40), 0.12, 0.34, 0.16, style.tie());
        }
        pieces.put(c, out);
        for (Piece p : out) {
            byChunk.computeIfAbsent(p.chunk, k -> new ArrayList<>()).add(p);
            if (w.isChunkLoaded((int) Math.floor(p.origin.x) >> 4, (int) Math.floor(p.origin.z) >> 4)) spawn(p);
        }
    }

    private static Quaterniond boxRotation(Vector3d r, Vector3d u, Vector3d f) {
        Matrix3d m = new Matrix3d(r.x, r.y, r.z, u.x, u.y, u.z, f.x, f.y, f.z);
        return new Quaterniond().setFromNormalized(m).normalize();
    }

    /** Box starting at a along +f with cross-section centered on a+offset. */
    private void addBox(List<Piece> out, TrackConnection c, World w, Vector3d a, Quaterniond q, Vector3d offset,
                        double width, double height, double length, Material m) {
        Vector3d t = new Vector3d(offset).sub(q.transform(new Vector3d(width / 2, height / 2, 0.03)));
        out.add(new Piece(c, w, a, q, MathUtil.toF(t), new Vector3f((float) width, (float) height, (float) length), m));
    }

    /** Box centered on p+offset. */
    private void addCentered(List<Piece> out, TrackConnection c, World w, Vector3d p, Quaterniond q, Vector3d offset,
                             double width, double height, double depth, Material m) {
        Vector3d t = new Vector3d(offset).sub(q.transform(new Vector3d(width / 2, height / 2, depth / 2)));
        out.add(new Piece(c, w, p, q, MathUtil.toF(t), new Vector3f((float) width, (float) height, (float) depth), m));
    }

    private void spawn(Piece p) {
        if (p.entity != null && p.entity.isValid()) return;
        Location loc = MathUtil.loc(p.world, p.origin);
        p.entity = p.world.spawn(loc, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(TAG);
            d.setBlock(p.material.createBlockData());
            d.setTransformation(new Transformation(p.translation, MathUtil.toF(p.rot), p.scale, new org.joml.Quaternionf()));
            d.setViewRange(1.5f);
            d.setShadowRadius(0f);
            d.setBrightness(null);
            d.setBillboard(Display.Billboard.FIXED);
        });
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        if (!enabled) return;
        Chunk ch = e.getChunk();
        List<Piece> l = byChunk.get(chunkKey(ch.getWorld(), ch.getX(), ch.getZ()));
        if (l == null) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> { for (Piece p : new ArrayList<>(l)) spawn(p); });
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent e) {
        Chunk ch = e.getChunk();
        List<Piece> l = byChunk.get(chunkKey(ch.getWorld(), ch.getX(), ch.getZ()));
        if (l == null) return;
        for (Piece p : l) removeEntity(p);
    }

    public int pieceCount() {
        int n = 0;
        for (List<Piece> l : pieces.values()) n += l.size();
        return n;
    }
}
