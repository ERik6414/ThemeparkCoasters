package de.themepark.coasters.track;

import de.themepark.coasters.util.MathUtil;
import org.bukkit.block.Block;
import org.bukkit.World;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A point of a coaster track. Nodes are connected to each other by {@link TrackConnection}s; the track between two
 * nodes is a smooth spline. Like TC-Coasters, every node has an up-vector (banking / roll), a "rail block" used to look up
 * real signs below it, virtual signs stored directly on the node and named animation states.
 */
public final class TrackNode {
    private final UUID id;
    private Coaster coaster;
    private final Vector3d pos;
    private final Vector3d up;
    private int[] railBlock; // x,y,z or null = block at the node position
    final List<TrackConnection> connections = new ArrayList<>(3);
    /** Virtual signs (each 4 lines) that behave exactly like real signs placed below the node. */
    private final List<String[]> signs = new ArrayList<>();
    /** Named alternative positions/orientations of this node (TC-Coasters style node animations). */
    private final Map<String, NodeState> animations = new LinkedHashMap<>();
    /** Junction state: index of the connection that trains leave through (or -1 = straight-ahead). */
    private int switchedTo = -1;
    /** Name of a destination placed here (path finding). */
    private String destination;

    public record NodeState(Vector3d pos, Vector3d up) {}

    public TrackNode(UUID id, Coaster coaster, Vector3d pos, Vector3d up) {
        this.id = id;
        this.coaster = coaster;
        this.pos = new Vector3d(pos);
        this.up = MathUtil.safeNormalize(up, MathUtil.UP);
    }

    public UUID id() { return id; }
    public Coaster coaster() { return coaster; }
    void setCoaster(Coaster c) { this.coaster = c; }
    public World world() { return coaster.world(); }
    public Vector3d pos() { return new Vector3d(pos); }
    public Vector3d posRef() { return pos; }
    public Vector3d up() { return new Vector3d(up); }
    public List<TrackConnection> connections() { return java.util.Collections.unmodifiableList(connections); }
    public List<String[]> signs() { return signs; }
    public Map<String, NodeState> animations() { return animations; }
    public int switchedTo() { return switchedTo; }
    public void setSwitchedTo(int idx) { this.switchedTo = idx; }
    public String destination() { return destination; }
    public void setDestination(String d) { this.destination = (d == null || d.isBlank()) ? null : d; }

    /** Use {@link TrackNetwork#moveNode} so connections and renders are refreshed. */
    void setPos(Vector3d p) { pos.set(p); }
    void setUp(Vector3d u) { up.set(MathUtil.safeNormalize(u, MathUtil.UP)); }

    public int[] railBlockRaw() { return railBlock; }
    public void setRailBlock(int[] rb) { this.railBlock = rb; }

    public Block railBlock() {
        if (railBlock != null) return world().getBlockAt(railBlock[0], railBlock[1], railBlock[2]);
        return world().getBlockAt((int) Math.floor(pos.x), (int) Math.floor(pos.y), (int) Math.floor(pos.z));
    }

    public TrackNode neighbour(TrackConnection c) { return c.other(this); }

    public TrackConnection connectionTo(TrackNode other) {
        for (TrackConnection c : connections) if (c.other(this) == other) return c;
        return null;
    }

    /**
     * Direction of the track through this node. For two or more connections the direction is taken through the first two
     * connections (the "main line"); further connections are junction branches.
     */
    public Vector3d direction() {
        if (connections.isEmpty()) return new Vector3d(0, 0, 1);
        if (connections.size() == 1) {
            return MathUtil.safeNormalize(connections.get(0).other(this).pos().sub(pos), new Vector3d(0, 0, 1));
        }
        Vector3d a = connections.get(0).other(this).posRef();
        Vector3d b = connections.get(1).other(this).posRef();
        Vector3d d = new Vector3d(b).sub(a);
        if (d.lengthSquared() < 1e-9) d = new Vector3d(b).sub(pos);
        return MathUtil.safeNormalize(d, new Vector3d(0, 0, 1));
    }

    /** Tangent of the track at this node pointing towards the given neighbour. */
    public Vector3d tangentTowards(TrackNode neighbour) {
        Vector3d dir = direction();
        Vector3d toN = neighbour.pos().sub(pos);
        if (connections.size() > 2) {
            // a junction branch that is not part of the main line leaves in its own direction
            TrackConnection c = connectionTo(neighbour);
            int idx = connections.indexOf(c);
            if (idx >= 2) {
                Vector3d mainDir = dir.dot(toN) >= 0 ? dir : new Vector3d(dir).negate();
                return MathUtil.safeNormalize(new Vector3d(mainDir).add(MathUtil.safeNormalize(toN, mainDir)), mainDir);
            }
        }
        return dir.dot(toN) >= 0 ? dir : dir.negate();
    }

    @Override public String toString() {
        return "Node[" + MathUtil.fmt(pos.x) + "," + MathUtil.fmt(pos.y) + "," + MathUtil.fmt(pos.z) + "]";
    }
}
