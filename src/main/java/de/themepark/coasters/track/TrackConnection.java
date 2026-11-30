package de.themepark.coasters.track;

import de.themepark.coasters.util.MathUtil;
import org.joml.Vector3d;

/**
 * Track piece between two nodes: a cubic Bezier curve whose control points follow the node directions, so consecutive
 * pieces join smoothly. Positions are looked up by arc length through a pre-computed table.
 */
public final class TrackConnection {
    private final TrackNode a;
    private final TrackNode b;
    private Vector3d p0, p1, p2, p3;
    private Vector3d upA, upB;
    private double[] table;   // cumulative arc length per sample
    private double length;
    private boolean dirty = true;

    TrackConnection(TrackNode a, TrackNode b) {
        this.a = a;
        this.b = b;
    }

    public TrackNode a() { return a; }
    public TrackNode b() { return b; }
    public TrackNode other(TrackNode n) { return n == a ? b : a; }
    public boolean has(TrackNode n) { return n == a || n == b; }

    void invalidate() { dirty = true; }

    private void ensure() {
        if (!dirty) return;
        dirty = false;
        p0 = a.pos();
        p3 = b.pos();
        double d = p0.distance(p3);
        Vector3d ta = a.tangentTowards(b);
        Vector3d tb = b.tangentTowards(a);
        double k = d / 3.0;
        p1 = new Vector3d(p0).add(new Vector3d(ta).mul(k));
        p2 = new Vector3d(p3).add(new Vector3d(tb).mul(k));
        upA = a.up();
        upB = b.up();
        int samples = Math.max(8, (int) Math.ceil(d * 6));
        table = new double[samples + 1];
        Vector3d prev = bezier(0);
        double acc = 0;
        for (int i = 1; i <= samples; i++) {
            Vector3d p = bezier((double) i / samples);
            acc += p.distance(prev);
            table[i] = acc;
            prev = p;
        }
        length = Math.max(acc, 1e-6);
    }

    public double length() { ensure(); return length; }

    private Vector3d bezier(double t) {
        double u = 1 - t;
        double b0 = u * u * u, b1 = 3 * u * u * t, b2 = 3 * u * t * t, b3 = t * t * t;
        return new Vector3d(
                p0.x * b0 + p1.x * b1 + p2.x * b2 + p3.x * b3,
                p0.y * b0 + p1.y * b1 + p2.y * b2 + p3.y * b3,
                p0.z * b0 + p1.z * b1 + p2.z * b2 + p3.z * b3);
    }

    private Vector3d derivative(double t) {
        double u = 1 - t;
        Vector3d d = new Vector3d(p1).sub(p0).mul(3 * u * u)
                .add(new Vector3d(p2).sub(p1).mul(6 * u * t))
                .add(new Vector3d(p3).sub(p2).mul(3 * t * t));
        if (d.lengthSquared() < 1e-12) d = new Vector3d(p3).sub(p0);
        return d;
    }

    /** Curve parameter for an arc length measured from node a. */
    public double paramAt(double dist) {
        ensure();
        if (dist <= 0) return 0;
        if (dist >= length) return 1;
        int lo = 0, hi = table.length - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (table[mid] < dist) lo = mid; else hi = mid;
        }
        double seg = table[hi] - table[lo];
        double f = seg <= 0 ? 0 : (dist - table[lo]) / seg;
        return (lo + f) / (table.length - 1);
    }

    /** Position at an arc length (from node a). */
    public Vector3d posAt(double dist) { ensure(); return bezier(paramAt(dist)); }

    /** Normalized direction a -> b at an arc length. */
    public Vector3d dirAt(double dist) { ensure(); return MathUtil.safeNormalize(derivative(paramAt(dist)), new Vector3d(0, 0, 1)); }

    /** Up vector (perpendicular to the direction) at an arc length. */
    public Vector3d upAt(double dist) {
        ensure();
        double t = paramAt(dist);
        Vector3d dir = MathUtil.safeNormalize(derivative(t), new Vector3d(0, 0, 1));
        Vector3d ua = MathUtil.orthoUp(dir, upA);
        Vector3d ub = MathUtil.orthoUp(dir, upB);
        // slerp-like blend that also works for large roll differences
        double dot = MathUtil.clamp(ua.dot(ub), -1, 1);
        Vector3d up;
        if (dot > 0.9995) {
            up = MathUtil.lerp(ua, ub, t);
        } else {
            double ang = Math.acos(dot);
            Vector3d axis = new Vector3d(ua).cross(ub);
            if (axis.lengthSquared() < 1e-9) axis = new Vector3d(dir); else axis.normalize();
            up = MathUtil.rotateAround(ua, axis, ang * t);
        }
        return MathUtil.orthoUp(dir, up);
    }

    @Override public String toString() { return "Conn[" + a + " -> " + b + "]"; }
}
