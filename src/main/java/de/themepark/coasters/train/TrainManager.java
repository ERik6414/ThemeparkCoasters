package de.themepark.coasters.train;

import de.themepark.coasters.ThemeparkCoasters;
import de.themepark.coasters.track.TrackConnection;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.track.TrackPosition;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.joml.Vector3d;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Owns all trains, ticks them and handles entering / leaving seats. */
public final class TrainManager implements Listener {
    private final ThemeparkCoasters plugin;
    private final Map<Integer, Train> trains = new LinkedHashMap<>();
    private int nextId = 1;

    public TrainManager(ThemeparkCoasters plugin) { this.plugin = plugin; }

    public Collection<Train> all() { return Collections.unmodifiableCollection(trains.values()); }

    public Train byName(String name) {
        for (Train t : trains.values()) if (t.name().equalsIgnoreCase(name)) return t;
        return null;
    }

    public List<Train> matching(String pattern) {
        List<Train> out = new ArrayList<>();
        String p = pattern.toLowerCase(Locale.ROOT);
        for (Train t : trains.values()) {
            String n = t.name().toLowerCase(Locale.ROOT);
            if (p.equals("*") || n.equals(p) || (p.endsWith("*") && n.startsWith(p.substring(0, p.length() - 1)))) out.add(t);
        }
        return out;
    }

    public String freeName(String base) {
        if (byName(base) == null) return base;
        for (int i = 2; ; i++) if (byName(base + i) == null) return base + i;
    }

    /**
     * Spawn a train whose front is at {@code head}; the cars are placed behind it.
     */
    public Train spawn(TrainType type, TrackPosition head, String name) {
        World w = head.connection().a().world();
        Train t = new Train(plugin, nextId++, name == null ? freeName(type.id) : freeName(name), type, w, head, plugin.settings().maxSpeed);
        trains.put(t.id(), t);
        t.spawnVisuals();
        plugin.signs().occupyOnSpawn(t);
        return t;
    }

    /** Spawn at a node, facing towards the given direction (or along the track). */
    public Train spawnAt(TrainType type, TrackNode node, Vector3d facing, String name) {
        if (node.connections().isEmpty()) return null;
        TrackConnection best = node.connections().get(0);
        double bestDot = -2;
        for (TrackConnection c : node.connections()) {
            double d = node.tangentTowards(c.other(node)).dot(facing);
            if (d > bestDot) { bestDot = d; best = c; }
        }
        boolean towardsB = best.a() == node;
        TrackPosition p = new TrackPosition(best, towardsB ? 0 : best.length(), towardsB);
        return spawn(type, p, name);
    }

    public void destroy(Train t) {
        t.destroy();
        trains.remove(t.id());
    }

    public void destroyAll() {
        for (Train t : new ArrayList<>(trains.values())) destroy(t);
    }

    public void tick() {
        for (Train t : new ArrayList<>(trains.values())) {
            try {
                t.tick();
            } catch (Exception e) {
                plugin.getLogger().warning("Fehler im Zug " + t.name() + ": " + e);
                e.printStackTrace();
                t.setSpeed(0);
                t.setController(null);
            }
        }
    }

    public Train nearest(Location l, double radius) {
        Train best = null;
        double bd = radius * radius;
        for (Train t : trains.values()) {
            if (t.world() != l.getWorld()) continue;
            for (Car c : t.cars()) {
                double d = c.origin().distanceSquared(l.getX(), l.getY(), l.getZ());
                if (d < bd) { bd = d; best = t; }
            }
        }
        return best;
    }

    public Train ridden(Player p) {
        Entity v = p.getVehicle();
        if (v == null) return null;
        for (Train t : trains.values()) for (Car c : t.cars()) if (c.seatIndexOf(v) >= 0) return t;
        return null;
    }

    private record SeatRef(Train train, Car car, int seat) {}

    private SeatRef find(Entity e) {
        if (!e.getScoreboardTags().contains(Car.TAG)) return null;
        for (Train t : trains.values()) for (Car c : t.cars()) {
            int i = c.seatIndexOf(e);
            if (i >= 0) return new SeatRef(t, c, i);
        }
        return null;
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (!(e.getRightClicked() instanceof Interaction) && !(e.getRightClicked() instanceof ItemDisplay)) return;
        SeatRef s = find(e.getRightClicked());
        if (s == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!p.hasPermission("themepark.ride")) { p.sendMessage(Component.text("Du darfst nicht mitfahren.", NamedTextColor.RED)); return; }
        if (!s.train.allowEnter()) {
            p.sendActionBar(Component.text("Bitte warte, bis die Bügel offen sind.", NamedTextColor.RED));
            return;
        }
        if (!s.train.enter(p, s.car.index(), s.seat)) p.sendActionBar(Component.text("Dieser Sitz ist belegt.", NamedTextColor.RED));
        else p.sendActionBar(Component.text("Willkommen an Bord von " + s.train.type().displayName + "!", NamedTextColor.GOLD));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        SeatRef s = find(e.getDismounted());
        if (s == null) return;
        if (!s.train.allowExit() && !p.hasPermission("themepark.exit.always")) {
            e.setCancelled(true);
            p.sendActionBar(Component.text("Die Bügel sind geschlossen – Aussteigen erst in der Station!", NamedTextColor.RED));
            return;
        }
        Location l = s.car.seatLocation(s.seat).add(0, 1.0, 0);
        Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline() && p.getVehicle() == null) p.teleport(l); });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (ridden(e.getPlayer()) != null) e.getPlayer().leaveVehicle();
    }

    // ------------------------------------------------------------------ persistence

    public void save(File file) {
        YamlConfiguration y = new YamlConfiguration();
        int i = 0;
        for (Train t : trains.values()) {
            TrackPosition h = t.head();
            ConfigurationSection s = y.createSection("trains." + (i++));
            s.set("name", t.name());
            s.set("type", t.type().id);
            s.set("a", h.connection().a().id().toString());
            s.set("b", h.connection().b().id().toString());
            s.set("dist", h.distance());
            s.set("towardsB", h.towardsB());
            s.set("tags", new ArrayList<>(t.props().tags));
            s.set("destination", t.props().destination);
            s.set("gravity", t.props().gravity);
            s.set("friction", t.props().friction);
            s.set("maxspeed", t.props().maxSpeed);
            s.set("speed", t.speed());
            if (t.controller() instanceof Controllers.Lift l) s.set("lift", l.speed);
            if (t.controller() instanceof Controllers.TargetSpeed ts && ts.keep()) s.set("constant", ts.target());
        }
        try { y.save(file); } catch (IOException ex) { plugin.getLogger().warning("Konnte Züge nicht speichern: " + ex.getMessage()); }
    }

    public int load(File file) {
        if (!file.exists()) return 0;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = y.getConfigurationSection("trains");
        if (root == null) return 0;
        int n = 0;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            try {
                TrainType type = plugin.trainTypes().get(s.getString("type"));
                TrackNode a = plugin.network().node(UUID.fromString(s.getString("a")));
                TrackNode b = plugin.network().node(UUID.fromString(s.getString("b")));
                if (type == null || a == null || b == null) continue;
                TrackConnection c = a.connectionTo(b);
                if (c == null) continue;
                TrackPosition p = new TrackPosition(c, s.getDouble("dist"), s.getBoolean("towardsB"));
                Train t = spawn(type, p, s.getString("name"));
                for (String tag : s.getStringList("tags")) t.props().tags.add(tag);
                t.props().destination = s.getString("destination");
                t.props().gravity = s.getBoolean("gravity", true);
                t.props().friction = s.getBoolean("friction", true);
                t.props().maxSpeed = s.getDouble("maxspeed", t.props().maxSpeed);
                t.setSpeed(s.getDouble("speed", 0));
                if (s.contains("lift")) t.setController(new Controllers.Lift(s.getDouble("lift")));
                else if (s.contains("constant")) t.setController(new Controllers.TargetSpeed(t, s.getDouble("constant"), 0, true, null));
                n++;
            } catch (Exception ex) {
                plugin.getLogger().warning("Zug " + k + " konnte nicht geladen werden: " + ex.getMessage());
            }
        }
        return n;
    }
}
