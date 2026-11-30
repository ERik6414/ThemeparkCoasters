package de.themepark.coasters.track;

import org.joml.Vector3d;

import java.util.Set;
import java.util.function.Consumer;

/**
 * A position on the track: a connection, an arc length measured from node a, and the direction of travel.
 * Walking along the track crosses nodes; every crossed node is reported to a callback (used for signs).
 */
public final class TrackPosition {
    private TrackConnection conn;
    private double dist;
    private boolean towardsB;

    public TrackPosition(TrackConnection conn, double dist, boolean towardsB) {
        this.conn = conn;
        this.dist = dist;
        this.towardsB = towardsB;
    }

    public TrackPosition copy() { return new TrackPosition(conn, dist, towardsB); }

    public TrackConnection connection() { return conn; }
    public double distance() { return dist; }
    public boolean towardsB() { return towardsB; }

    public Vector3d pos() { return conn.posAt(dist); }

    /** Direction of travel. */
    public Vector3d dir() {
        Vector3d d = conn.dirAt(dist);
        return towardsB ? d : d.negate();
    }

    public Vector3d up() { return conn.upAt(dist); }

    public TrackNode aheadNode() { return towardsB ? conn.b() : conn.a(); }
    public TrackNode behindNode() { return towardsB ? conn.a() : conn.b(); }

    /** Remaining distance to the node in travel direction. */
    public double distToAheadNode() { return towardsB ? conn.length() - dist : dist; }

    public void reverse() { towardsB = !towardsB; }

    public record MoveResult(double moved, boolean hitEnd) {}

    /**
     * Move along the track. Positive amounts move in travel direction, negative amounts move backwards (the travel
     * direction is kept). Crossed nodes are passed to {@code onNode} together with the connection being entered.
     */
    public MoveResult move(TrackNetwork net, double amount, Set<TrackConnection> preferred, String destination,
                           NodeCrossing onNode) {
        if (amount < 0) {
            reverse();
            MoveResult r = moveForward(net, -amount, preferred, destination, onNode);
            reverse();
            return new MoveResult(-r.moved, r.hitEnd);
        }
        return moveForward(net, amount, preferred, destination, onNode);
    }

    public interface NodeCrossing { void crossed(TrackNode node, TrackConnection from, TrackConnection to, Vector3d travelDir); }

    private MoveResult moveForward(TrackNetwork net, double amount, Set<TrackConnection> preferred, String destination, NodeCrossing onNode) {
        double moved = 0;
        int guard = 0;
        while (amount > 1e-9 && guard++ < 10000) {
            double room = distToAheadNode();
            if (amount <= room) {
                dist += towardsB ? amount : -amount;
                moved += amount;
                return new MoveResult(moved, false);
            }
            // reach the node
            amount -= room;
            moved += room;
            TrackNode node = aheadNode();
            Vector3d travel = dir();
            TrackConnection next = net.next(node, conn, travel, preferred, destination);
            if (next == null) {
                dist = towardsB ? conn.length() : 0;
                if (onNode != null) onNode.crossed(node, conn, null, travel);
                return new MoveResult(moved, true);
            }
            TrackConnection from = conn;
            conn = next;
            if (next.a() == node) { towardsB = true; dist = 0; } else { towardsB = false; dist = next.length(); }
            if (onNode != null) onNode.crossed(node, from, next, travel);
        }
        return new MoveResult(moved, false);
    }

    /** Walk a copy without callbacks, returns the end position. */
    public TrackPosition walked(TrackNetwork net, double amount, Set<TrackConnection> preferred) {
        TrackPosition p = copy();
        p.move(net, amount, preferred, null, null);
        return p;
    }

    public static void forEachNodeAhead(TrackNetwork net, TrackPosition start, double maxDist, Set<TrackConnection> preferred,
                                        String destination, NodeVisitor v) {
        TrackPosition p = start.copy();
        double travelled = p.distToAheadNode();
        int guard = 0;
        while (travelled <= maxDist && guard++ < 512) {
            TrackNode node = p.aheadNode();
            if (!v.visit(node, travelled, p.connection())) return;
            TrackConnection next = net.next(node, p.connection(), p.dir(), preferred, destination);
            if (next == null) return;
            if (next.a() == node) { p.conn = next; p.towardsB = true; p.dist = 0; } else { p.conn = next; p.towardsB = false; p.dist = next.length(); }
            travelled += next.length();
        }
    }

    public interface NodeVisitor { boolean visit(TrackNode node, double distance, TrackConnection arrivingVia); }

    @SuppressWarnings("unused")
    private static void noop(Consumer<?> c) {}
}
