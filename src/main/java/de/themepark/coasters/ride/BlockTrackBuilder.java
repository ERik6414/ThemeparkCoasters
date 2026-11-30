package de.themepark.coasters.ride;

import de.themepark.coasters.track.Coaster;
import de.themepark.coasters.track.TrackConnection;
import de.themepark.coasters.util.MathUtil;
import org.bukkit.Material;
import org.joml.Vector3d;

/**
 * Builds the coaster track out of real blocks along the spline: two running rails directly under the train and a
 * spine below them. The train then visibly runs on blocks (no display-entity rails).
 */
public final class BlockTrackBuilder {
    private final Material rail;
    private final Material spine;
    private final double gauge;

    public BlockTrackBuilder(Material rail, Material spine, double gauge) {
        this.rail = rail;
        this.spine = spine;
        this.gauge = gauge;
    }

    public int build(Coaster c, BlockRecorder rec) {
        int before = rec.placed();
        for (TrackConnection con : c.connections()) {
            double len = con.length();
            for (double d = 0; d <= len; d += 0.25) {
                Vector3d p = con.posAt(d);
                Vector3d f = con.dirAt(d);
                Vector3d u = MathUtil.orthoUp(f, con.upAt(d));
                Vector3d r = new Vector3d(u).cross(f).normalize();
                for (int side : new int[]{-1, 1}) {
                    Vector3d q = new Vector3d(p).add(new Vector3d(r).mul(side * gauge / 2)).sub(new Vector3d(u).mul(0.55));
                    rec.set(fl(q.x), fl(q.y), fl(q.z), rail, false);
                }
                Vector3d s = new Vector3d(p).sub(new Vector3d(u).mul(1.55));
                rec.set(fl(s.x), fl(s.y), fl(s.z), spine, false);
            }
        }
        return rec.placed() - before;
    }

    private static int fl(double v) { return (int) Math.floor(v); }
}
