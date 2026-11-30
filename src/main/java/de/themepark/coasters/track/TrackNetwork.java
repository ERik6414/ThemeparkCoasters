package de.themepark.coasters.track;

import de.themepark.coasters.util.MathUtil;
import org.bukkit.World;
import org.joml.Vector3d;

import java.util.*;
import java.util.function.Consumer;

/** All coasters, nodes and connections of the server, with a spatial index for picking and lookups. */
public final class TrackNetwork {
    private final Map<UUID, Map<String, Coaster>> coastersByWorld = new HashMap<>();
    private final Map<UUID, TrackNode> nodes = new HashMap<>();
    private final Map<Long, List<TrackNode>> grid = new HashMap<>();
    private final List<Consumer<Collection<TrackConnection>>> changeListeners = new ArrayList<>();
    private final List<Consumer<TrackConnection>> removeListeners = new ArrayList<>();
    private static final int CELL = 16;

    public void onChange(Consumer<Collection<TrackConnection>> l) { changeListeners.add(l); }
    public void onRemove(Consumer<TrackConnection> l) { removeListeners.add(l); }

    private void fireChanged(Collection<TrackConnection> c) {
        if (c.isEmpty()) return;
        for (var l : changeListeners) l.accept(c);
    }

    // ------------------------------------------------------------------ coasters

    public Collection<Coaster> coasters(World w) {
        return coastersByWorld.getOrDefault(w.getUID(), Map.of()).values();
    }

    public List<Coaster> allCoasters() {
        List<Coaster> out = new ArrayList<>();
        for (var m : coastersByWorld.values()) out.addAll(m.values());
        return out;
    }

    public Coaster coaster(World w, String name) {
        return coastersByWorld.getOrDefault(w.getUID(), Map.of()).get(name.toLowerCase(Locale.ROOT));
    }

    public Coaster findCoaster(String name) {
        for (Coaster c : allCoasters()) if (c.name().equalsIgnoreCase(name)) return c;
        return null;
    }

    public Coaster createCoaster(World w, String name) {
        Coaster existing = coaster(w, name);
        if (existing != null) return existing;
        Coaster c = new Coaster(name, w);
        coastersByWorld.computeIfAbsent(w.getUID(), k -> new LinkedHashMap<>()).put(name.toLowerCase(Locale.ROOT), c);
        return c;
    }

    /** Generates a free coaster name like "coaster7". */
    public String freeName(World w, String base) {
        if (coaster(w, base) == null) return base;
        for (int i = 2; ; i++) if (coaster(w, base + i) == null) return base + i;
    }

    public void deleteCoaster(Coaster c) {
        for (TrackNode n : new ArrayList<>(c.nodes)) removeNode(n);
        Map<String, Coaster> m = coastersByWorld.get(c.world().getUID());
        if (m != null) m.remove(c.name().toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ nodes

    public TrackNode node(UUID id) { return nodes.get(id); }

    public Collection<TrackNode> allNodes() { return nodes.values(); }

    public TrackNode addNode(Coaster c, Vector3d pos, Vector3d up) {
        return addNode(c, UUID.randomUUID(), pos, up);
    }

    public TrackNode addNode(Coaster c, UUID id, Vector3d pos, Vector3d up) {
        TrackNode n = new TrackNode(id, c, pos, up);
        c.nodes.add(n);
        c.markDirty();
        nodes.put(id, n);
        index(n);
        return n;
    }

    public void removeNode(TrackNode n) {
        Set<TrackConnection> affected = new HashSet<>();
        for (TrackConnection c : new ArrayList<>(n.connections)) {
            TrackNode o = c.other(n);
            disconnectInternal(c);
            for (TrackConnection oc : o.connections) affected.add(oc);
        }
        unindex(n);
        nodes.remove(n.id());
        n.coaster().nodes.remove(n);
        n.coaster().markDirty();
        invalidate(affected);
        fireChanged(affected);
    }

    public TrackConnection connect(TrackNode a, TrackNode b) {
        if (a == b) return null;
        TrackConnection existing = a.connectionTo(b);
        if (existing != null) return existing;
        TrackConnection c = new TrackConnection(a, b);
        a.connections.add(c);
        b.connections.add(c);
        a.coaster().markDirty();
        b.coaster().markDirty();
        Set<TrackConnection> affected = around(a);
        affected.addAll(around(b));
        invalidate(affected);
        fireChanged(affected);
        return c;
    }

    public void disconnect(TrackNode a, TrackNode b) {
        TrackConnection c = a.connectionTo(b);
        if (c == null) return;
        disconnectInternal(c);
        Set<TrackConnection> affected = around(a);
        affected.addAll(around(b));
        invalidate(affected);
        fireChanged(affected);
    }

    private void disconnectInternal(TrackConnection c) {
        c.a().connections.remove(c);
        c.b().connections.remove(c);
        c.a().coaster().markDirty();
        c.b().coaster().markDirty();
        for (var l : removeListeners) l.accept(c);
    }

    public void moveNode(TrackNode n, Vector3d pos) {
        unindex(n);
        n.setPos(pos);
        index(n);
        n.coaster().markDirty();
        Set<TrackConnection> affected = around2(n);
        invalidate(affected);
        fireChanged(affected);
    }

    public void setUp(TrackNode n, Vector3d up) {
        n.setUp(up);
        n.coaster().markDirty();
        Set<TrackConnection> affected = new HashSet<>(n.connections);
        invalidate(affected);
        fireChanged(affected);
    }

    /** Apply many node changes at once (used by the ride builder / animations) and fire one change event. */
    public void bulkUpdate(Collection<TrackNode> changed) {
        Set<TrackConnection> affected = new HashSet<>();
        for (TrackNode n : changed) {
            unindex(n);
            index(n);
            n.coaster().markDirty();
            affected.addAll(around2(n));
        }
        invalidate(affected);
        fireChanged(affected);
    }

    void setPosRaw(TrackNode n, Vector3d p) { n.setPos(p); }

    public void setPosAndUpRaw(TrackNode n, Vector3d p, Vector3d up) { n.setPos(p); n.setUp(up); }

    private Set<TrackConnection> around(TrackNode n) {
        Set<TrackConnection> s = new HashSet<>(n.connections);
        for (TrackConnection c : n.connections) s.addAll(c.other(n).connections);
        return s;
    }

    private Set<TrackConnection> around2(TrackNode n) {
        Set<TrackConnection> s = around(n);
        for (TrackConnection c : n.connections) s.addAll(around(c.other(n)));
        return s;
    }

    private void invalidate(Collection<TrackConnection> cs) { for (TrackConnection c : cs) c.invalidate(); }

    // ------------------------------------------------------------------ spatial index

    private static long key(World w, int cx, int cz) {
        return ((long) cx & 0xFFFFFFL) << 32 | ((long) cz & 0xFFFFFFL) << 8 | (w.getUID().hashCode() & 0xFF);
    }

    private void index(TrackNode n) {
        grid.computeIfAbsent(key(n.world(), (int) Math.floor(n.posRef().x / CELL), (int) Math.floor(n.posRef().z / CELL)), k -> new ArrayList<>()).add(n);
    }

    private void unindex(TrackNode n) {
        List<TrackNode> l = grid.get(key(n.world(), (int) Math.floor(n.posRef().x / CELL), (int) Math.floor(n.posRef().z / CELL)));
        if (l != null) l.remove(n);
    }

    public List<TrackNode> nodesNear(World w, Vector3d p, double radius) {
        List<TrackNode> out = new ArrayList<>();
        int r = (int) Math.ceil(radius / CELL);
        int cx = (int) Math.floor(p.x / CELL), cz = (int) Math.floor(p.z / CELL);
        double r2 = radius * radius;
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
            List<TrackNode> l = grid.get(key(w, x, z));
            if (l == null) continue;
            for (TrackNode n : l) if (n.world() == w && n.posRef().distanceSquared(p) <= r2) out.add(n);
        }
        return out;
    }

    public TrackNode nearestNode(World w, Vector3d p, double radius) {
        TrackNode best = null;
        double bd = Double.MAX_VALUE;
        for (TrackNode n : nodesNear(w, p, radius)) {
            double d = n.posRef().distanceSquared(p);
            if (d < bd) { bd = d; best = n; }
        }
        return best;
    }

    /** Node closest to a view ray (for editor picking). */
    public TrackNode pick(World w, Vector3d eye, Vector3d dir, double maxDist, double tolerance) {
        TrackNode best = null;
        double bestScore = Double.MAX_VALUE;
        Vector3d d = MathUtil.safeNormalize(dir, new Vector3d(0, 0, 1));
        for (TrackNode n : nodesNear(w, eye, maxDist)) {
            Vector3d rel = n.pos().sub(eye);
            double along = rel.dot(d);
            if (along < 0 || along > maxDist) continue;
            double off = new Vector3d(rel).sub(new Vector3d(d).mul(along)).length();
            double tol = tolerance + along * 0.02;
            if (off > tol) continue;
            double score = off / tol + along * 0.001;
            if (score < bestScore) { bestScore = score; best = n; }
        }
        return best;
    }

    /** Closest point on any connection near p. */
    public TrackPosition nearestPosition(World w, Vector3d p, double radius) {
        TrackPosition best = null;
        double bd = Double.MAX_VALUE;
        Set<TrackConnection> seen = new HashSet<>();
        for (TrackNode n : nodesNear(w, p, radius + 10)) {
            for (TrackConnection c : n.connections) {
                if (!seen.add(c)) continue;
                double len = c.length();
                int steps = Math.max(2, (int) Math.ceil(len * 2));
                for (int i = 0; i <= steps; i++) {
                    double dist = len * i / steps;
                    double d = c.posAt(dist).distanceSquared(p);
                    if (d < bd) { bd = d; best = new TrackPosition(c, dist, true); }
                }
            }
        }
        if (best != null && bd > radius * radius) return null;
        return best;
    }

    // ------------------------------------------------------------------ junctions / path finding

    /**
     * Next connection a train takes when it arrives at {@code node} through {@code from}. Returns null at the end of the
     * track. {@code preferred} (e.g. the path the train already drove) wins, then the node switch state, then the
     * destination route, then the straightest continuation.
     */
    public TrackConnection next(TrackNode node, TrackConnection from, Vector3d travelDir, Set<TrackConnection> preferred, String destination) {
        List<TrackConnection> cand = new ArrayList<>(node.connections);
        cand.remove(from);
        if (cand.isEmpty()) return null;
        if (cand.size() == 1) return cand.get(0);
        if (preferred != null) for (TrackConnection c : cand) if (preferred.contains(c)) return c;
        // only consider branches that continue roughly forward
        List<TrackConnection> forward = new ArrayList<>();
        for (TrackConnection c : cand) {
            Vector3d t = node.tangentTowards(c.other(node));
            if (t.dot(travelDir) > -0.2) forward.add(c);
        }
        if (forward.isEmpty()) forward = cand;
        if (node.switchedTo() >= 0 && node.switchedTo() < node.connections.size()) {
            TrackConnection sw = node.connections.get(node.switchedTo());
            if (forward.contains(sw)) return sw;
        }
        if (destination != null) {
            TrackConnection best = null;
            double bestLen = Double.MAX_VALUE;
            for (TrackConnection c : forward) {
                double l = routeLength(c.other(node), node, destination, 4000);
                if (l >= 0 && l + c.length() < bestLen) { bestLen = l + c.length(); best = c; }
            }
            if (best != null) return best;
        }
        TrackConnection best = forward.get(0);
        double bestDot = -2;
        for (TrackConnection c : forward) {
            double dot = node.tangentTowards(c.other(node)).dot(travelDir);
            if (dot > bestDot) { bestDot = dot; best = c; }
        }
        return best;
    }

    /** Dijkstra distance from start (coming from prev) to a node named destination, -1 if unreachable. */
    public double routeLength(TrackNode start, TrackNode prev, String destination, double limit) {
        record Q(TrackNode n, TrackNode prev, double d) {}
        PriorityQueue<Q> pq = new PriorityQueue<>(Comparator.comparingDouble(Q::d));
        pq.add(new Q(start, prev, 0));
        Set<String> seen = new HashSet<>();
        while (!pq.isEmpty()) {
            Q q = pq.poll();
            if (destination.equalsIgnoreCase(q.n.destination())) return q.d;
            if (q.d > limit) continue;
            if (!seen.add(q.n.id() + "/" + (q.prev == null ? "" : q.prev.id()))) continue;
            for (TrackConnection c : q.n.connections) {
                TrackNode o = c.other(q.n);
                if (o == q.prev) continue;
                pq.add(new Q(o, q.n, q.d + c.length()));
            }
        }
        return -1;
    }
}
