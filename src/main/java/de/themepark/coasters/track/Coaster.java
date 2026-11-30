package de.themepark.coasters.track;

import org.bukkit.Material;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;

/** A named group of nodes (one ride). Saved as one CSV file. */
public final class Coaster {
    private final String name;
    private final World world;
    final List<TrackNode> nodes = new ArrayList<>();
    private boolean locked;
    private boolean dirty;
    /** Visual style of the rendered track. */
    private TrackStyle style = TrackStyle.DEFAULT;

    public Coaster(String name, World world) {
        this.name = name;
        this.world = world;
    }

    public String name() { return name; }
    public World world() { return world; }
    public List<TrackNode> nodes() { return java.util.Collections.unmodifiableList(nodes); }
    public boolean locked() { return locked; }
    public void setLocked(boolean l) { locked = l; dirty = true; }
    public boolean dirty() { return dirty; }
    public void markDirty() { dirty = true; }
    void clearDirty() { dirty = false; }
    public TrackStyle style() { return style; }
    public void setStyle(TrackStyle s) { style = s; dirty = true; }

    /** How the track is drawn with block displays. */
    public record TrackStyle(boolean visible, Material rail, Material spine, Material tie, double gauge, double tieSpacing) {
        public static final TrackStyle DEFAULT = new TrackStyle(true, Material.LIGHT_GRAY_CONCRETE, Material.GRAY_CONCRETE, Material.GRAY_CONCRETE, 1.0, 2.0);
        public static final TrackStyle INVISIBLE = new TrackStyle(false, Material.AIR, Material.AIR, Material.AIR, 1.0, 2.0);

        public String serialize() {
            return visible + ";" + rail + ";" + spine + ";" + tie + ";" + gauge + ";" + tieSpacing;
        }

        public static TrackStyle parse(String s) {
            try {
                String[] p = s.split(";");
                return new TrackStyle(Boolean.parseBoolean(p[0]), Material.valueOf(p[1]), Material.valueOf(p[2]), Material.valueOf(p[3]),
                        Double.parseDouble(p[4]), Double.parseDouble(p[5]));
            } catch (Exception e) {
                return DEFAULT;
            }
        }

        public TrackStyle withVisible(boolean v) { return new TrackStyle(v, rail, spine, tie, gauge, tieSpacing); }
    }

    public List<TrackConnection> connections() {
        List<TrackConnection> out = new ArrayList<>();
        for (TrackNode n : nodes) for (TrackConnection c : n.connections) if (c.a() == n) out.add(c);
        return out;
    }

    public double trackLength() {
        double l = 0;
        for (TrackConnection c : connections()) l += c.length();
        return l;
    }
}
