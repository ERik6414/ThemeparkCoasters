package de.themepark.coasters.train;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.joml.Vector3d;

import java.io.File;
import java.util.*;

/**
 * Definition of a train: number of cars, spacing, seats, lap bars and the model shown for every car.
 * All local coordinates are in blocks; the car faces -Z (model convention), +Y is up, +X is the car's right.
 */
public final class TrainType {
    public final String id;
    public final String displayName;
    public final int cars;
    public final double carSpacing;
    public final double wheelDistance;
    public final double rideHeight;
    public final String carModel;        // item model key (resource pack) or null
    public final double carModelScale;
    public final double carModelOffsetY; // shift of the item model's origin inside the 16x16 grid (see ResourcePack docs)
    public final String lapbarModel;     // item model key or null
    public final double lapbarModelScale;
    public final double lapbarOpenAngle; // degrees around local X (+ = top tilts forward)
    public final double lapbarOpenLift;  // blocks along local Y
    public final int lapbarTicks;
    public final double riderOffsetY;    // seat entity height relative to the seat surface
    public final List<Seat> seats;
    public final List<Box> fallbackBoxes;     // block-display fallback car
    public final List<Box> fallbackLapbar;    // block-display fallback lap bar (relative to hinge)

    public record Seat(Vector3d pos, Vector3d hinge) {}
    public record Box(Vector3d min, Vector3d max, Material material) {}

    public TrainType(String id, String displayName, int cars, double carSpacing, double wheelDistance, double rideHeight,
                     String carModel, double carModelScale, double carModelOffsetY, String lapbarModel, double lapbarModelScale,
                     double lapbarOpenAngle, double lapbarOpenLift, int lapbarTicks, double riderOffsetY,
                     List<Seat> seats, List<Box> fallbackBoxes, List<Box> fallbackLapbar) {
        this.id = id;
        this.displayName = displayName;
        this.cars = cars;
        this.carSpacing = carSpacing;
        this.wheelDistance = wheelDistance;
        this.rideHeight = rideHeight;
        this.carModel = carModel;
        this.carModelScale = carModelScale;
        this.carModelOffsetY = carModelOffsetY;
        this.lapbarModel = lapbarModel;
        this.lapbarModelScale = lapbarModelScale;
        this.lapbarOpenAngle = lapbarOpenAngle;
        this.lapbarOpenLift = lapbarOpenLift;
        this.lapbarTicks = lapbarTicks;
        this.riderOffsetY = riderOffsetY;
        this.seats = seats;
        this.fallbackBoxes = fallbackBoxes;
        this.fallbackLapbar = fallbackLapbar;
    }

    public double length() { return (cars - 1) * carSpacing + carSpacing; }

    // ------------------------------------------------------------------ registry

    public static final class Registry {
        private final Map<String, TrainType> types = new LinkedHashMap<>();

        public Collection<TrainType> all() { return types.values(); }
        public TrainType get(String id) { return id == null ? null : types.get(id.toLowerCase(Locale.ROOT)); }
        public Set<String> ids() { return types.keySet(); }
        public void put(TrainType t) { types.put(t.id.toLowerCase(Locale.ROOT), t); }

        public void loadDefaults() {
            types.clear();
            put(kaernan());
            put(krake());
            put(classic());
        }

        /** Additional / overriding types from trains.yml. */
        public void load(File file, java.util.logging.Logger log) {
            if (!file.exists()) return;
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            ConfigurationSection root = y.getConfigurationSection("trains");
            if (root == null) return;
            for (String id : root.getKeys(false)) {
                try {
                    put(fromConfig(id, root.getConfigurationSection(id)));
                } catch (Exception e) {
                    log.warning("Zugtyp " + id + " in trains.yml ist fehlerhaft: " + e.getMessage());
                }
            }
        }
    }

    private static TrainType fromConfig(String id, ConfigurationSection s) {
        TrainType base = switch (s.getString("base", "classic").toLowerCase(Locale.ROOT)) {
            case "kaernan" -> kaernan();
            case "krake" -> krake();
            default -> classic();
        };
        List<Seat> seats = new ArrayList<>();
        if (s.isList("seats")) {
            for (Object o : s.getList("seats")) {
                List<?> l = (List<?>) o;
                Vector3d p = new Vector3d(num(l, 0), num(l, 1), num(l, 2));
                Vector3d h = l.size() >= 6 ? new Vector3d(num(l, 3), num(l, 4), num(l, 5)) : new Vector3d(p.x, p.y - 0.3, p.z - 0.4);
                seats.add(new Seat(p, h));
            }
        } else seats = base.seats;
        return new TrainType(id, s.getString("name", id), s.getInt("cars", base.cars), s.getDouble("car-spacing", base.carSpacing),
                s.getDouble("wheel-distance", base.wheelDistance), s.getDouble("ride-height", base.rideHeight),
                s.getString("car-model", base.carModel), s.getDouble("car-model-scale", base.carModelScale),
                s.getDouble("car-model-offset-y", base.carModelOffsetY),
                s.getString("lapbar-model", base.lapbarModel), s.getDouble("lapbar-model-scale", base.lapbarModelScale),
                s.getDouble("lapbar-open-angle", base.lapbarOpenAngle), s.getDouble("lapbar-open-lift", base.lapbarOpenLift),
                s.getInt("lapbar-ticks", base.lapbarTicks), s.getDouble("rider-offset-y", base.riderOffsetY),
                seats, base.fallbackBoxes, base.fallbackLapbar);
    }

    private static double num(List<?> l, int i) { return ((Number) l.get(i)).doubleValue(); }

    private static Vector3d v(double x, double y, double z) { return new Vector3d(x, y, z); }
    private static Box box(double x1, double y1, double z1, double x2, double y2, double z2, Material m) {
        return new Box(v(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2)), v(Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2)), m);
    }

    /**
     * Schwur des Kärnan (Hansa-Park): 4 cars, 4 seats in a row, 1 block per seat. Geometry matches the Blockbench model
     * kaernan_zug.bbmodel (16 model units = 1 block, car origin = middle between the bogies at wheel bottom).
     */
    public static TrainType kaernan() {
        List<Seat> seats = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            double cx = (-24 + k * 16) / 16.0;
            seats.add(new Seat(v(cx, 19 / 16.0, 5 / 16.0), v(cx, 14 / 16.0, -6.8 / 16.0)));
        }
        Material wood = Material.STRIPPED_OAK_WOOD, dark = Material.STRIPPED_DARK_OAK_WOOD, gold = Material.ORANGE_TERRACOTTA;
        List<Box> boxes = new ArrayList<>();
        double z0 = -19 / 16.0; // front beam start relative to car origin
        boxes.add(box(-2, 0.5, -15 / 16.0, 2, 13 / 16.0, 17 / 16.0, Material.BROWN_TERRACOTTA));      // chassis
        boxes.add(box(-2, 0.5, z0, 2, 31 / 16.0, z0 + 6 / 16.0, wood));                                // front beam
        boxes.add(box(-2, 31 / 16.0, z0 - 0.03, 2, 33 / 16.0, z0 + 6.5 / 16.0, dark));                // beam trim
        boxes.add(box(-1.95, 3.5 / 16.0, z0 - 10.8 / 16.0, 1.95, 14.6 / 16.0, z0 - 0.2 / 16.0, Material.STRIPPED_BIRCH_WOOD)); // screw
        boxes.add(box(-0.55, 0.75, z0 - 0.25, 0.55, 1.85, z0 - 0.05, Material.IRON_BLOCK));            // centre gear
        boxes.add(box(-2, 13 / 16.0, -1.25, -1.9, 22 / 16.0, 0.95, Material.BROWN_TERRACOTTA));         // skirts
        boxes.add(box(1.9, 13 / 16.0, -1.25, 2, 22 / 16.0, 0.95, Material.BROWN_TERRACOTTA));
        boxes.add(box(-2, 0.5, 15 / 16.0, 2, 18 / 16.0, 18.5 / 16.0, Material.BROWN_TERRACOTTA));      // rear
        for (Seat s : seats) {
            double cx = s.pos.x;
            boxes.add(box(cx - 6.5 / 16, 15.5 / 16, -1 / 16.0, cx + 6.5 / 16, 19 / 16.0, 11 / 16.0, Material.BLACK_CONCRETE));
            boxes.add(box(cx - 7 / 16.0, 19 / 16.0, 11 / 16.0, cx + 7 / 16.0, 39 / 16.0, 15 / 16.0, Material.BLACK_CONCRETE));
            boxes.add(box(cx - 1.8 / 16, 15.5 / 16, 15.5 / 16, cx + 1.8 / 16, 52 / 16.0, 17.5 / 16, gold));
            boxes.add(box(cx - 3.2 / 16, 40 / 16.0, 14 / 16.0, cx + 3.2 / 16, 48 / 16.0, 19.5 / 16, wood));
        }
        for (double y : new double[]{0.1}) {
            boxes.add(box(-1.2, y, -0.85, 1.2, 9 / 16.0, -0.45, Material.GRAY_CONCRETE)); // bogies
            boxes.add(box(-1.2, y, 0.45, 1.2, 9 / 16.0, 0.85, Material.GRAY_CONCRETE));
        }
        List<Box> lap = List.of(
                box(-6.8 / 16, 11 / 16.0, -2.2 / 16, 6.8 / 16, 15.5 / 16, 2.3 / 16, Material.GRAY_CONCRETE),
                box(-3.2 / 16, 0, -1 / 16.0, -1.2 / 16, 11 / 16.0, 1 / 16.0, gold),
                box(1.2 / 16, 0, -1 / 16.0, 3.2 / 16, 11 / 16.0, 1 / 16.0, gold));
        return new TrainType("kaernan", "Schwur des Kärnan", 4, 46 / 16.0, 22 / 16.0, -0.32,
                "themeparkcoasters:kaernan_car", 2.0, 0.0, "themeparkcoasters:kaernan_lapbar", 2.0,
                18, 10 / 16.0, 20, 0.05, seats, boxes, lap);
    }

    /** Krake (Heide Park): B&amp;M Dive Coaster, 3 rows with 6 seats, floorless, 1 block per seat. */
    public static TrainType krake() {
        List<Seat> seats = new ArrayList<>();
        for (int k = 0; k < 6; k++) {
            double cx = -2.5 + k;
            seats.add(new Seat(v(cx, 1.05, 0.15), v(cx, 0.75, -0.45)));
        }
        List<Box> boxes = new ArrayList<>();
        boxes.add(box(-3.1, 0.35, -0.6, 3.1, 0.75, 0.7, Material.BLUE_CONCRETE));          // floorless chassis beam
        boxes.add(box(-3.3, 0.2, -0.95, -2.95, 1.6, 0.9, Material.BLUE_CONCRETE));          // side wings
        boxes.add(box(2.95, 0.2, -0.95, 3.3, 1.6, 0.9, Material.BLUE_CONCRETE));
        boxes.add(box(-3.1, 0.05, -0.15, 3.1, 0.35, 0.15, Material.YELLOW_CONCRETE));       // axle beam
        boxes.add(box(-0.6, 0.0, -0.9, 0.6, 0.35, 0.9, Material.GRAY_CONCRETE));            // bogie
        for (Seat s : seats) {
            double cx = s.pos.x;
            boxes.add(box(cx - 0.38, 0.75, -0.2, cx + 0.38, 1.05, 0.45, Material.BLACK_CONCRETE));
            boxes.add(box(cx - 0.4, 1.05, 0.4, cx + 0.4, 2.05, 0.62, Material.BLACK_CONCRETE));
            boxes.add(box(cx - 0.25, 2.05, 0.42, cx + 0.25, 2.35, 0.6, Material.BLACK_CONCRETE));
        }
        List<Box> lap = List.of(
                box(-0.32, 0.3, -0.12, 0.32, 1.6, 0.12, Material.YELLOW_CONCRETE),     // over-the-shoulder restraint
                box(-0.42, 1.35, -0.12, -0.22, 1.75, 0.55, Material.YELLOW_CONCRETE),
                box(0.22, 1.35, -0.12, 0.42, 1.75, 0.55, Material.YELLOW_CONCRETE));
        return new TrainType("krake", "Krake", 3, 2.6, 1.4, -0.3,
                null, 1.0, 0.0, null, 1.0, -25, 0.15, 16, 0.0, seats, boxes, lap);
    }

    /** Simple 2-seat coaster car with a lap bar. */
    public static TrainType classic() {
        List<Seat> seats = List.of(new Seat(v(-0.5, 0.85, 0.1), v(-0.5, 0.6, -0.45)), new Seat(v(0.5, 0.85, 0.1), v(0.5, 0.6, -0.45)));
        List<Box> boxes = new ArrayList<>(List.of(
                box(-1.05, 0.1, -1.0, 1.05, 0.6, 1.0, Material.RED_CONCRETE),
                box(-1.05, 0.6, -1.0, 1.05, 1.1, -0.75, Material.RED_CONCRETE),
                box(-1.05, 0.6, 0.6, 1.05, 1.6, 1.0, Material.RED_CONCRETE),
                box(-1.05, 0.6, -1.0, -0.95, 1.0, 1.0, Material.WHITE_CONCRETE),
                box(0.95, 0.6, -1.0, 1.05, 1.0, 1.0, Material.WHITE_CONCRETE),
                box(-0.9, 0.0, -0.7, 0.9, 0.15, 0.7, Material.GRAY_CONCRETE)));
        List<Box> lap = List.of(box(-0.4, 0.4, -0.1, 0.4, 0.55, 0.1, Material.GRAY_CONCRETE),
                box(-0.05, 0.0, -0.06, 0.05, 0.45, 0.06, Material.GRAY_CONCRETE));
        return new TrainType("classic", "Klassischer Wagen", 3, 2.3, 1.2, -0.25,
                null, 1.0, 0.0, null, 1.0, 35, 0.1, 14, 0.0, seats, boxes, lap);
    }
}
