package de.themepark.coasters.util;

import org.bukkit.Location;
import org.bukkit.World;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Small vector / rotation helpers used by tracks, trains and the ride builder. */
public final class MathUtil {
    private MathUtil() {}

    public static final Vector3d UP = new Vector3d(0, 1, 0);

    public static Vector3d v(double x, double y, double z) { return new Vector3d(x, y, z); }

    public static Vector3d copy(Vector3d v) { return new Vector3d(v); }

    public static Vector3d lerp(Vector3d a, Vector3d b, double t) {
        return new Vector3d(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
    }

    public static Vector3d safeNormalize(Vector3d v, Vector3d fallback) {
        double l = v.length();
        if (l < 1e-9) return new Vector3d(fallback);
        return new Vector3d(v).div(l);
    }

    /** Make {@code up} perpendicular to {@code forward} (both returned normalized). */
    public static Vector3d orthoUp(Vector3d forward, Vector3d up) {
        Vector3d f = safeNormalize(forward, new Vector3d(0, 0, 1));
        Vector3d u = new Vector3d(up).sub(new Vector3d(f).mul(up.dot(f)));
        if (u.lengthSquared() < 1e-9) {
            // forward is (anti)parallel to up: pick any perpendicular vector
            Vector3d alt = Math.abs(f.y) > 0.9 ? new Vector3d(0, 0, 1) : new Vector3d(0, 1, 0);
            u = alt.sub(new Vector3d(f).mul(alt.dot(f)));
        }
        return u.normalize();
    }

    /**
     * Rotation that maps model space (model faces -Z, +Y up, +X = its right) onto a world frame with
     * the given forward and up directions.
     */
    public static Quaterniond frameRotation(Vector3d forward, Vector3d up) {
        Vector3d f = safeNormalize(forward, new Vector3d(0, 0, 1));
        Vector3d u = orthoUp(f, up);
        Vector3d r = new Vector3d(f).cross(u).normalize();   // model +X
        Vector3d back = new Vector3d(f).negate();             // model +Z
        Matrix3d m = new Matrix3d(
                r.x, r.y, r.z,
                u.x, u.y, u.z,
                back.x, back.y, back.z);
        return new Quaterniond().setFromNormalized(m).normalize();
    }

    public static Quaternionf toF(Quaterniond q) {
        return new Quaternionf((float) q.x, (float) q.y, (float) q.z, (float) q.w);
    }

    public static Vector3f toF(Vector3d v) { return new Vector3f((float) v.x, (float) v.y, (float) v.z); }

    public static Vector3d rotate(Quaterniond q, Vector3d v) { return q.transform(new Vector3d(v)); }

    public static Location loc(World w, Vector3d p) { return new Location(w, p.x, p.y, p.z, 0f, 0f); }

    public static Vector3d of(Location l) { return new Vector3d(l.getX(), l.getY(), l.getZ()); }

    /** Rotate vector v around a (normalized) axis by angle (radians). */
    public static Vector3d rotateAround(Vector3d v, Vector3d axis, double angle) {
        return new Quaterniond().fromAxisAngleRad(axis.x, axis.y, axis.z, angle).transform(new Vector3d(v));
    }

    public static double clamp(double v, double lo, double hi) { return v < lo ? lo : (v > hi ? hi : v); }

    public static String fmt(double d) { return String.format(java.util.Locale.ROOT, "%.3f", d); }

    /** Parse a number with optional unit: "10", "2.5s" (seconds -> ticks), "20t" (ticks), "36km/h" (-> blocks/tick). */
    public static double parseSpeed(String s, double def) {
        if (s == null || s.isBlank()) return def;
        s = s.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            if (s.endsWith("km/h") || s.endsWith("kmh")) return Double.parseDouble(s.replace("km/h", "").replace("kmh", "")) / 3.6 / 20.0;
            if (s.endsWith("m/s")) return Double.parseDouble(s.replace("m/s", "")) / 20.0;
            if (s.endsWith("b/t")) return Double.parseDouble(s.replace("b/t", ""));
            return Double.parseDouble(s);
        } catch (NumberFormatException e) { return def; }
    }

    /** Parse a duration into ticks: "5" (seconds), "5s", "100t", "1m". */
    public static int parseTicks(String s, int def) {
        if (s == null || s.isBlank()) return def;
        s = s.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            if (s.endsWith("t")) return (int) Math.round(Double.parseDouble(s.substring(0, s.length() - 1)));
            if (s.endsWith("ms")) return (int) Math.round(Double.parseDouble(s.substring(0, s.length() - 2)) / 50.0);
            if (s.endsWith("s")) return (int) Math.round(Double.parseDouble(s.substring(0, s.length() - 1)) * 20.0);
            if (s.endsWith("m")) return (int) Math.round(Double.parseDouble(s.substring(0, s.length() - 1)) * 1200.0);
            return (int) Math.round(Double.parseDouble(s) * 20.0);
        } catch (NumberFormatException e) { return def; }
    }

    public static double parseDouble(String s, double def) {
        if (s == null || s.isBlank()) return def;
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return def; }
    }
}
