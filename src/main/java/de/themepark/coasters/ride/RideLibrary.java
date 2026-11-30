package de.themepark.coasters.ride;

import de.themepark.coasters.ThemeparkCoasters;
import de.themepark.coasters.track.Coaster;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.train.Train;
import de.themepark.coasters.train.TrainType;
import de.themepark.coasters.util.MathUtil;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.joml.Vector3d;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/**
 * Ready-made rides.
 * <ul>
 *   <li>Schwur des Kärnan: real ground plan from OpenStreetMap (1 m = 1 block), tower with vertical lift and drop,
 *   heights estimated (see tools/gen_kaernan.py).</li>
 *   <li>Krake: built from its published elements with the turtle builder.</li>
 * </ul>
 * The track is built from real blocks (rails + spine); the display-entity track renderer is switched off for these rides.
 */
public final class RideLibrary {
    private final ThemeparkCoasters plugin;

    public RideLibrary(ThemeparkCoasters plugin) { this.plugin = plugin; }

    public record Result(Coaster coaster, List<Train> trains, int sceneryBlocks, double length, String info) {}

    public static final Map<String, String> RIDES = new LinkedHashMap<>();
    static {
        RIDES.put("kaernan", "Schwur des Kärnan (Hansa-Park): echter Grundriss aus OpenStreetMap, 79-m-Turm mit 73 m Vertikallift, Rückwärts-Freifall und 67-m-Drop (90°), Oktopus-Arm, überhöhte Kurve, Airtime-Hügel, Heartline Roll – ca. 1190 m, 4 Wagen à 4 Sitze");
        RIDES.put("krake", "Krake (Heide Park): B&M Dive Coaster, 41 m Kettenlift, Haltebremse über dem 87°-Drop, Splash-Zone, Immelmann, Camelback – ca. 445 m, 3 Reihen à 6 Sitze");
    }

    public Result build(String ride, Location origin, boolean scenery, int trainCount) {
        return switch (ride.toLowerCase(Locale.ROOT)) {
            case "kaernan", "kärnan", "schwurdeskaernan", "karnan" -> kaernan(origin, scenery, trainCount);
            case "krake" -> krake(origin, scenery, trainCount);
            default -> null;
        };
    }

    private static String[] s(String... l) { return l; }

    public Path sceneryLog(Coaster c) {
        return plugin.getDataFolder().toPath().resolve("scenery").resolve(c.world().getName()).resolve(c.name() + ".log");
    }

    // ------------------------------------------------------------------ Krake

    private Result krake(Location origin, boolean scenery, int trainCount) {
        World w = origin.getWorld();
        Coaster c = plugin.network().createCoaster(w, plugin.network().freeName(w, "krake"));
        c.setStyle(Coaster.TrackStyle.INVISIBLE);
        double base = origin.getBlockY() + 1.2;
        TrackBuilder b = new TrackBuilder(plugin.network(), c, new Vector3d(origin.getBlockX() + 0.5, base, origin.getBlockZ() + 0.5), origin.getYaw());
        b.straight(10);
        b.signs(s("[+train]", "coaster auto 0.3", "-", "20s"), s("[+train]", "title", "&b&lKrake", "&3Heide Park"));
        b.straight(2);
        TrackNode station = b.last();
        station.setDestination("Krake Station");
        b.straight(12);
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
        b.signs(s("[+train]", "holdandrelease", "4", "1.5"), s("[+train]", "title", "&3...", "&7Die Krake wartet"));
        b.straight(3);
        double top = b.pos().y;
        b.pitch(6, -87);
        double bottom = base + 0.3;
        double drop = (top - bottom) - Math.abs(TrackBuilder.arcDy(6, 0, -87)) - Math.abs(TrackBuilder.arcDy(9, -87, 0));
        b.straight(Math.max(4, drop / Math.sin(Math.toRadians(87))));
        b.pitch(9, 87);
        b.straight(4);
        b.sign(s("[+train]", "splash", "5")).straight(4);
        b.sign(s("[+train]", "photo", "&b&lKrake &3Heide Park")).straight(6);
        b.pitch(11, 180);
        b.roll(12, 180);
        b.turn(10, -90, 55, -10);
        b.hill(30, 10);
        b.ease(14, -8);
        b.turn(9, 90, 50, 0);
        b.sign(s("[+train]", "brakeandslow", "18,0.2")).straight(20);
        b.sign(s("[+train]", "blocksection", "", "0.2")).straight(6);
        b.ease(Math.max(6, Math.abs(b.pos().y - base) * 4), base - b.pos().y);
        b.returnToStart();

        BlockRecorder rec = new BlockRecorder(w);
        new BlockTrackBuilder(Material.LIGHT_BLUE_TERRACOTTA, Material.BLUE_TERRACOTTA, 2.0).build(c, rec);
        if (scenery) {
            SceneryBuilder sc = new SceneryBuilder(rec, Material.LIGHT_GRAY_CONCRETE, base);
            sc.supports(b.nodes(), Set.of());
            sc.platform(station, 12);
            for (TrackNode n : b.nodes()) for (String[] sl : n.signs()) if (sl[1].startsWith("splash")) sc.pool(n);
        }
        return finish(c, station, plugin.trainTypes().get("krake"), rec, trainCount, "krake");
    }

    // ------------------------------------------------------------------ Schwur des Kärnan

    private Result kaernan(Location origin, boolean scenery, int trainCount) {
        World w = origin.getWorld();
        List<String> lines = new ArrayList<>();
        try (InputStream in = plugin.getResource("rides/kaernan.csv")) {
            if (in == null) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String l; (l = r.readLine()) != null; ) if (!l.isBlank() && !l.startsWith("#")) lines.add(l);
        } catch (Exception e) {
            plugin.getLogger().warning("rides/kaernan.csv fehlt: " + e);
            return null;
        }
        record Row(Vector3d pos, Vector3d up, String flags, List<String[]> signs) {}
        List<Row> rows = new ArrayList<>();
        for (String l : lines) {
            String[] p = l.split(",", 8);
            List<String[]> signs = new ArrayList<>();
            if (p.length > 7 && !p[7].isBlank()) {
                for (String sg : p[7].split("§§")) {
                    String[] sl = sg.split("\\|", -1);
                    String[] four = new String[4];
                    for (int i = 0; i < 4; i++) four[i] = i < sl.length ? sl[i] : "";
                    signs.add(four);
                }
            }
            rows.add(new Row(new Vector3d(d(p[0]), d(p[1]), d(p[2])), new Vector3d(d(p[3]), d(p[4]), d(p[5])), p.length > 6 ? p[6] : "", signs));
        }
        // turn the layout so the station points where the player looks, station node at the player position
        int st = 0;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).flags.contains("s")) { st = i; break; }
        Vector3d stationPos = rows.get(st).pos;
        Vector3d stDir = new Vector3d(rows.get(st + 1).pos).sub(rows.get(Math.max(0, st - 1)).pos);
        double layoutYaw = Math.atan2(-stDir.x, stDir.z);
        double targetYaw = Math.toRadians(Math.round(origin.getYaw() / 90f) * 90f);
        double rot = -(targetYaw - layoutYaw);
        double base = origin.getBlockY() + 1.2;
        Vector3d o = new Vector3d(origin.getBlockX() + 0.5, base, origin.getBlockZ() + 0.5);
        Vector3d axis = new Vector3d(0, 1, 0);

        Coaster c = plugin.network().createCoaster(w, plugin.network().freeName(w, "kaernan"));
        c.setStyle(Coaster.TrackStyle.INVISIBLE);
        List<TrackNode> nodes = new ArrayList<>();
        List<TrackNode> indoor = new ArrayList<>();
        Set<TrackNode> noSupport = new HashSet<>();
        TrackNode station = null, prev = null;
        for (Row row : rows) {
            Vector3d p = MathUtil.rotateAround(new Vector3d(row.pos).sub(stationPos), axis, rot).add(o);
            Vector3d up = MathUtil.rotateAround(row.up, axis, rot);
            TrackNode n = plugin.network().addNode(c, p, up);
            for (String[] sg : row.signs) n.signs().add(sg);
            if (prev != null) plugin.network().connect(prev, n);
            prev = n;
            nodes.add(n);
            if (row.flags.contains("i")) { indoor.add(n); noSupport.add(n); }
            if (row.flags.contains("t")) noSupport.add(n);
            if (row.flags.contains("s") && station == null) station = n;
        }
        plugin.network().connect(prev, nodes.get(0));
        if (station == null) station = nodes.get(0);
        station.setDestination("Kärnan Station");

        BlockRecorder rec = new BlockRecorder(w);
        new BlockTrackBuilder(Material.LIME_TERRACOTTA, Material.GREEN_TERRACOTTA, 2.0).build(c, rec);
        if (scenery) {
            SceneryBuilder sc = new SceneryBuilder(rec, Material.GREEN_CONCRETE, base);
            sc.supports(nodes, noSupport);
            sc.platform(station, 6);
            sc.hall(indoor, Material.DEEPSLATE_BRICKS, Material.DARK_OAK_PLANKS);
            sc.tower(nodes);
        }
        return finish(c, station, plugin.trainTypes().get("kaernan"), rec, trainCount, "kaernan");
    }

    private static double d(String s) { return Double.parseDouble(s.trim()); }

    // ------------------------------------------------------------------ common

    private Result finish(Coaster c, TrackNode station, TrainType type, BlockRecorder rec, int trainCount, String name) {
        try { rec.save(sceneryLog(c)); } catch (Exception e) { plugin.getLogger().warning("Szenerie-Protokoll: " + e.getMessage()); }
        c.markDirty();
        try { plugin.storage().save(c); } catch (Exception ignored) {}
        List<Train> trains = new ArrayList<>();
        if (type != null && trainCount > 0) {
            Train t = plugin.trains().spawnAt(type, station, station.direction(), name);
            if (t != null) trains.add(t);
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
        return new Result(c, trains, rec.placed(), c.trackLength(),
                c.nodes().size() + " Nodes, " + Math.round(c.trackLength()) + " m Strecke");
    }

    /** Remove a ride: trains, track, and every block that was placed for it (restored from the scenery log). */
    public int remove(Coaster c) {
        for (Train t : new ArrayList<>(plugin.trains().all())) {
            for (var car : t.cars()) if (car.position().connection().a().coaster() == c) { plugin.trains().destroy(t); break; }
        }
        int restored = 0;
        try { restored = BlockRecorder.restore(c.world(), sceneryLog(c)); } catch (Exception e) { plugin.getLogger().warning(e.getMessage()); }
        plugin.storage().deleteFile(c);
        plugin.network().deleteCoaster(c);
        return restored;
    }

    /** Clear scenery of rides built before the scenery log existed: known ride materials in the area of the track. */
    public int clearLegacy(Coaster c, int groundY) {
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE, maxY = groundY;
        for (TrackNode n : c.nodes()) {
            Vector3d p = n.posRef();
            minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
            minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
            maxY = Math.max(maxY, p.y);
        }
        Set<Material> ride = EnumSet.of(Material.LIME_TERRACOTTA, Material.GREEN_TERRACOTTA, Material.LIGHT_GRAY_CONCRETE, Material.POLISHED_ANDESITE,
                Material.STONE_BRICKS, Material.CHISELED_STONE_BRICKS, Material.IRON_BARS, Material.STONE_BRICK_WALL, Material.PRISMARINE_BRICKS, Material.WATER);
        World w = c.world();
        int n = 0;
        for (int x = (int) minX - 14; x <= (int) maxX + 14; x++)
            for (int z = (int) minZ - 14; z <= (int) maxZ + 14; z++)
                for (int y = groundY - 1; y <= (int) maxY + 12; y++) {
                    var b = w.getBlockAt(x, y, z);
                    if (!ride.contains(b.getType())) continue;
                    b.setType(y < groundY ? Material.GRASS_BLOCK : Material.AIR, false);
                    n++;
                }
        return n;
    }
}
