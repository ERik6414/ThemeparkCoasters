package de.themepark.coasters.editor;

import de.themepark.coasters.ThemeparkCoasters;
import de.themepark.coasters.track.Coaster;
import de.themepark.coasters.track.TrackConnection;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.util.MathUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.joml.Vector3d;

import java.util.*;

/** In-game track editor (TC-Coasters style), with undo/redo and a clipboard. */
public final class EditorManager implements Listener {
    public enum Mode {
        CREATE("Erstellen", "Rechtsklick: neuer Node (verbunden mit Auswahl)"),
        MOVE("Bewegen", "Rechtsklick halten: Auswahl zur Blickposition ziehen"),
        ORIENT("Neigen", "Rechtsklick: +15° Neigung, Schleichen+Rechtsklick: -15°"),
        CONNECT("Verbinden", "Rechtsklick auf Node: mit Auswahl verbinden/trennen"),
        DELETE("Löschen", "Rechtsklick auf Node: löschen"),
        RAIL("Schienenblock", "Rechtsklick auf Block: Schienenblock (für Schilder) setzen");
        final String label, help;
        Mode(String l, String h) { label = l; help = h; }
    }

    public static final class Session {
        public final Set<TrackNode> selected = new LinkedHashSet<>();
        public Mode mode = Mode.CREATE;
        public String coaster;
        public String animation;
        public final Deque<Snapshot[]> undo = new ArrayDeque<>();
        public final Deque<Snapshot[]> redo = new ArrayDeque<>();
        public List<ClipNode> clipboard = new ArrayList<>();
        long lastDrag;
        double dragDistance = 6;
    }

    public record ClipNode(int index, Vector3d rel, Vector3d up, List<Integer> links, List<String[]> signs) {}

    /** State of a set of nodes (for undo/redo). */
    public record Snapshot(Map<UUID, NodeData> nodes, Set<UUID> scope) {}
    public record NodeData(UUID id, String coaster, String world, Vector3d pos, Vector3d up, int[] rail, List<String[]> signs, Set<UUID> links) {}

    private final ThemeparkCoasters plugin;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final NamespacedKey toolKey;
    private long tick;

    public EditorManager(ThemeparkCoasters plugin) {
        this.plugin = plugin;
        this.toolKey = new NamespacedKey(plugin, "editor_tool");
    }

    public Session session(Player p) { return sessions.computeIfAbsent(p.getUniqueId(), k -> new Session()); }

    public ItemStack tool() {
        ItemStack it = new ItemStack(Material.BLAZE_ROD);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text("Strecken-Editor", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text("Linksklick: Node auswählen (Schleichen: hinzufügen)", NamedTextColor.GRAY),
                Component.text("Rechtsklick: Aktion des Modus", NamedTextColor.GRAY),
                Component.text("F (Hand tauschen): Modus wechseln", NamedTextColor.GRAY)));
        m.getPersistentDataContainer().set(toolKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    public boolean isTool(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(toolKey, PersistentDataType.BYTE);
    }

    private boolean holding(Player p) { return isTool(p.getInventory().getItemInMainHand()); }

    // ------------------------------------------------------------------ input

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (!holding(e.getPlayer())) return;
        e.setCancelled(true);
        Session s = session(e.getPlayer());
        Mode[] m = Mode.values();
        s.mode = m[(s.mode.ordinal() + (e.getPlayer().isSneaking() ? m.length - 1 : 1)) % m.length];
        e.getPlayer().sendActionBar(Component.text("Modus: " + s.mode.label + " – " + s.mode.help, NamedTextColor.YELLOW));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !holding(e.getPlayer())) return;
        Player p = e.getPlayer();
        if (!p.hasPermission("themepark.edit")) { p.sendMessage(Component.text("Keine Rechte zum Bearbeiten.", NamedTextColor.RED)); return; }
        e.setCancelled(true);
        Session s = session(p);
        Vector3d eye = MathUtil.of(p.getEyeLocation());
        org.bukkit.util.Vector look = p.getEyeLocation().getDirection();
        Vector3d dir = new Vector3d(look.getX(), look.getY(), look.getZ());
        TrackNode looked = plugin.network().pick(p.getWorld(), eye, dir, 64, 0.6);
        boolean left = e.getAction() == Action.LEFT_CLICK_AIR || e.getAction() == Action.LEFT_CLICK_BLOCK;
        if (left) {
            if (!p.isSneaking()) s.selected.clear();
            if (looked != null) {
                if (!s.selected.remove(looked) || !p.isSneaking()) s.selected.add(looked);
                s.coaster = looked.coaster().name();
            }
            p.sendActionBar(Component.text(s.selected.size() + " Node(s) ausgewählt" + (looked != null ? " – " + looked.coaster().name() : ""), NamedTextColor.AQUA));
            return;
        }
        switch (s.mode) {
            case CREATE -> create(p, s, e.getClickedBlock(), e.getBlockFace(), eye, dir);
            case MOVE -> drag(p, s, eye, dir);
            case ORIENT -> orient(p, s, p.isSneaking() ? -15 : 15);
            case CONNECT -> { if (looked != null) connect(p, s, looked); }
            case DELETE -> { if (looked != null) delete(p, s, List.of(looked)); }
            case RAIL -> rail(p, s, e.getClickedBlock());
        }
    }

    private boolean editable(Player p, Coaster c) {
        if (c.locked() && !p.hasPermission("themepark.lock")) {
            p.sendActionBar(Component.text("Diese Achterbahn ist gesperrt (/tcc unlock).", NamedTextColor.RED));
            return false;
        }
        return true;
    }

    private void create(Player p, Session s, Block clicked, org.bukkit.block.BlockFace face, Vector3d eye, Vector3d dir) {
        Vector3d at;
        if (clicked != null && face != null) {
            Block b = clicked.getRelative(face);
            at = new Vector3d(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5);
        } else at = new Vector3d(eye).add(new Vector3d(dir).mul(s.dragDistance));
        Coaster c;
        TrackNode prev = s.selected.size() == 1 ? s.selected.iterator().next() : null;
        if (prev != null) c = prev.coaster();
        else {
            c = s.coaster != null ? plugin.network().coaster(p.getWorld(), s.coaster) : null;
            if (c == null) c = plugin.network().createCoaster(p.getWorld(), plugin.network().freeName(p.getWorld(), "coaster"));
        }
        if (!editable(p, c)) return;
        Set<UUID> scope = new HashSet<>();
        if (prev != null) scope.add(prev.id());
        Snapshot before = snapshot(scope);
        TrackNode n = plugin.network().addNode(c, at, new Vector3d(0, 1, 0));
        if (prev != null) plugin.network().connect(prev, n);
        scope.add(n.id());
        record(s, before, snapshot(scope));
        s.selected.clear();
        s.selected.add(n);
        s.coaster = c.name();
        p.sendActionBar(Component.text("Node erstellt in " + c.name(), NamedTextColor.GREEN));
    }

    private void drag(Player p, Session s, Vector3d eye, Vector3d dir) {
        if (s.selected.isEmpty()) return;
        long now = System.currentTimeMillis();
        TrackNode anchor = s.selected.iterator().next();
        if (!editable(p, anchor.coaster())) return;
        if (now - s.lastDrag > 400) {
            s.dragDistance = Math.max(2, anchor.posRef().distance(eye));
            Set<UUID> scope = ids(s.selected);
            s.undo.push(new Snapshot[]{snapshot(scope), null});
            s.redo.clear();
        }
        s.lastDrag = now;
        Vector3d target = new Vector3d(eye).add(new Vector3d(dir).mul(s.dragDistance));
        if (p.isSneaking()) target.set(Math.round(target.x * 2) / 2.0, Math.round(target.y * 2) / 2.0, Math.round(target.z * 2) / 2.0);
        Vector3d delta = target.sub(anchor.pos());
        for (TrackNode n : s.selected) plugin.network().moveNode(n, n.pos().add(delta));
        Snapshot[] top = s.undo.peek();
        if (top != null && top[1] == null) top[1] = snapshot(ids(s.selected));
        else if (top != null) top[1] = snapshot(ids(s.selected));
    }

    private void orient(Player p, Session s, double deg) {
        if (s.selected.isEmpty()) return;
        Snapshot before = snapshot(ids(s.selected));
        for (TrackNode n : s.selected) {
            if (!editable(p, n.coaster())) return;
            Vector3d f = n.direction();
            plugin.network().setUp(n, MathUtil.rotateAround(MathUtil.orthoUp(f, n.up()), f, Math.toRadians(deg)));
        }
        record(s, before, snapshot(ids(s.selected)));
        p.sendActionBar(Component.text("Neigung " + (deg > 0 ? "+" : "") + (int) deg + "°", NamedTextColor.YELLOW));
    }

    private void connect(Player p, Session s, TrackNode target) {
        if (s.selected.isEmpty()) return;
        Set<UUID> scope = ids(s.selected);
        scope.add(target.id());
        Snapshot before = snapshot(scope);
        for (TrackNode n : s.selected) {
            if (n == target) continue;
            if (n.connectionTo(target) != null) plugin.network().disconnect(n, target);
            else plugin.network().connect(n, target);
        }
        record(s, before, snapshot(scope));
        p.sendActionBar(Component.text("Verbindung geändert", NamedTextColor.GREEN));
    }

    public void delete(Player p, Session s, Collection<TrackNode> nodes) {
        Set<UUID> scope = new HashSet<>();
        for (TrackNode n : nodes) {
            if (!editable(p, n.coaster())) return;
            scope.add(n.id());
            for (TrackConnection c : n.connections()) scope.add(c.other(n).id());
        }
        Snapshot before = snapshot(scope);
        for (TrackNode n : new ArrayList<>(nodes)) plugin.network().removeNode(n);
        s.selected.removeAll(nodes);
        record(s, before, snapshot(scope));
        p.sendActionBar(Component.text(nodes.size() + " Node(s) gelöscht", NamedTextColor.RED));
    }

    private void rail(Player p, Session s, Block b) {
        if (b == null || s.selected.isEmpty()) return;
        Snapshot before = snapshot(ids(s.selected));
        for (TrackNode n : s.selected) { n.setRailBlock(new int[]{b.getX(), b.getY(), b.getZ()}); n.coaster().markDirty(); }
        record(s, before, snapshot(ids(s.selected)));
        plugin.signs().invalidate();
        p.sendActionBar(Component.text("Schienenblock gesetzt: " + b.getX() + " " + b.getY() + " " + b.getZ(), NamedTextColor.GREEN));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) { sessions.remove(e.getPlayer().getUniqueId()); }

    // ------------------------------------------------------------------ undo / redo

    public static Set<UUID> ids(Collection<TrackNode> nodes) {
        Set<UUID> s = new HashSet<>();
        for (TrackNode n : nodes) s.add(n.id());
        return s;
    }

    public Snapshot snapshot(Set<UUID> scope) {
        Map<UUID, NodeData> m = new HashMap<>();
        for (UUID id : scope) {
            TrackNode n = plugin.network().node(id);
            if (n == null) continue;
            Set<UUID> links = new HashSet<>();
            for (TrackConnection c : n.connections()) links.add(c.other(n).id());
            List<String[]> signs = new ArrayList<>();
            for (String[] sg : n.signs()) signs.add(sg.clone());
            m.put(id, new NodeData(id, n.coaster().name(), n.world().getName(), n.pos(), n.up(), n.railBlockRaw(), signs, links));
        }
        return new Snapshot(m, new HashSet<>(scope));
    }

    public void record(Session s, Snapshot before, Snapshot after) {
        s.undo.push(new Snapshot[]{before, after});
        while (s.undo.size() > 64) s.undo.removeLast();
        s.redo.clear();
    }

    /** Restore a snapshot: nodes in scope that are missing are created, extra ones removed, positions/links reset. */
    public void apply(Snapshot snap) {
        var net = plugin.network();
        for (UUID id : snap.scope()) {
            NodeData d = snap.nodes().get(id);
            TrackNode n = net.node(id);
            if (d == null) { if (n != null) net.removeNode(n); continue; }
            World w = Bukkit.getWorld(d.world());
            if (w == null) continue;
            if (n == null) {
                Coaster c = net.createCoaster(w, d.coaster());
                n = net.addNode(c, id, d.pos(), d.up());
            } else {
                net.moveNode(n, d.pos());
                net.setUp(n, d.up());
            }
            n.setRailBlock(d.rail());
            n.signs().clear();
            n.signs().addAll(d.signs());
        }
        for (UUID id : snap.scope()) {
            NodeData d = snap.nodes().get(id);
            TrackNode n = net.node(id);
            if (d == null || n == null) continue;
            for (TrackConnection c : new ArrayList<>(n.connections())) {
                TrackNode o = c.other(n);
                if (!d.links().contains(o.id()) && snap.scope().contains(o.id())) net.disconnect(n, o);
            }
            for (UUID l : d.links()) {
                TrackNode o = net.node(l);
                if (o != null && n.connectionTo(o) == null) net.connect(n, o);
            }
        }
        plugin.signs().invalidate();
    }

    public boolean undo(Player p) {
        Session s = session(p);
        Snapshot[] e = s.undo.poll();
        if (e == null) return false;
        apply(e[0]);
        s.redo.push(e);
        return true;
    }

    public boolean redo(Player p) {
        Session s = session(p);
        Snapshot[] e = s.redo.poll();
        if (e == null || e[1] == null) return false;
        apply(e[1]);
        s.undo.push(e);
        return true;
    }

    // ------------------------------------------------------------------ clipboard

    public int copy(Player p, boolean cut) {
        Session s = session(p);
        if (s.selected.isEmpty()) return 0;
        List<TrackNode> list = new ArrayList<>(s.selected);
        Vector3d origin = new Vector3d(Math.floor(p.getLocation().getX()), Math.floor(p.getLocation().getY()), Math.floor(p.getLocation().getZ()));
        float yaw = p.getLocation().getYaw();
        List<ClipNode> clip = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            TrackNode n = list.get(i);
            List<Integer> links = new ArrayList<>();
            for (TrackConnection c : n.connections()) {
                int j = list.indexOf(c.other(n));
                if (j > i) links.add(j);
            }
            Vector3d rel = MathUtil.rotateAround(n.pos().sub(origin), new Vector3d(0, 1, 0), Math.toRadians(yaw));
            Vector3d up = MathUtil.rotateAround(n.up(), new Vector3d(0, 1, 0), Math.toRadians(yaw));
            List<String[]> signs = new ArrayList<>();
            for (String[] sg : n.signs()) signs.add(sg.clone());
            clip.add(new ClipNode(i, rel, up, links, signs));
        }
        s.clipboard = clip;
        if (cut) delete(p, s, list);
        return clip.size();
    }

    public int paste(Player p) {
        Session s = session(p);
        if (s.clipboard.isEmpty()) return 0;
        Vector3d origin = new Vector3d(Math.floor(p.getLocation().getX()), Math.floor(p.getLocation().getY()), Math.floor(p.getLocation().getZ()));
        float yaw = p.getLocation().getYaw();
        Coaster c = plugin.network().createCoaster(p.getWorld(), plugin.network().freeName(p.getWorld(), "coaster"));
        List<TrackNode> made = new ArrayList<>();
        for (ClipNode cn : s.clipboard) {
            Vector3d pos = MathUtil.rotateAround(cn.rel(), new Vector3d(0, 1, 0), -Math.toRadians(yaw)).add(origin);
            Vector3d up = MathUtil.rotateAround(cn.up(), new Vector3d(0, 1, 0), -Math.toRadians(yaw));
            TrackNode n = plugin.network().addNode(c, pos, up);
            for (String[] sg : cn.signs()) n.signs().add(sg.clone());
            made.add(n);
        }
        for (ClipNode cn : s.clipboard) for (int j : cn.links()) plugin.network().connect(made.get(cn.index()), made.get(j));
        record(s, new Snapshot(Map.of(), ids(made)), snapshot(ids(made)));
        s.selected.clear();
        s.selected.addAll(made);
        s.coaster = c.name();
        return made.size();
    }

    // ------------------------------------------------------------------ visualisation

    public void tick() {
        tick++;
        if (tick % 4 != 0) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!holding(p)) continue;
            Session s = session(p);
            Vector3d eye = MathUtil.of(p.getLocation());
            World w = p.getWorld();
            List<TrackNode> near = plugin.network().nodesNear(w, eye, 48);
            Set<TrackConnection> drawn = new HashSet<>();
            Particle.DustOptions white = new Particle.DustOptions(Color.WHITE, 0.9f);
            Particle.DustOptions yellow = new Particle.DustOptions(Color.YELLOW, 1.4f);
            Particle.DustOptions red = new Particle.DustOptions(Color.RED, 1.2f);
            Particle.DustOptions line = new Particle.DustOptions(Color.fromRGB(120, 200, 255), 0.6f);
            Particle.DustOptions green = new Particle.DustOptions(Color.LIME, 0.5f);
            int budget = 900;
            for (TrackNode n : near) {
                Vector3d np = n.posRef();
                Particle.DustOptions col = s.selected.contains(n) ? yellow : (n.connections().size() > 2 ? red : white);
                p.spawnParticle(Particle.DUST, np.x, np.y, np.z, 1, 0, 0, 0, 0, col);
                Vector3d u = n.up();
                for (double k = 0.25; k <= 0.75; k += 0.25) p.spawnParticle(Particle.DUST, np.x + u.x * k, np.y + u.y * k, np.z + u.z * k, 1, 0, 0, 0, 0, green);
                for (TrackConnection c : n.connections()) {
                    if (!drawn.add(c) || budget <= 0) continue;
                    double len = c.length();
                    for (double d = 0.5; d < len && budget > 0; d += 0.75, budget--) {
                        Vector3d q = c.posAt(d);
                        p.spawnParticle(Particle.DUST, q.x, q.y, q.z, 1, 0, 0, 0, 0, line);
                    }
                }
            }
            if (tick % 20 == 0) p.sendActionBar(Component.text("Editor: " + s.mode.label + " | " + s.selected.size() + " ausgewählt"
                    + (s.coaster != null ? " | " + s.coaster : "") + " | F = Modus", NamedTextColor.GOLD));
        }
    }
}
