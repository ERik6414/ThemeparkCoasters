package de.themepark.coasters.track;

import de.themepark.coasters.util.MathUtil;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.joml.Vector3d;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

/**
 * Saves every coaster as a CSV file in plugins/ThemeparkCoasters/coasters/&lt;world&gt;/&lt;name&gt;.csv.
 * Also imports/exports NoLimits 2 CSV files (like TC-Coasters).
 */
public final class TrackStorage {
    private final Path root;
    private final TrackNetwork net;
    private final Logger log;

    public TrackStorage(Path dataFolder, TrackNetwork net, Logger log) {
        this.root = dataFolder.resolve("coasters");
        this.net = net;
        this.log = log;
    }

    public Path exportDir() { return root.getParent().resolve("export"); }
    public Path importDir() { return root.getParent().resolve("import"); }

    // ------------------------------------------------------------------ own format

    public void saveAll(boolean onlyDirty) {
        for (Coaster c : net.allCoasters()) {
            if (onlyDirty && !c.dirty()) continue;
            try { save(c); } catch (IOException e) { log.warning("Konnte Achterbahn " + c.name() + " nicht speichern: " + e.getMessage()); }
        }
    }

    public void save(Coaster c) throws IOException {
        Path dir = root.resolve(c.world().getName());
        Files.createDirectories(dir);
        Path file = dir.resolve(c.name() + ".csv");
        if (c.nodes().isEmpty()) {
            Files.deleteIfExists(file);
            c.clearDirty();
            return;
        }
        try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            w.write("# ThemeparkCoasters coaster v1\n");
            w.write("COASTER," + c.name() + "," + c.locked() + "," + c.style().serialize() + "\n");
            for (TrackNode n : c.nodes()) {
                Vector3d p = n.posRef(), u = n.up();
                int[] rb = n.railBlockRaw();
                w.write("NODE," + n.id() + "," + p.x + "," + p.y + "," + p.z + "," + u.x + "," + u.y + "," + u.z + ","
                        + (rb == null ? "-" : rb[0] + ";" + rb[1] + ";" + rb[2]) + "," + n.switchedTo() + ","
                        + (n.destination() == null ? "" : n.destination().replace(",", "_")) + "\n");
                for (String[] s : n.signs()) {
                    w.write("SIGN\t" + n.id() + "\t" + String.join("\t", pad(s)) + "\n");
                }
                for (var e : n.animations().entrySet()) {
                    Vector3d ap = e.getValue().pos(), au = e.getValue().up();
                    w.write("ANIM," + n.id() + "," + e.getKey().replace(",", "_") + "," + ap.x + "," + ap.y + "," + ap.z + "," + au.x + "," + au.y + "," + au.z + "\n");
                }
            }
            for (TrackConnection con : c.connections()) {
                w.write("CONN," + con.a().id() + "," + con.b().id() + "\n");
            }
        }
        c.clearDirty();
    }

    private static String[] pad(String[] s) {
        String[] o = new String[4];
        for (int i = 0; i < 4; i++) o[i] = i < s.length && s[i] != null ? s[i].replace("\t", " ") : "";
        return o;
    }

    public int loadWorld(World world) {
        Path dir = root.resolve(world.getName());
        if (!Files.isDirectory(dir)) return 0;
        List<String[]> pendingConns = new ArrayList<>();
        int count = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.csv")) {
            for (Path f : ds) {
                try {
                    load(world, f, pendingConns);
                    count++;
                } catch (Exception e) {
                    log.warning("Fehler beim Laden von " + f + ": " + e);
                }
            }
        } catch (IOException e) {
            log.warning("Konnte " + dir + " nicht lesen: " + e.getMessage());
        }
        for (String[] pc : pendingConns) {
            TrackNode a = net.node(UUID.fromString(pc[0])), b = net.node(UUID.fromString(pc[1]));
            if (a != null && b != null) net.connect(a, b);
        }
        for (Coaster c : net.coasters(world)) c.clearDirty();
        return count;
    }

    private void load(World world, Path f, List<String[]> pendingConns) throws IOException {
        String fileName = f.getFileName().toString();
        String name = fileName.substring(0, fileName.length() - 4);
        Coaster c = null;
        for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            if (line.startsWith("SIGN\t")) {
                String[] p = line.split("\t", -1);
                TrackNode n = net.node(UUID.fromString(p[1]));
                if (n != null) n.signs().add(new String[]{at(p, 2), at(p, 3), at(p, 4), at(p, 5)});
                continue;
            }
            String[] p = line.split(",", -1);
            switch (p[0]) {
                case "COASTER" -> {
                    c = net.createCoaster(world, p.length > 1 && !p[1].isBlank() ? p[1] : name);
                    if (p.length > 2) c.setLocked(Boolean.parseBoolean(p[2]));
                    if (p.length > 3) c.setStyle(Coaster.TrackStyle.parse(p[3]));
                }
                case "NODE" -> {
                    if (c == null) c = net.createCoaster(world, name);
                    TrackNode n = net.addNode(c, UUID.fromString(p[1]),
                            new Vector3d(d(p[2]), d(p[3]), d(p[4])), new Vector3d(d(p[5]), d(p[6]), d(p[7])));
                    if (p.length > 8 && !p[8].equals("-") && !p[8].isBlank()) {
                        String[] rb = p[8].split(";");
                        n.setRailBlock(new int[]{Integer.parseInt(rb[0]), Integer.parseInt(rb[1]), Integer.parseInt(rb[2])});
                    }
                    if (p.length > 9) n.setSwitchedTo(Integer.parseInt(p[9]));
                    if (p.length > 10) n.setDestination(p[10]);
                }
                case "ANIM" -> {
                    TrackNode n = net.node(UUID.fromString(p[1]));
                    if (n != null) n.animations().put(p[2], new TrackNode.NodeState(
                            new Vector3d(d(p[3]), d(p[4]), d(p[5])), new Vector3d(d(p[6]), d(p[7]), d(p[8]))));
                }
                case "CONN" -> pendingConns.add(new String[]{p[1], p[2]});
                default -> { }
            }
        }
    }

    private static String at(String[] p, int i) { return i < p.length ? p[i] : ""; }
    private static double d(String s) { return Double.parseDouble(s.trim()); }

    public void deleteFile(Coaster c) {
        try { Files.deleteIfExists(root.resolve(c.world().getName()).resolve(c.name() + ".csv")); } catch (IOException ignored) {}
    }

    // ------------------------------------------------------------------ export / import

    /** Ordered list of nodes along a coaster (follows the main line from an end, or around the loop). */
    public static List<TrackNode> chain(Coaster c) {
        List<TrackNode> out = new ArrayList<>();
        if (c.nodes().isEmpty()) return out;
        TrackNode start = c.nodes().get(0);
        for (TrackNode n : c.nodes()) if (n.connections().size() == 1) { start = n; break; }
        Set<TrackNode> seen = new HashSet<>();
        TrackNode prev = null, cur = start;
        while (cur != null && seen.add(cur)) {
            out.add(cur);
            TrackNode next = null;
            for (TrackConnection con : cur.connections()) {
                TrackNode o = con.other(cur);
                if (o != prev && !seen.contains(o) && o.coaster() == c) { next = o; break; }
            }
            prev = cur;
            cur = next;
        }
        return out;
    }

    public Path exportCsv(Coaster c, String fileName, boolean nl2) throws IOException {
        Files.createDirectories(exportDir());
        Path f = exportDir().resolve(fileName.endsWith(".csv") ? fileName : fileName + ".csv");
        List<TrackNode> chain = chain(c);
        try (BufferedWriter w = Files.newBufferedWriter(f, StandardCharsets.UTF_8)) {
            if (nl2) {
                w.write("\"No.\"\t\"PosX\"\t\"PosY\"\t\"PosZ\"\t\"FrontX\"\t\"FrontY\"\t\"FrontZ\"\t\"LeftX\"\t\"LeftY\"\t\"LeftZ\"\t\"UpX\"\t\"UpY\"\t\"UpZ\"\n");
                int no = 1;
                for (int i = 0; i + 1 < chain.size() || (i < chain.size() && i == chain.size() - 1 && chain.size() == 1); i++) {
                    TrackNode a = chain.get(i);
                    if (i + 1 >= chain.size()) break;
                    TrackConnection con = a.connectionTo(chain.get(i + 1));
                    if (con == null) continue;
                    double len = con.length();
                    boolean fwd = con.a() == a;
                    int steps = Math.max(1, (int) Math.ceil(len));
                    for (int s = 0; s < steps; s++) {
                        double dd = len * s / steps;
                        double dist = fwd ? dd : len - dd;
                        Vector3d p = con.posAt(dist), f2 = con.dirAt(dist), u = con.upAt(dist);
                        if (!fwd) f2.negate();
                        Vector3d left = new Vector3d(u).cross(f2).normalize();
                        w.write(no++ + "\t" + nl(p.x) + "\t" + nl(p.y) + "\t" + nl(-p.z) + "\t" + nl(f2.x) + "\t" + nl(f2.y) + "\t" + nl(-f2.z)
                                + "\t" + nl(left.x) + "\t" + nl(left.y) + "\t" + nl(-left.z) + "\t" + nl(u.x) + "\t" + nl(u.y) + "\t" + nl(-u.z) + "\n");
                    }
                }
            } else {
                w.write("# ThemeparkCoasters export: x,y,z,upx,upy,upz (in order)\n");
                for (TrackNode n : chain) {
                    Vector3d p = n.posRef(), u = n.up();
                    w.write(p.x + "," + p.y + "," + p.z + "," + u.x + "," + u.y + "," + u.z + "\n");
                }
            }
        }
        return f;
    }

    private static String nl(double v) { return String.format(Locale.ROOT, "%.6f", v); }

    /**
     * Import a CSV (own export format or NoLimits 2) as a new coaster. The first point is placed at {@code origin}.
     * @return the created coaster
     */
    public Coaster importCsv(Path f, World world, Vector3d origin, String coasterName) throws IOException {
        List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
        List<Vector3d[]> pts = new ArrayList<>();
        boolean nl2 = !lines.isEmpty() && lines.get(0).contains("PosX");
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#") || line.contains("PosX")) continue;
            String[] p = line.replace("\"", "").split(nl2 ? "\t" : ",");
            try {
                if (nl2) {
                    Vector3d pos = new Vector3d(d(p[1]), d(p[2]), -d(p[3]));
                    Vector3d up = p.length >= 13 ? new Vector3d(d(p[10]), d(p[11]), -d(p[12])) : new Vector3d(0, 1, 0);
                    pts.add(new Vector3d[]{pos, up});
                } else {
                    pts.add(new Vector3d[]{new Vector3d(d(p[0]), d(p[1]), d(p[2])), new Vector3d(d(p[3]), d(p[4]), d(p[5]))});
                }
            } catch (Exception ignored) { }
        }
        if (pts.isEmpty()) throw new IOException("Keine Punkte in " + f.getFileName());
        Vector3d offset = new Vector3d(origin).sub(pts.get(0)[0]);
        Coaster c = net.createCoaster(world, net.freeName(world, coasterName));
        TrackNode prev = null, first = null;
        Vector3d lastPos = null;
        double minSpacing = nl2 ? 2.0 : 0.0;
        for (int i = 0; i < pts.size(); i++) {
            Vector3d pos = new Vector3d(pts.get(i)[0]).add(offset);
            if (lastPos != null && pos.distance(lastPos) < minSpacing && i != pts.size() - 1) continue;
            TrackNode n = net.addNode(c, pos, pts.get(i)[1]);
            if (prev != null) net.connect(prev, n); else first = n;
            prev = n;
            lastPos = pos;
        }
        if (first != null && prev != null && first != prev && first.posRef().distance(prev.posRef()) < 4.0
                && first.connections().size() < 2) {
            net.connect(prev, first);
        }
        return c;
    }

    public static void runAsyncSafe(Runnable r) { Bukkit.getScheduler().runTask(Objects.requireNonNull(Bukkit.getPluginManager().getPlugin("ThemeparkCoasters")), r); }

    @SuppressWarnings("unused") private static String f(double d) { return MathUtil.fmt(d); }
}
