package de.themepark.coasters.sign;

import de.themepark.coasters.ThemeparkCoasters;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.train.Car;
import de.themepark.coasters.train.Train;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.joml.Vector3d;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Finds action signs for nodes, runs them and keeps block sections / mutex zones. */
public final class SignManager implements Listener {
    private final ThemeparkCoasters plugin;
    private final Map<String, SignAction> actions = new LinkedHashMap<>();
    private final Map<UUID, CacheEntry> cache = new HashMap<>();
    private long tick;

    // block sections + mutex zones
    private final Map<String, Train> sections = new HashMap<>();
    private final Map<Train, List<PendingRelease>> pendingReleases = new HashMap<>();
    private final Map<String, Train> mutexes = new HashMap<>();

    // redstone polling of physical signs
    private final Map<Location, Boolean> watched = new LinkedHashMap<>();
    private final File watchFile;

    private record CacheEntry(List<SignData> signs, long tick) {}
    private record PendingRelease(String id, double odometer, boolean mutex) {}

    /** Actions whose node is a block section boundary. */
    public interface BlockBoundary { String sectionId(SignContext ctx); }

    public SignManager(ThemeparkCoasters plugin) {
        this.plugin = plugin;
        this.watchFile = new File(plugin.getDataFolder(), "signs.yml");
    }

    // ------------------------------------------------------------------ registry

    public void register(SignAction a) {
        actions.put(a.name(), a);
        for (String al : a.aliases()) actions.putIfAbsent(al.toLowerCase(Locale.ROOT), a);
    }

    public SignAction action(String type) { return type == null ? null : actions.get(type.toLowerCase(Locale.ROOT)); }

    public Collection<SignAction> uniqueActions() { return new LinkedHashSet<>(actions.values()); }

    // ------------------------------------------------------------------ signs at nodes

    public void invalidate() { cache.clear(); }

    public List<SignData> signsAt(TrackNode node) {
        CacheEntry e = cache.get(node.id());
        if (e != null && tick - e.tick < 100) return e.signs;
        List<SignData> out = new ArrayList<>();
        for (String[] v : node.signs()) {
            SignData d = SignData.parse(v, null, null);
            if (d != null) out.add(d);
        }
        if (node.world().isChunkLoaded(node.railBlock().getX() >> 4, node.railBlock().getZ() >> 4)) out.addAll(physicalSigns(node.railBlock()));
        cache.put(node.id(), new CacheEntry(out, tick));
        return out;
    }

    /** Signs in the column below a rail block: standing signs in the column and wall signs attached to it. */
    public static List<SignData> physicalSigns(Block rail) {
        List<SignData> out = new ArrayList<>();
        Block b = rail;
        for (int i = 0; i < 10; i++) {
            b = b.getRelative(BlockFace.DOWN);
            if (b.getY() < b.getWorld().getMinHeight()) break;
            boolean any = false;
            if (Tag.isSign(b.getType()) && !(b.getBlockData() instanceof WallSign)) {
                SignData d = read(b);
                if (d != null) out.add(d);
                any = true;
            }
            for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST}) {
                Block n = b.getRelative(f);
                if (n.getBlockData() instanceof WallSign ws && ws.getFacing() == f) {
                    SignData d = read(n);
                    if (d != null) out.add(d);
                    any = true;
                }
            }
            if (!any && !b.getType().isSolid()) break;
        }
        return out;
    }

    static final class Tag {
        static boolean isSign(Material m) { return m.name().endsWith("_SIGN"); }
    }

    static SignData read(Block b) {
        BlockState st = b.getState();
        if (!(st instanceof Sign s)) return null;
        String[] lines = new String[4];
        for (int i = 0; i < 4; i++) lines[i] = PlainTextComponentSerializer.plainText().serialize(s.getSide(Side.FRONT).line(i));
        return SignData.parse(lines, b, facing(b.getBlockData()));
    }

    static BlockFace facing(BlockData bd) {
        if (bd instanceof Directional d) return d.getFacing();
        if (bd instanceof Rotatable r) {
            BlockFace f = r.getRotation();
            return switch (f) {
                case NORTH_NORTH_EAST, NORTH_EAST, EAST_NORTH_EAST, NORTH_NORTH_WEST, NORTH_WEST, WEST_NORTH_WEST -> f.getModZ() < 0 && Math.abs(f.getModZ()) >= Math.abs(f.getModX()) ? BlockFace.NORTH : (f.getModX() > 0 ? BlockFace.EAST : BlockFace.WEST);
                case SOUTH_SOUTH_EAST, SOUTH_EAST, EAST_SOUTH_EAST, SOUTH_SOUTH_WEST, SOUTH_WEST, WEST_SOUTH_WEST -> f.getModZ() > 0 && Math.abs(f.getModZ()) >= Math.abs(f.getModX()) ? BlockFace.SOUTH : (f.getModX() > 0 ? BlockFace.EAST : BlockFace.WEST);
                default -> f;
            };
        }
        return null;
    }

    // ------------------------------------------------------------------ power + direction

    public boolean powered(SignData d) {
        if (d.isVirtual()) return d.power != SignData.Power.OFF; // virtual node signs have no redstone: always on
        boolean p = rawPower(d.block);
        return switch (d.power) {
            case NORMAL -> p;
            case ALWAYS -> true;
            case INVERTED -> !p;
            default -> false;
        };
    }

    public static boolean rawPower(Block sign) {
        if (sign.isBlockIndirectlyPowered() || sign.isBlockPowered()) return true;
        Block att = attachedTo(sign);
        return att != null && (att.isBlockIndirectlyPowered() || att.isBlockPowered());
    }

    public static Block attachedTo(Block sign) {
        BlockData bd = sign.getBlockData();
        if (bd instanceof WallSign ws) return sign.getRelative(ws.getFacing().getOppositeFace());
        return sign.getRelative(BlockFace.DOWN);
    }

    public static BlockFace horizontal(Vector3d dir) {
        if (Math.abs(dir.x) >= Math.abs(dir.z)) return dir.x >= 0 ? BlockFace.EAST : BlockFace.WEST;
        return dir.z >= 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }

    public boolean directionOk(SignData d, Vector3d dir) {
        if (dir == null) return true;
        boolean vertical = Math.abs(dir.y) > 0.92;
        BlockFace travel = horizontal(dir);
        if (d.directions == null) {
            if (d.facing == null || vertical) return true;
            return travel != d.facing; // the train must see the front or the sides of the sign
        }
        for (char c : d.directions.toCharArray()) {
            switch (c) {
                case '*' -> { return true; }
                case 'n' -> { if (travel == BlockFace.NORTH) return true; }
                case 'e' -> { if (travel == BlockFace.EAST) return true; }
                case 's' -> { if (travel == BlockFace.SOUTH) return true; }
                case 'w' -> { if (travel == BlockFace.WEST) return true; }
                case 'u' -> { if (dir.y > 0.3) return true; }
                case 'd' -> { if (dir.y < -0.3) return true; }
                case 'f' -> { if (d.facing == null || travel == d.facing.getOppositeFace()) return true; }
                case 'b' -> { if (d.facing == null || travel == d.facing) return true; }
                case 'l' -> { if (d.facing != null && travel == ccw(d.facing)) return true; }
                case 'r' -> { if (d.facing != null && travel == ccw(d.facing).getOppositeFace()) return true; }
                default -> { }
            }
        }
        return false;
    }

    private static BlockFace ccw(BlockFace f) {
        return switch (f) {
            case NORTH -> BlockFace.WEST;
            case WEST -> BlockFace.SOUTH;
            case SOUTH -> BlockFace.EAST;
            default -> BlockFace.NORTH;
        };
    }

    // ------------------------------------------------------------------ train events

    public void onCross(Train train, Car car, TrackNode node, Vector3d dir, boolean leader) {
        if (train.destroyed()) return;
        if (leader && node.destination() != null && node.destination().equalsIgnoreCase(train.props().destination)) {
            train.riders().forEach(p -> p.sendActionBar(Component.text("Ziel erreicht: " + node.destination(), NamedTextColor.GREEN)));
        }
        for (SignData d : signsAt(node)) {
            SignAction a = action(d.type);
            if (a == null || d.isPulse() || d.isRemote()) continue;
            boolean cartSign = d.target == SignData.Target.CART;
            if (!cartSign && !leader) continue;
            if (!powered(d) || !directionOk(d, dir)) continue;
            SignContext ctx = new SignContext(plugin, train, cartSign ? car : null, node, d, dir);
            if (leader && a instanceof BlockBoundary bb) occupy(bb.sectionId(ctx), train);
            if (!cartSign && train.consumeSkip()) continue;
            try {
                a.execute(ctx);
            } catch (Exception e) {
                plugin.getLogger().warning("Fehler im Schild '" + d + "': " + e);
            }
        }
    }

    public SignAction.StopRequest stopRequest(Train train, TrackNode node) {
        for (SignData d : signsAt(node)) {
            if (d.target != SignData.Target.TRAIN || d.isPulse() || d.isRemote()) continue;
            SignAction a = action(d.type);
            if (a == null || !powered(d)) continue;
            SignAction.StopRequest r = a.stop(new SignContext(plugin, train, null, node, d, null));
            if (r != null) return r;
        }
        return null;
    }

    // ------------------------------------------------------------------ block sections & mutex

    public boolean sectionFree(String id, Train t) {
        Train o = sections.get(id);
        if (o != null && o.destroyed()) { sections.remove(id); o = null; }
        return o == null || o == t;
    }

    public Train sectionOccupant(String id) { return sections.get(id); }

    public void occupy(String id, Train t) {
        if (id == null) return;
        if (sections.get(id) == t) return;
        sections.put(id, t);
        double releaseAt = t.odometer() + t.length() + 1.0;
        List<PendingRelease> l = pendingReleases.computeIfAbsent(t, k -> new ArrayList<>());
        for (String other : new ArrayList<>(t.occupiedSections())) {
            if (!other.equals(id)) l.add(new PendingRelease(other, releaseAt, false));
        }
        t.occupiedSections().add(id);
    }

    public boolean mutexFree(String name, Train t) {
        Train o = mutexes.get(name);
        if (o != null && o.destroyed()) { mutexes.remove(name); o = null; }
        return o == null || o == t;
    }

    public void lockMutex(String name, Train t, double length) {
        mutexes.put(name, t);
        pendingReleases.computeIfAbsent(t, k -> new ArrayList<>()).add(new PendingRelease(name, t.odometer() + length + t.length(), true));
    }

    /** A new train occupies the block section it stands in (first block boundary behind its head). */
    public void occupyOnSpawn(Train t) {
        de.themepark.coasters.track.TrackPosition back = t.head();
        back.reverse();
        de.themepark.coasters.track.TrackPosition.forEachNodeAhead(plugin.network(), back, 3000, null, null, (node, dist, via) -> {
            for (SignData d : signsAt(node)) {
                if (action(d.type) instanceof BlockBoundary bb && d.target == SignData.Target.TRAIN) {
                    String id = bb.sectionId(new SignContext(plugin, t, null, node, d, null));
                    if (sectionFree(id, t)) { sections.put(id, t); t.occupiedSections().add(id); }
                    return false;
                }
            }
            return true;
        });
    }

    public void releaseTrain(Train t) {
        sections.values().removeIf(o -> o == t);
        mutexes.values().removeIf(o -> o == t);
        pendingReleases.remove(t);
    }

    public Map<String, Train> sections() { return sections; }

    // ------------------------------------------------------------------ ticking / redstone

    public void tick() {
        tick++;
        for (var it = pendingReleases.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Train t = e.getKey();
            if (t.destroyed()) { it.remove(); continue; }
            e.getValue().removeIf(r -> {
                if (t.odometer() < r.odometer) return false;
                if (r.mutex) { if (mutexes.get(r.id) == t) mutexes.remove(r.id); }
                else { if (sections.get(r.id) == t) sections.remove(r.id); t.occupiedSections().remove(r.id); }
                return true;
            });
        }
        if (tick % 2 == 0) pollRedstone();
    }

    private void pollRedstone() {
        for (var it = watched.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Location l = e.getKey();
            World w = l.getWorld();
            if (w == null || !w.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) continue;
            Block b = l.getBlock();
            SignData d = Tag.isSign(b.getType()) ? read(b) : null;
            SignAction a = d == null ? null : action(d.type);
            if (a == null) { it.remove(); continue; }
            boolean now = rawPower(b);
            boolean before = e.getValue();
            if (now == before) continue;
            e.setValue(now);
            boolean fire = switch (d.power) {
                case ON_PULSE -> now;
                case OFF_PULSE -> !now;
                case CHANGE -> true;
                default -> true;
            };
            if (!fire) continue;
            try {
                if (d.isRemote()) {
                    if (!a.remoteCapable()) continue;
                    for (Train t : plugin.trains().matching(d.remote)) a.redstone(new SignContext(plugin, t, null, null, d, null), now);
                } else {
                    TrackNode node = nodeForSign(b);
                    Train t = null;
                    if (node != null) t = plugin.trains().nearest(node.railBlock().getLocation().add(0.5, 0.5, 0.5), 3.5);
                    a.redstone(new SignContext(plugin, t, null, node, d, null), now);
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("Fehler im Redstone-Schild '" + d + "': " + ex);
            }
        }
    }

    /** Finds the node whose rail block column holds this sign. */
    public TrackNode nodeForSign(Block sign) {
        Block col = sign.getBlockData() instanceof WallSign ? attachedTo(sign) : sign;
        TrackNode best = null;
        int bestDy = Integer.MAX_VALUE;
        for (TrackNode n : plugin.network().nodesNear(sign.getWorld(), new Vector3d(col.getX() + 0.5, col.getY(), col.getZ() + 0.5), 16)) {
            Block r = n.railBlock();
            if (r.getX() != col.getX() || r.getZ() != col.getZ()) continue;
            int dy = r.getY() - col.getY();
            if (dy > 0 && dy <= 11 && dy < bestDy) { bestDy = dy; best = n; }
        }
        return best;
    }

    public void loadWatched() {
        watched.clear();
        if (!watchFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(watchFile);
        for (String s : y.getStringList("signs")) {
            String[] p = s.split(";");
            World w = plugin.getServer().getWorld(p[0]);
            if (w == null) continue;
            watched.put(new Location(w, Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])), false);
        }
    }

    public void saveWatched() {
        YamlConfiguration y = new YamlConfiguration();
        List<String> l = new ArrayList<>();
        for (Location loc : watched.keySet()) l.add(loc.getWorld().getName() + ";" + loc.getBlockX() + ";" + loc.getBlockY() + ";" + loc.getBlockZ());
        y.set("signs", l);
        try { y.save(watchFile); } catch (IOException ignored) {}
    }

    // ------------------------------------------------------------------ lever output

    /** Switch levers attached to the same block as the sign. */
    public static void setLevers(Block sign, boolean on) {
        if (sign == null) return;
        Block att = attachedTo(sign);
        for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN}) {
            Block n = att.getRelative(f);
            if (n.getType() != Material.LEVER) continue;
            if (n.getBlockData() instanceof Switch sw && sw.isPowered() != on) {
                sw.setPowered(on);
                n.setBlockData(sw, true);
            }
        }
    }

    // ------------------------------------------------------------------ building

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent e) {
        String[] lines = new String[4];
        for (int i = 0; i < 4; i++) {
            Component c = e.line(i);
            lines[i] = c == null ? "" : PlainTextComponentSerializer.plainText().serialize(c);
        }
        if (!SignData.isHeader(lines[0])) return;
        SignData d = SignData.parse(lines, e.getBlock(), null);
        Player p = e.getPlayer();
        SignAction a = action(d.type);
        if (a == null) {
            p.sendMessage(Component.text("Unbekannter Schildtyp '" + d.type + "'. Liste: /tpc signs", NamedTextColor.RED));
            return;
        }
        if (!a.canBuild(p)) {
            p.sendMessage(Component.text("Du darfst " + a.name() + "-Schilder nicht bauen.", NamedTextColor.RED));
            e.setCancelled(true);
            return;
        }
        String err = a.validate(d);
        if (err != null) p.sendMessage(Component.text("Achtung: " + err, NamedTextColor.GOLD));
        if (d.isRemote() && !p.hasPermission("themepark.sign.remote")) {
            p.sendMessage(Component.text("Fernsteuerungs-Schilder brauchen themepark.sign.remote.", NamedTextColor.RED));
            e.setCancelled(true);
            return;
        }
        p.sendMessage(Component.text(a.name() + "-Schild erstellt: ", NamedTextColor.GREEN)
                .append(Component.text(a.description(), NamedTextColor.GRAY)));
        watched.put(e.getBlock().getLocation(), rawPower(e.getBlock()));
        invalidate();
        plugin.getServer().getScheduler().runTask(plugin, this::invalidate);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (Tag.isSign(e.getBlock().getType())) {
            watched.remove(e.getBlock().getLocation());
            invalidate();
        }
    }
}
