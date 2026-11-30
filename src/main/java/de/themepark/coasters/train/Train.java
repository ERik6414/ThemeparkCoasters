package de.themepark.coasters.train;

import de.themepark.coasters.ThemeparkCoasters;
import de.themepark.coasters.track.TrackConnection;
import de.themepark.coasters.track.TrackNetwork;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.track.TrackPosition;
import de.themepark.coasters.util.MathUtil;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.joml.Vector3d;

import java.util.*;

/** A train running on coaster track. */
public final class Train {
    private final ThemeparkCoasters plugin;
    private final int id;
    private String name;
    private final TrainType type;
    private final World world;
    private final List<Car> cars = new ArrayList<>();
    private final LinkedHashSet<TrackConnection> history = new LinkedHashSet<>();
    private final TrainProperties props;
    private double speed;
    private Controller controller;
    private boolean destroyed;
    private boolean lapbarsTarget;     // true = open
    private double lapbarProgress;     // 0 closed .. 1 open
    private UUID departedFrom;
    private double travelledSinceDeparture;
    private double lastCruiseSpeed = 0.2;
    private boolean forceExit;
    private int skipSigns;
    private final Set<Long> chunkTickets = new HashSet<>();
    private final Set<String> occupiedSections = new HashSet<>();
    private final Set<String> onceFlags = new HashSet<>();
    private double odometer;

    /** Total distance driven (blocks). */
    public double odometer() { return odometer; }

    /** True the first time a key is used since the last departure from a station. */
    public boolean once(String key) { return onceFlags.add(key); }

    Train(ThemeparkCoasters plugin, int id, String name, TrainType type, World world, TrackPosition head, double maxSpeed) {
        this.plugin = plugin;
        this.id = id;
        this.name = name;
        this.type = type;
        this.world = world;
        this.props = new TrainProperties(maxSpeed);
        history.add(head.connection());
        // place the cars behind the head
        for (int i = 0; i < type.cars; i++) {
            double back = type.carSpacing / 2 + i * type.carSpacing;
            TrackPosition p = head.copy();
            p.move(net(), -back, null, null, (n, from, to, dir) -> { if (to != null) history.add(to); });
            history.add(p.connection());
            cars.add(new Car(this, i, p));
        }
    }

    // ------------------------------------------------------------------ accessors

    public int id() { return id; }
    public String name() { return name; }
    public void setName(String n) { name = n; }
    public TrainType type() { return type; }
    public World world() { return world; }
    public List<Car> cars() { return Collections.unmodifiableList(cars); }
    public TrainProperties props() { return props; }
    public double speed() { return speed; }
    public void setSpeed(double v) { speed = v; }
    public Controller controller() { return controller; }
    public boolean destroyed() { return destroyed; }
    public boolean lapbarsOpen() { return lapbarsTarget; }
    public double lapbarProgress() { return lapbarProgress; }
    public double lastCruiseSpeed() { return lastCruiseSpeed; }
    public Set<String> occupiedSections() { return occupiedSections; }
    public int skipSigns() { return skipSigns; }
    public void setSkipSigns(int n) { skipSigns = Math.max(0, n); }
    public boolean consumeSkip() { if (skipSigns > 0) { skipSigns--; return true; } return false; }

    public void setController(Controller c) {
        if (controller != null && controller != c) controller.cancel(this);
        controller = c;
    }

    public void setLapbars(boolean open) { lapbarsTarget = open; }

    public boolean allowExit() { return forceExit || (props.playerExit && lapbarsTarget); }

    public boolean allowEnter() { return props.playerEnter && lapbarsTarget; }

    TrackNetwork net() { return plugin.network(); }

    public double length() { return type.cars * type.carSpacing; }

    /** Walk from a car position along the train's path (history preferred). */
    TrackPosition walk(TrackPosition from, double amount) {
        return from.walked(net(), amount, history);
    }

    /** Position of the very front of the train (in the direction the cars face). */
    public TrackPosition head() { return walk(cars.get(0).pos, type.carSpacing / 2); }

    public TrackPosition tail() { return walk(cars.get(cars.size() - 1).pos, -type.carSpacing / 2); }

    public Location centerLocation() {
        if (cars.isEmpty()) return null;
        Car mid = cars.get(cars.size() / 2);
        return MathUtil.loc(world, mid.origin());
    }

    public List<Player> riders() {
        List<Player> out = new ArrayList<>();
        for (Car c : cars) out.addAll(c.riders());
        return out;
    }

    public void playSound(Sound s, float vol, float pitch) {
        Location l = centerLocation();
        if (l != null) world.playSound(l, s, vol, pitch);
    }

    public void markDeparted() {
        TrackNode n = net().nearestNode(world, head().pos(), 40);
        departedFrom = currentStop;
        if (departedFrom == null && n != null) departedFrom = n.id();
        travelledSinceDeparture = 0;
        currentStop = null;
        if (controller instanceof Controllers.Station) onceFlags.clear(); // new ride starts
    }

    private UUID currentStop;

    // ------------------------------------------------------------------ physics

    double gravityAccelAbs() { return plugin.settings().gravity * props.gravityFactor; }

    /** Gravity along the track using the average slope of all cars. */
    public void applyGravity(double factor) {
        double fy = 0;
        for (Car c : cars) fy += c.forward().y;
        fy /= Math.max(1, cars.size());
        speed += -plugin.settings().gravity * props.gravityFactor * factor * fy;
    }

    private void applyFriction() {
        double v = speed;
        if (Math.abs(v) < 1e-9) return;
        double f = (plugin.settings().rollingFriction + plugin.settings().airDrag * v * v) * props.frictionFactor;
        if (Math.abs(v) <= f) speed = 0; else speed = v - Math.signum(v) * f;
    }

    void tick() {
        if (destroyed || cars.isEmpty()) return;
        // lap bar animation
        double step = 1.0 / Math.max(1, type.lapbarTicks);
        if (lapbarsTarget && lapbarProgress < 1) lapbarProgress = Math.min(1, lapbarProgress + step);
        if (!lapbarsTarget && lapbarProgress > 0) lapbarProgress = Math.max(0, lapbarProgress - step);

        Controller c = controller;
        if (c != null) {
            boolean done = c.tick(this);
            if (c.physics()) physics();
            if (done && controller == c) controller = null;
        } else {
            physics();
        }
        if (controller == null || controller.interruptible()) lookahead();
        speed = MathUtil.clamp(speed, -props.maxSpeed, props.maxSpeed);
        if (Math.abs(speed) > 1e-7) moveBy(speed);
        if (controller == null && speed > 0.05) lastCruiseSpeed = speed;
        if (departedFrom != null && travelledSinceDeparture > Math.max(15, length() + 5)) departedFrom = null;
        updateVisuals();
        updateChunkTickets();
    }

    private void physics() {
        if (props.gravity) applyGravity(1.0);
        if (props.friction) applyFriction();
    }

    /** Move the whole train along the track; positive = in the direction the cars face. */
    public void moveBy(double amount) {
        if (Math.abs(amount) < 1e-9) return;
        boolean fwd = amount > 0;
        Car leader = fwd ? cars.get(0) : cars.get(cars.size() - 1);
        TrackPosition.MoveResult r = leader.pos.move(net(), amount, fwd ? null : history, props.destination,
                (node, from, to, dir) -> {
                    if (to != null) addHistory(to);
                    plugin.signs().onCross(this, leader, node, dir, true);
                });
        double moved = r.moved();
        for (Car car : cars) {
            if (car == leader) continue;
            car.pos.move(net(), moved, history, props.destination, (node, from, to, dir) -> plugin.signs().onCross(this, car, node, dir, false));
        }
        travelledSinceDeparture += Math.abs(moved);
        odometer += Math.abs(moved);
        if (r.hitEnd()) {
            speed = 0;
            if (controller != null && !(controller instanceof Controllers.Hold)) setController(null);
        }
    }

    private void addHistory(TrackConnection c) {
        history.remove(c);
        history.add(c);
        while (history.size() > 96) {
            Iterator<TrackConnection> it = history.iterator();
            it.next();
            it.remove();
        }
    }

    /** Signed distance from the head to a node (positive = ahead), or {@code limit} when not found. */
    public double distanceToNode(UUID node, double limit) {
        TrackPosition h = head();
        double[] found = {Double.NaN};
        TrackPosition.forEachNodeAhead(net(), h, limit, null, props.destination, (n, d, via) -> {
            if (n.id().equals(node)) { found[0] = d; return false; }
            return true;
        });
        if (!Double.isNaN(found[0])) return found[0];
        TrackPosition back = h.copy();
        back.reverse();
        TrackPosition.forEachNodeAhead(net(), back, Math.min(limit, length() + 20), history, null, (n, d, via) -> {
            if (n.id().equals(node)) { found[0] = -d; return false; }
            return true;
        });
        return Double.isNaN(found[0]) ? limit : found[0];
    }

    /** Look ahead for signs that want this train to stop and start braking in time. */
    private void lookahead() {
        if (speed < -0.01) return;
        if (controller instanceof Controllers.ApproachStop) return;
        boolean standing = Math.abs(speed) < 0.01;
        double decel = plugin.settings().stopDecel;
        double lookDist = speed * speed / (2 * decel) + 2.0 + length();
        TrackPosition h = head();
        // nodes under the train count as well when it stands still (after spawning on a station or a server restart)
        double behindLimit = standing ? length() + 0.5 : 0.5;
        TrackPosition back = h.copy();
        back.reverse();
        boolean[] installed = {false};
        TrackPosition.forEachNodeAhead(net(), back, behindLimit, history, null, (node, d, via) -> {
            if (node.id().equals(departedFrom)) return true;
            var req = plugin.signs().stopRequest(this, node);
            if (req == null) return true;
            double stopAt = req.offset() - d;
            if (stopAt < -0.6) return true;
            currentStop = node.id();
            setController(new Controllers.ApproachStop(node.id(), Math.max(0, stopAt), req.offset(), decel, () -> {
                currentStop = node.id();
                req.onArrive().run();
            }));
            installed[0] = true;
            return false;
        });
        if (installed[0]) return;
        TrackPosition.forEachNodeAhead(net(), h, lookDist, null, props.destination, (node, dist, via) -> {
            if (node.id().equals(departedFrom)) return true;
            var req = plugin.signs().stopRequest(this, node);
            if (req == null) return true;
            double stopAt = dist + req.offset();
            double brake = speed * speed / (2 * decel);
            if (stopAt < -0.5) return true; // already too far past it
            if (stopAt <= brake + 1.0 + speed || standing) {
                currentStop = node.id();
                setController(new Controllers.ApproachStop(node.id(), stopAt, req.offset(), decel, () -> {
                    currentStop = node.id();
                    req.onArrive().run();
                }));
                return false;
            }
            return true;
        });
    }

    public UUID currentStop() { return currentStop; }
    public void setCurrentStop(UUID id) { currentStop = id; }

    // ------------------------------------------------------------------ visuals

    void spawnVisuals() {
        for (Car c : cars) c.updatePose();
        for (Car c : cars) c.spawn(plugin.settings().useResourcePackModels);
    }

    private void updateVisuals() {
        for (Car c : cars) {
            c.updatePose();
            if (!c.isSpawned()) c.spawn(plugin.settings().useResourcePackModels);
            c.applyVisuals(lapbarProgress);
        }
    }

    private void updateChunkTickets() {
        if (!props.keepChunksLoaded) { releaseChunks(); return; }
        Set<Long> now = new HashSet<>();
        for (Car c : cars) {
            Vector3d o = c.origin();
            int cx = (int) Math.floor(o.x) >> 4, cz = (int) Math.floor(o.z) >> 4;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) now.add(key(cx + dx, cz + dz));
        }
        for (long k : now) if (!chunkTickets.contains(k)) world.addPluginChunkTicket((int) (k >> 32), (int) k, plugin);
        for (long k : chunkTickets) if (!now.contains(k)) world.removePluginChunkTicket((int) (k >> 32), (int) k, plugin);
        chunkTickets.clear();
        chunkTickets.addAll(now);
    }

    private void releaseChunks() {
        for (long k : chunkTickets) world.removePluginChunkTicket((int) (k >> 32), (int) k, plugin);
        chunkTickets.clear();
    }

    private static long key(int x, int z) { return ((long) x << 32) | (z & 0xFFFFFFFFL); }

    // ------------------------------------------------------------------ riders

    public boolean enter(Player p, int carIndex, int seat) {
        if (carIndex < 0 || carIndex >= cars.size()) return false;
        Car c = cars.get(carIndex);
        if (seat < 0 || seat >= c.seatEntities.size()) return false;
        var s = c.seatEntities.get(seat);
        if (!s.getPassengers().isEmpty()) return false;
        if (p.getVehicle() != null) p.leaveVehicle();
        return s.addPassenger(p);
    }

    /** Let nearby players enter free seats. */
    public int enterNearby(double radius) {
        int n = 0;
        Location c = centerLocation();
        if (c == null) return 0;
        for (Player p : world.getPlayers()) {
            if (p.getVehicle() != null || p.getLocation().distanceSquared(c) > radius * radius) continue;
            outer:
            for (Car car : cars) for (int i = 0; i < car.seatEntities.size(); i++) {
                if (car.seatEntities.get(i).getPassengers().isEmpty()) { if (enter(p, car.index, i)) { n++; } break outer; }
            }
        }
        return n;
    }

    public void ejectAll() {
        forceExit = true;
        try {
            for (Car c : cars) for (int i = 0; i < c.seatEntities.size(); i++) {
                for (var e : new ArrayList<>(c.seatEntities.get(i).getPassengers())) {
                    c.seatEntities.get(i).removePassenger(e);
                    Location l = c.seatLocation(i).add(0, 1.2, 0);
                    e.teleport(l);
                }
            }
        } finally { forceExit = false; }
    }

    void destroy() {
        if (destroyed) return;
        destroyed = true;
        if (controller != null) controller.cancel(this);
        controller = null;
        ejectAll();
        for (Car c : cars) c.remove();
        releaseChunks();
        plugin.signs().releaseTrain(this);
    }

    public String describe() {
        return name + " (" + type.displayName + ", " + cars.size() + " Wagen, " + MathUtil.fmt(speed * 72) + " km/h"
                + (controller != null ? ", " + controller.describe() : "") + ")";
    }
}
