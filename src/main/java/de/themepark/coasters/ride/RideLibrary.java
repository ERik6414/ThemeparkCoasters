package de.themepark.coasters.ride;

import de.themepark.coasters.ThemeparkCoasters;
import de.themepark.coasters.track.Coaster;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.train.Train;
import de.themepark.coasters.train.TrainType;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.joml.Vector3d;

import java.util.*;

/**
 * Ready-made rides. Layouts follow the published facts of the real rides (height, length, elements, order) as closely
 * as the turtle builder allows; exact construction plans are not public, so curve radii are estimates.
 */
public final class RideLibrary {
    private final ThemeparkCoasters plugin;

    public RideLibrary(ThemeparkCoasters plugin) { this.plugin = plugin; }

    public record Result(Coaster coaster, List<Train> trains, int sceneryBlocks, double length, String info) {}

    public static final Map<String, String> RIDES = new LinkedHashMap<>();
    static {
        RIDES.put("kaernan", "Schwur des Kärnan (Hansa-Park): Gerstlauer Infinity Coaster, 73 m vertikaler Lift mit Rückwärts-Freifall, 97°-Drop, Herzfigur, Airtime-Hügel, Oktopus-Arme, Heartline Roll – ca. 1235 m, 4 Wagen à 4 Sitze");
        RIDES.put("krake", "Krake (Heide Park): B&M Dive Coaster, 41 m Kettenlift, Haltebremse über dem 87°-Drop, Splash-Zone, Immelmann, Camelback – ca. 476 m, 3 Reihen à 6 Sitze");
    }

    public Result build(String ride, Location origin, boolean scenery, int trainCount) {
        return switch (ride.toLowerCase(Locale.ROOT)) {
            case "kaernan", "kärnan", "schwurdeskaernan", "karnan" -> kaernan(origin, scenery, trainCount);
            case "krake" -> krake(origin, scenery, trainCount);
            default -> null;
        };
    }

    private static String[] s(String... l) { return l; }

    // ------------------------------------------------------------------ Krake

    private Result krake(Location origin, boolean scenery, int trainCount) {
        World w = origin.getWorld();
        Coaster c = plugin.network().createCoaster(w, plugin.network().freeName(w, "krake"));
        c.setStyle(new Coaster.TrackStyle(true, Material.LIGHT_BLUE_TERRACOTTA, Material.CYAN_TERRACOTTA, Material.CYAN_TERRACOTTA, 1.1, 1.8));
        double base = origin.getBlockY() + 1.2;
        TrackBuilder b = new TrackBuilder(plugin.network(), c, new Vector3d(origin.getBlockX() + 0.5, base, origin.getBlockZ() + 0.5), origin.getYaw());
        // station (train stops centred on the station node)
        b.straight(10);
        b.signs(s("[+train]", "coaster auto 0.3", "-", "20s"), s("[+train]", "title", "&b&lKrake", "&3Heide Park"));
        b.straight(2);
        TrackNode station = b.last();
        station.setDestination("Krake Station");
        b.straight(12);
        // out of the station, 180° turn to the lift
        b.turn(7, 180, 0, 0);
        b.sign(s("[+train]", "blocksection", "", "0.3")).straight(4);
        b.sign(s("[+train]", "lift", "0.3")).straight(2);
        b.pitch(11.5, 40);
        double liftClimb = 41 - TrackBuilder.arcDy(11.5, 0, 40) - TrackBuilder.arcDy(11.5, 40, 0);
        b.straight(liftClimb / Math.sin(Math.toRadians(40)));
        b.pitch(11.5, -40);
        b.sign(s("[+train]", "lift", "end"));
        b.straight(5);
        b.turn(8, 90, 0, 0);
        b.straight(5);
        // holding brake at the edge – the front row hangs over the drop
        b.signs(s("[+train]", "holdandrelease", "4", "1.5"), s("[+train]", "title", "&3...", "&7Die Krake wartet"));
        b.straight(3);
        // 87° drop into the splash zone
        double top = b.pos().y;
        b.pitch(6, -87);
        double bottom = base + 0.3;
        double drop = (top - bottom) - Math.abs(TrackBuilder.arcDy(6, 0, -87)) - Math.abs(TrackBuilder.arcDy(9, -87, 0));
        b.straight(Math.max(4, drop / Math.sin(Math.toRadians(87))));
        b.pitch(9, 87);
        // splash zone
        b.straight(4);
        b.sign(s("[+train]", "splash", "5")).straight(4);
        b.sign(s("[+train]", "photo", "&b&lKrake &3Heide Park")).straight(6);
        // Immelmann
        b.pitch(11, 180);
        b.roll(12, 180);
        // descending banked turn
        b.turn(10, -90, 55, -10);
        // camelback (airtime)
        b.hill(30, 10);
        b.ease(14, -8);
        b.turn(9, 90, 50, 0);
        // brake run + block
        b.sign(s("[+train]", "brakeandslow", "18,0.2")).straight(20);
        b.sign(s("[+train]", "blocksection", "", "0.2")).straight(6);
        b.ease(Math.max(6, Math.abs(b.pos().y - base) * 4), base - b.pos().y);
        b.returnToStart();
        TrainType type = plugin.trainTypes().get("krake");
        return finish(c, b, station, type, scenery ? new SceneryBuilder(Material.LIGHT_GRAY_CONCRETE, base) : null, trainCount, "krake");
    }

    // ------------------------------------------------------------------ Schwur des Kärnan

    private Result kaernan(Location origin, boolean scenery, int trainCount) {
        World w = origin.getWorld();
        Coaster c = plugin.network().createCoaster(w, plugin.network().freeName(w, "kaernan"));
        c.setStyle(new Coaster.TrackStyle(true, Material.LIME_TERRACOTTA, Material.GREEN_TERRACOTTA, Material.GREEN_TERRACOTTA, 1.1, 1.8));
        double base = origin.getBlockY() + 1.2;
        TrackBuilder b = new TrackBuilder(plugin.network(), c, new Vector3d(origin.getBlockX() + 0.5, base, origin.getBlockZ() + 0.5), origin.getYaw());
        // station (Klippenkeller)
        b.straight(12);
        b.signs(s("[+train]", "coaster auto 0.3", "-", "25s"), s("[+train]", "title", "&2&lDer Schwur des Kärnan", "&aHansa-Park"));
        b.straight(2);
        TrackNode station = b.last();
        station.setDestination("Kärnan Station");
        b.straight(14);
        // dark indoor section in the tower base
        b.sign(s("[+train]", "title", "&8Der Turm erwacht ...", ""));
        b.turn(10, -90, 20, 0);
        b.straight(20);
        b.turn(10, 90, 25, 0);
        b.straight(8);
        b.turn(9, -60, 25, 0);
        b.turn(9, 60, 25, 0);
        b.sign(s("[+train]", "blocksection", "", "0.3")).straight(6);
        // vertical lift with backward free fall
        b.sign(s("[+train]", "lift", "0.32")).straight(4);
        b.pitch(6, 90);
        double vertical = 73 - TrackBuilder.arcDy(6, 0, 90) - TrackBuilder.arcDy(6, 90, 0);
        b.straight(vertical * 0.5);
        b.signs(s("[+train]", "rollback", "12", "2"), s("[+train]", "title", "&c&lKÄRNAN!", "&7rückwärts in die Tiefe"));
        b.straight(vertical * 0.5);
        b.pitch(6, -90);
        b.sign(s("[+train]", "lift", "end"));
        b.straight(4);
        // 97° drop – steeper than vertical
        b.straight(2);
        double top = b.pos().y;
        b.pitch(7, -97);
        double bottom = base + 1.0;
        double straight = ((top - bottom) - Math.abs(TrackBuilder.arcDy(7, 0, -97)) - Math.abs(TrackBuilder.arcDy(10, -97, 0))) / Math.sin(Math.toRadians(97));
        b.straight(Math.max(4, straight));
        b.pitch(10, 97);
        b.sign(s("[+train]", "photo", "&2&lDer Schwur des Kärnan")).straight(10);
        // heart shaped figure: steep climbing turn and the way back down
        b.ease(40, 30);
        b.turn(16, -180, 85, 8);
        b.ease(36, -34);
        // airtime hill outdoors
        b.straight(4);
        b.hill(60, 22);
        b.straight(6);
        b.turn(15, 270, 55, -6);
        // octopus arm section: low, quick banked turns
        for (int arm = 0; arm < 6; arm++) b.turn(13, arm % 2 == 0 ? 90 : -90, 65, arm % 2 == 0 ? 2 : -2);
        // overbanked curve
        b.ease(20, 8);
        b.turn(18, 180, 110, 0);
        b.ease(20, -10);
        // heartline roll near the end
        b.straight(4);
        b.heartlineRoll(36, 360, 1.1);
        b.straight(4);
        b.turn(14, 90, 40, 0);
        // brakes, block and back into the station
        b.sign(s("[+train]", "brakeandslow", "25,0.2")).straight(26);
        b.sign(s("[+train]", "blocksection", "", "0.2")).straight(6);
        b.ease(Math.max(6, Math.abs(b.pos().y - base) * 4), base - b.pos().y);
        b.returnToStart();
        TrainType type = plugin.trainTypes().get("kaernan");
        SceneryBuilder sc = scenery ? new SceneryBuilder(Material.LIME_TERRACOTTA, base) : null;
        if (sc != null) sc.tower(true);
        return finish(c, b, station, type, sc, trainCount, "kaernan");
    }

    // ------------------------------------------------------------------ common

    private Result finish(Coaster c, TrackBuilder b, TrackNode station, TrainType type, SceneryBuilder scenery, int trainCount, String name) {
        int blocks = 0;
        if (scenery != null) blocks = scenery.build(c, b, station);
        c.markDirty();
        try { plugin.storage().save(c); } catch (Exception ignored) {}
        List<Train> trains = new ArrayList<>();
        if (type != null && trainCount > 0) {
            Train t = plugin.trains().spawnAt(type, station, station.direction(), name);
            if (t != null) trains.add(t);
            // further trains wait on the block brake before the station
            // further trains are placed on block brakes, starting with the last one before the station
            List<TrackNode> blockNodes = new ArrayList<>();
            for (TrackNode n : c.nodes()) for (String[] sl : n.signs()) if (sl[1].startsWith("blocksection")) blockNodes.add(n);
            Collections.reverse(blockNodes);
            for (int i = 1; i < trainCount; i++) {
                TrackNode block = i - 1 < blockNodes.size() ? blockNodes.get(i - 1) : null;
                if (block == null) break;
                Train t2 = plugin.trains().spawnAt(type, block, block.direction(), name);
                if (t2 != null) trains.add(t2);
            }
        }
        return new Result(c, trains, blocks, c.trackLength(),
                c.nodes().size() + " Nodes, " + Math.round(c.trackLength()) + " m Strecke");
    }
}
