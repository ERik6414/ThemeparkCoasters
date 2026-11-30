package de.themepark.coasters.ride;

import de.themepark.coasters.track.Coaster;
import de.themepark.coasters.track.TrackNetwork;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.util.MathUtil;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/**
 * "Turtle" that drives along and drops track nodes: straight pieces, turns with banking, pitch arcs (drops, loops,
 * vertical lifts), hills, heartline rolls and a smooth return to the start. Angles in degrees; positive yaw = right turn,
 * positive pitch = nose up, positive roll = right side down.
 */
public final class TrackBuilder {
    private final TrackNetwork net;
    private final Coaster coaster;
    private final Vector3d pos;
    private Vector3d f;
    private Vector3d u;
    private double step = 2.0;
    private TrackNode last;
    private TrackNode first;
    private final List<String[]> pending = new ArrayList<>();
    private final List<TrackNode> nodes = new ArrayList<>();
    private double length;

    public TrackBuilder(TrackNetwork net, Coaster coaster, Vector3d start, double yawDeg) {
        this.net = net;
        this.coaster = coaster;
        this.pos = new Vector3d(start);
        double y = Math.toRadians(yawDeg);
        this.f = new Vector3d(-Math.sin(y), 0, Math.cos(y));   // Minecraft yaw: 0 = south
        this.u = new Vector3d(0, 1, 0);
        emit();
    }

    public TrackBuilder step(double s) { this.step = s; return this; }
    public Vector3d pos() { return new Vector3d(pos); }
    public Vector3d forward() { return new Vector3d(f); }
    public TrackNode last() { return last; }
    public TrackNode first() { return first; }
    public List<TrackNode> nodes() { return nodes; }
    public double length() { return length; }

    /** Attach a (virtual) sign to the next node that is placed. */
    public TrackBuilder sign(String... lines) {
        pending.add(lines);
        return this;
    }

    /** Attach several (virtual) signs to the next node that is placed. */
    public TrackBuilder signs(String[]... many) {
        for (String[] l : many) pending.add(l);
        return this;
    }

    /** Attach a (virtual) sign to the most recent node. */
    public TrackBuilder signHere(String... lines) {
        last.signs().add(pad(lines));
        return this;
    }

    private static String[] pad(String[] l) {
        String[] o = new String[4];
        for (int i = 0; i < 4; i++) o[i] = i < l.length ? l[i] : "";
        return o;
    }

    private void emit() {
        TrackNode n = net.addNode(coaster, pos, u);
        for (String[] s : pending) n.signs().add(pad(s));
        pending.clear();
        if (last != null) net.connect(last, n);
        if (first == null) first = n;
        last = n;
        nodes.add(n);
    }

    private void rotate(double yawRad, double pitchRad, double rollRad) {
        if (yawRad != 0) {
            // right turn = clockwise seen from above = rotation around world Y by -yaw
            f = MathUtil.rotateAround(f, new Vector3d(0, 1, 0), -yawRad);
            u = MathUtil.rotateAround(u, new Vector3d(0, 1, 0), -yawRad);
        }
        if (pitchRad != 0) {
            Vector3d r = new Vector3d(f).cross(u).normalize();
            f = MathUtil.rotateAround(f, r, pitchRad);
            u = MathUtil.rotateAround(u, r, pitchRad);
        }
        if (rollRad != 0) u = MathUtil.rotateAround(u, f, rollRad);
        f.normalize();
        u = MathUtil.orthoUp(f, u);
    }

    /** Generic piece: over {@code len} blocks turn (yaw), pitch and roll gradually, optionally adding height. */
    public TrackBuilder segment(double len, double yawDeg, double pitchDeg, double rollDeg, double climb) {
        int n = Math.max(1, (int) Math.ceil(len / step));
        double ds = len / n;
        double y = Math.toRadians(yawDeg) / n, p = Math.toRadians(pitchDeg) / n, r = Math.toRadians(rollDeg) / n;
        for (int i = 0; i < n; i++) {
            rotate(y / 2, p / 2, r / 2);
            pos.add(new Vector3d(f).mul(ds)).add(0, climb / n, 0);
            rotate(y / 2, p / 2, r / 2);
            emit();
        }
        length += len;
        return this;
    }

    public TrackBuilder straight(double len) { return segment(len, 0, 0, 0, 0); }

    /** Flat or climbing turn with smooth banking in and out. */
    public TrackBuilder turn(double radius, double angleDeg, double bankDeg, double climb) {
        double len = Math.abs(Math.toRadians(angleDeg)) * radius;
        double b = bankDeg * Math.signum(angleDeg == 0 ? 1 : angleDeg);
        segment(len * 0.25, angleDeg * 0.25, 0, b, climb * 0.25);
        segment(len * 0.5, angleDeg * 0.5, 0, 0, climb * 0.5);
        segment(len * 0.25, angleDeg * 0.25, 0, -b, climb * 0.25);
        return this;
    }

    /** Pitch arc with a radius (vertical curve: into a lift, over a crest, into a drop ...). */
    public TrackBuilder pitch(double radius, double deg) {
        return segment(Math.abs(Math.toRadians(deg)) * radius, 0, deg, 0, 0);
    }

    public TrackBuilder roll(double len, double deg) { return segment(len, 0, 0, deg, 0); }

    /** Smooth hill (sin² profile) up by {@code height} and back down over {@code len}. Must start level. */
    public TrackBuilder hill(double len, double height) { return profile(len, s -> height * Math.pow(Math.sin(Math.PI * s / len), 2)); }

    /** Smooth height change (ease in/out) over {@code len}. Must start level. */
    public TrackBuilder ease(double len, double dy) { return profile(len, s -> dy * (1 - Math.cos(Math.PI * s / len)) / 2); }

    private TrackBuilder profile(double len, java.util.function.DoubleUnaryOperator h) {
        Vector3d horiz = MathUtil.safeNormalize(new Vector3d(f.x, 0, f.z), new Vector3d(0, 0, 1));
        Vector3d start = new Vector3d(pos);
        int n = Math.max(2, (int) Math.ceil(len / step));
        for (int i = 1; i <= n; i++) {
            double s = len * i / n;
            double dh = (h.applyAsDouble(s + 0.01) - h.applyAsDouble(s - 0.01)) / 0.02;
            pos.set(start).add(new Vector3d(horiz).mul(s)).add(0, h.applyAsDouble(s), 0);
            f = MathUtil.safeNormalize(new Vector3d(horiz).add(0, dh, 0), horiz);
            u = MathUtil.orthoUp(f, new Vector3d(0, 1, 0));
            emit();
        }
        f = new Vector3d(horiz);
        u = new Vector3d(0, 1, 0);
        length += len;
        return this;
    }

    /** Heartline roll: the rider's heart (h above the rail) stays on a straight line while the track rolls around it. */
    public TrackBuilder heartlineRoll(double len, double deg, double h) {
        Vector3d heart = new Vector3d(pos).add(new Vector3d(u).mul(h));
        Vector3d u0 = new Vector3d(u);
        Vector3d f0 = new Vector3d(f);
        int n = Math.max(6, (int) Math.ceil(len / step));
        for (int i = 1; i <= n; i++) {
            double s = len * i / n;
            double t = s / len;
            double eased = t * t * (3 - 2 * t);
            Vector3d ui = MathUtil.rotateAround(u0, f0, Math.toRadians(deg) * eased);
            pos.set(heart).add(new Vector3d(f0).mul(s)).sub(new Vector3d(ui).mul(h));
            u = ui;
            emit();
        }
        length += len;
        return this;
    }

    /** Smooth curve back to the first node and close the circuit. */
    public TrackBuilder returnToStart() {
        Vector3d target = first.pos();
        Vector3d targetDir = first.direction();
        Vector3d p0 = new Vector3d(pos), p1 = target;
        double d = p0.distance(p1);
        Vector3d m0 = new Vector3d(f).mul(d * 1.2), m1 = new Vector3d(targetDir).mul(d * 1.2);
        int n = Math.max(3, (int) Math.ceil(d * 1.3 / step));
        for (int i = 1; i < n; i++) {
            double t = (double) i / n;
            double h00 = 2 * t * t * t - 3 * t * t + 1, h10 = t * t * t - 2 * t * t + t, h01 = -2 * t * t * t + 3 * t * t, h11 = t * t * t - t * t;
            Vector3d p = new Vector3d(p0).mul(h00).add(new Vector3d(m0).mul(h10)).add(new Vector3d(p1).mul(h01)).add(new Vector3d(m1).mul(h11));
            Vector3d dp = new Vector3d(p0).mul(6 * t * t - 6 * t).add(new Vector3d(m0).mul(3 * t * t - 4 * t + 1))
                    .add(new Vector3d(p1).mul(-6 * t * t + 6 * t)).add(new Vector3d(m1).mul(3 * t * t - 2 * t));
            pos.set(p);
            f = MathUtil.safeNormalize(dp, f);
            // bank a little into the curve
            Vector3d horiz = new Vector3d(f.x, 0, f.z);
            u = MathUtil.orthoUp(f, new Vector3d(0, 1, 0));
            if (horiz.lengthSquared() < 1e-6) u = MathUtil.orthoUp(f, u);
            emit();
        }
        net.connect(last, first);
        length += d * 1.2;
        return this;
    }

    // ------------------------------------------------------------------ analytic helpers

    /** Height change of a pitch arc from pitch a to pitch b (degrees) with radius r. */
    public static double arcDy(double r, double fromDeg, double toDeg) {
        double a = Math.toRadians(fromDeg), b = Math.toRadians(toDeg);
        return toDeg >= fromDeg ? r * (Math.cos(a) - Math.cos(b)) : r * (Math.cos(b) - Math.cos(a));
    }

    public double currentPitchDeg() { return Math.toDegrees(Math.asin(MathUtil.clamp(f.y, -1, 1))); }
}
