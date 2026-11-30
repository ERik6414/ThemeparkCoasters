package de.themepark.coasters.command;

import de.themepark.coasters.ThemeparkCoasters;
import de.themepark.coasters.editor.EditorManager;
import de.themepark.coasters.ride.RideLibrary;
import de.themepark.coasters.sign.SignAction;
import de.themepark.coasters.track.*;
import de.themepark.coasters.train.Controllers;
import de.themepark.coasters.train.Train;
import de.themepark.coasters.train.TrainProperties;
import de.themepark.coasters.train.TrainType;
import de.themepark.coasters.util.MathUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.joml.Vector3d;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/** /tpc, /tcc and /train. */
public final class Commands implements TabExecutor {
    private final ThemeparkCoasters plugin;

    public Commands(ThemeparkCoasters plugin) { this.plugin = plugin; }

    private static void ok(CommandSender s, String m) { s.sendMessage(Component.text(m, NamedTextColor.GREEN)); }
    private static void err(CommandSender s, String m) { s.sendMessage(Component.text(m, NamedTextColor.RED)); }
    private static void info(CommandSender s, String m) { s.sendMessage(Component.text(m, NamedTextColor.GRAY)); }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        try {
            switch (cmd.getName().toLowerCase(Locale.ROOT)) {
                case "tcc" -> track(s, a);
                case "train" -> train(s, a);
                default -> main(s, a);
            }
        } catch (NumberFormatException e) {
            err(s, "Ungültige Zahl: " + e.getMessage());
        }
        return true;
    }

    // ------------------------------------------------------------------ /tpc

    private void main(CommandSender s, String[] a) {
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        String[] rest = a.length > 1 ? Arrays.copyOfRange(a, 1, a.length) : new String[0];
        switch (sub) {
            case "track", "tcc" -> track(s, rest);
            case "train", "zug" -> train(s, rest);
            case "ride", "bahn" -> ride(s, rest);
            case "signs", "schilder" -> signs(s, rest);
            case "reload" -> {
                if (!s.hasPermission("themepark.admin")) { err(s, "Keine Rechte."); return; }
                plugin.reloadAll();
                ok(s, "ThemeparkCoasters neu geladen.");
            }
            case "save" -> { plugin.storage().saveAll(false); ok(s, "Alle Achterbahnen gespeichert."); }
            case "pack" -> {
                if (!(s instanceof Player p)) return;
                if (plugin.settings().packUrl.isBlank()) { err(s, "Kein Resource-Pack in der config.yml eingetragen."); return; }
                plugin.sendPack(p);
                ok(s, "Resource-Pack wird gesendet.");
            }
            case "status" -> {
                info(s, "Achterbahnen: " + plugin.network().allCoasters().size() + ", Nodes: " + plugin.network().allNodes().size()
                        + ", Züge: " + plugin.trains().all().size() + ", Strecken-Displays: " + plugin.renderer().pieceCount());
            }
            default -> help(s);
        }
    }

    private void help(CommandSender s) {
        s.sendMessage(Component.text("ThemeparkCoasters – Hilfe", NamedTextColor.GOLD));
        String[][] lines = {
                {"/tpc ride build <krake|kaernan> [szenerie] [züge]", "Fertige Achterbahn an deiner Position bauen"},
                {"/tcc give", "Strecken-Editor (Linksklick wählen, Rechtsklick Aktion, F Modus)"},
                {"/tcc help", "Alle Strecken-Befehle (TC-Coasters)"},
                {"/train spawn <typ>", "Zug am nächsten Node spawnen"},
                {"/train help", "Alle Zug-Befehle (TrainCarts)"},
                {"/tpc signs", "Alle Schildtypen mit Erklärung"},
                {"/tpc pack", "Resource-Pack laden"},
                {"/tpc status | save | reload", "Status, Speichern, Neu laden"},
        };
        for (String[] l : lines) s.sendMessage(Component.text(l[0], NamedTextColor.YELLOW).clickEvent(ClickEvent.suggestCommand(l[0].split(" <")[0].split(" \\[")[0] + " "))
                .append(Component.text(" – " + l[1], NamedTextColor.GRAY)));
    }

    private void signs(CommandSender s, String[] a) {
        String filter = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : null;
        s.sendMessage(Component.text("Schilder (Zeile 1: [+train] / [train] / [cart] ...)", NamedTextColor.GOLD));
        for (SignAction act : plugin.signs().uniqueActions()) {
            if (filter != null && !act.category().toLowerCase(Locale.ROOT).startsWith(filter) && !act.name().startsWith(filter)) continue;
            s.sendMessage(Component.text("[" + act.category() + "] ", NamedTextColor.DARK_GRAY)
                    .append(Component.text(act.usage(), NamedTextColor.YELLOW))
                    .append(Component.text(" – " + act.description(), NamedTextColor.GRAY)));
        }
    }

    // ------------------------------------------------------------------ rides

    private void ride(CommandSender s, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("list")) {
            s.sendMessage(Component.text("Verfügbare Fahrgeschäfte:", NamedTextColor.GOLD));
            RideLibrary.RIDES.forEach((k, v) -> s.sendMessage(Component.text(k, NamedTextColor.YELLOW)
                    .clickEvent(ClickEvent.suggestCommand("/tpc ride build " + k + " szenerie 1"))
                    .append(Component.text(" – " + v, NamedTextColor.GRAY))));
            return;
        }
        if (!s.hasPermission("themepark.ride.build")) { err(s, "Keine Rechte (themepark.ride.build)."); return; }
        if (a[0].equalsIgnoreCase("remove") && a.length >= 2) {
            Coaster c = plugin.network().findCoaster(a[1]);
            if (c == null) { err(s, "Achterbahn nicht gefunden. /tcc list"); return; }
            int legacy = 0;
            if (a.length > 2 && a[2].equalsIgnoreCase("alt")) {
                int ground = c.nodes().isEmpty() ? 0 : (int) Math.floor(c.nodes().get(0).posRef().y - 1.2);
                legacy = plugin.rides().clearLegacy(c, ground);
            }
            int restored = plugin.rides().remove(c);
            ok(s, "Fahrgeschäft " + a[1] + " entfernt (" + restored + " Blöcke wiederhergestellt" + (legacy > 0 ? ", " + legacy + " alte Szenerie-Blöcke entfernt" : "") + ").");
            return;
        }
        if (a[0].equalsIgnoreCase("build") && a.length >= 2) {
            boolean scenery = false;
            int trains = 1;
            Location loc;
            int from = 2;
            if (s instanceof Player p) loc = p.getLocation();
            else {
                // console: /tpc ride build <name> <welt> <x> <y> <z> <yaw> [szenerie] [züge]
                if (a.length < 7) { err(s, "Konsole: /tpc ride build <name> <welt> <x> <y> <z> <yaw> [szenerie] [züge]"); return; }
                org.bukkit.World w = plugin.getServer().getWorld(a[2]);
                if (w == null) { err(s, "Welt nicht gefunden."); return; }
                loc = new Location(w, Double.parseDouble(a[3]), Double.parseDouble(a[4]), Double.parseDouble(a[5]), Float.parseFloat(a[6]), 0);
                from = 7;
            }
            for (int i = from; i < a.length; i++) {
                String o = a[i].toLowerCase(Locale.ROOT);
                if (o.startsWith("szen") || o.startsWith("scen")) scenery = true;
                else trains = Math.max(0, Math.min(3, Integer.parseInt(o)));
            }
            loc.setYaw(Math.round(loc.getYaw() / 90f) * 90f);
            RideLibrary.Result r = plugin.rides().build(a[1], loc, scenery, trains);
            if (r == null) { err(s, "Unbekanntes Fahrgeschäft. /tpc ride list"); return; }
            ok(s, "Gebaut: " + r.coaster().name() + " – " + r.info() + (scenery ? ", " + r.sceneryBlocks() + " Blöcke Szenerie" : "")
                    + ", " + r.trains().size() + " Zug/Züge.");
            info(s, "Einsteigen: Rechtsklick auf einen Sitz, sobald die Bügel offen sind. Entfernen: /tcc deletecoaster " + r.coaster().name());
            return;
        }
        err(s, "/tpc ride build <krake|kaernan> [szenerie] [anzahl züge 0-3]");
    }

    // ------------------------------------------------------------------ /tcc

    private void track(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) { err(s, "Nur ingame."); return; }
        if (!p.hasPermission("themepark.edit")) { err(s, "Keine Rechte (themepark.edit)."); return; }
        EditorManager ed = plugin.editor();
        EditorManager.Session ses = ed.session(p);
        TrackNetwork net = plugin.network();
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "give" -> { p.getInventory().addItem(ed.tool()); ok(s, "Strecken-Editor erhalten. F wechselt den Modus."); }
            case "mode" -> {
                if (a.length < 2) { info(s, "Modi: " + Arrays.stream(EditorManager.Mode.values()).map(Enum::name).collect(Collectors.joining(", "))); return; }
                ses.mode = EditorManager.Mode.valueOf(a[1].toUpperCase(Locale.ROOT));
                ok(s, "Modus: " + ses.mode.name());
            }
            case "undo" -> { if (ed.undo(p)) ok(s, "Rückgängig gemacht."); else err(s, "Nichts rückgängig zu machen."); }
            case "redo" -> { if (ed.redo(p)) ok(s, "Wiederhergestellt."); else err(s, "Nichts wiederherzustellen."); }
            case "copy" -> ok(s, ed.copy(p, false) + " Nodes kopiert.");
            case "cut" -> ok(s, ed.copy(p, true) + " Nodes ausgeschnitten.");
            case "paste" -> ok(s, ed.paste(p) + " Nodes eingefügt (ausgerichtet nach deiner Blickrichtung).");
            case "delete" -> ed.delete(p, ses, new ArrayList<>(ses.selected));
            case "select" -> {
                String what = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "clear";
                ses.selected.clear();
                if (what.equals("all") || what.equals("coaster")) {
                    Coaster c = a.length > 2 ? net.coaster(p.getWorld(), a[2]) : (ses.coaster == null ? null : net.coaster(p.getWorld(), ses.coaster));
                    if (c == null) { TrackNode n = net.nearestNode(p.getWorld(), MathUtil.of(p.getLocation()), 32); if (n != null) c = n.coaster(); }
                    if (c != null) { ses.selected.addAll(c.nodes()); ses.coaster = c.name(); }
                }
                ok(s, ses.selected.size() + " Nodes ausgewählt.");
            }
            case "list" -> {
                s.sendMessage(Component.text("Achterbahnen in " + p.getWorld().getName() + ":", NamedTextColor.GOLD));
                for (Coaster c : net.coasters(p.getWorld())) {
                    TrackNode n0 = c.nodes().isEmpty() ? null : c.nodes().get(0);
                    s.sendMessage(Component.text(" " + c.name() + (c.locked() ? " [gesperrt]" : ""), NamedTextColor.YELLOW)
                            .append(Component.text(" – " + c.nodes().size() + " Nodes, " + Math.round(c.trackLength()) + " m", NamedTextColor.GRAY))
                            .clickEvent(n0 == null ? null : ClickEvent.runCommand("/tp " + (int) n0.posRef().x + " " + ((int) n0.posRef().y + 2) + " " + (int) n0.posRef().z)));
                }
            }
            case "info" -> {
                TrackNode n = ses.selected.isEmpty() ? net.nearestNode(p.getWorld(), MathUtil.of(p.getLocation()), 16) : ses.selected.iterator().next();
                if (n == null) { err(s, "Kein Node in der Nähe."); return; }
                Vector3d pp = n.posRef(), u = n.up();
                info(s, "Node " + n.coaster().name() + " @ " + MathUtil.fmt(pp.x) + " " + MathUtil.fmt(pp.y) + " " + MathUtil.fmt(pp.z)
                        + " | up " + MathUtil.fmt(u.x) + " " + MathUtil.fmt(u.y) + " " + MathUtil.fmt(u.z) + " | Verbindungen " + n.connections().size()
                        + " | Schienenblock " + n.railBlock().getX() + " " + n.railBlock().getY() + " " + n.railBlock().getZ()
                        + (n.destination() != null ? " | Ziel " + n.destination() : ""));
                for (String[] sg : n.signs()) info(s, "  Schild: " + String.join(" | ", sg));
                for (var sd : plugin.signs().signsAt(n)) if (!sd.isVirtual()) info(s, "  Echtes Schild: " + sd);
            }
            case "lock", "unlock" -> {
                if (!p.hasPermission("themepark.lock")) { err(s, "Keine Rechte (themepark.lock)."); return; }
                Set<Coaster> cs = new HashSet<>();
                for (TrackNode n : ses.selected) cs.add(n.coaster());
                for (Coaster c : cs) c.setLocked(sub.equals("lock"));
                ok(s, cs.size() + " Achterbahn(en) " + (sub.equals("lock") ? "gesperrt." : "entsperrt."));
            }
            case "save" -> { plugin.storage().saveAll(false); ok(s, "Gespeichert."); }
            case "reload" -> { plugin.reloadAll(); ok(s, "Neu geladen."); }
            case "export" -> {
                boolean nl2 = a.length > 1 && a[1].equalsIgnoreCase("nl2");
                String file = a.length > (nl2 ? 2 : 1) ? a[nl2 ? 2 : 1] : null;
                Coaster c = selectedCoaster(p, ses);
                if (c == null) { err(s, "Wähle zuerst einen Node der Achterbahn aus."); return; }
                try {
                    Path f = plugin.storage().exportCsv(c, file == null ? c.name() + (nl2 ? "_nl2" : "") : file, nl2);
                    ok(s, "Exportiert nach " + plugin.getDataFolder().toPath().relativize(f));
                } catch (Exception e) { err(s, "Export fehlgeschlagen: " + e.getMessage()); }
            }
            case "import" -> {
                if (a.length < 2) {
                    try {
                        Files.createDirectories(plugin.storage().importDir());
                        try (var st = Files.list(plugin.storage().importDir())) {
                            info(s, "Dateien in import/: " + st.map(x -> x.getFileName().toString()).collect(Collectors.joining(", ")));
                        }
                    } catch (Exception ignored) {}
                    return;
                }
                Path f = plugin.storage().importDir().resolve(a[1]);
                if (!Files.exists(f)) f = plugin.storage().exportDir().resolve(a[1]);
                if (!Files.exists(f)) { err(s, "Datei nicht gefunden (import/ oder export/)."); return; }
                try {
                    Coaster c = plugin.storage().importCsv(f, p.getWorld(), MathUtil.of(p.getLocation()).add(0, 1, 0), a[1].replace(".csv", ""));
                    ok(s, "Importiert als " + c.name() + " (" + c.nodes().size() + " Nodes).");
                } catch (Exception e) { err(s, "Import fehlgeschlagen: " + e.getMessage()); }
            }
            case "posx", "posy", "posz" -> pos(p, ses, sub.charAt(3), Arrays.copyOfRange(a, 1, a.length));
            case "orientation", "orient" -> orientation(p, ses, Arrays.copyOfRange(a, 1, a.length));
            case "rail" -> rail(p, ses, Arrays.copyOfRange(a, 1, a.length));
            case "animation", "anim" -> animation(p, ses, Arrays.copyOfRange(a, 1, a.length));
            case "sign", "schild" -> nodeSign(p, ses, Arrays.copyOfRange(a, 1, a.length));
            case "destination", "dest" -> {
                for (TrackNode n : ses.selected) { n.setDestination(a.length > 1 && !a[1].equalsIgnoreCase("none") ? String.join(" ", Arrays.copyOfRange(a, 1, a.length)) : null); n.coaster().markDirty(); }
                ok(s, "Ziel gesetzt.");
            }
            case "switch", "weiche" -> {
                for (TrackNode n : ses.selected) n.setSwitchedTo(a.length > 1 ? Integer.parseInt(a[1]) : -1);
                ok(s, "Weichenstellung gesetzt.");
            }
            case "style" -> style(p, ses, Arrays.copyOfRange(a, 1, a.length));
            case "render" -> {
                String m = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "rebuild";
                switch (m) {
                    case "on" -> plugin.renderer().setEnabled(true);
                    case "off" -> plugin.renderer().setEnabled(false);
                    case "purge" -> ok(s, plugin.renderer().purgeStray(p.getWorld()) + " alte Strecken-Displays entfernt.");
                    default -> plugin.renderer().rebuildAll();
                }
                ok(s, "Strecken-Darstellung: " + m);
            }
            case "deletecoaster" -> {
                if (a.length < 2) { err(s, "/tcc deletecoaster <name>"); return; }
                Coaster c = net.coaster(p.getWorld(), a[1]);
                if (c == null) { err(s, "Nicht gefunden."); return; }
                for (Train t : new ArrayList<>(plugin.trains().all())) {
                    for (var car : t.cars()) if (car.position().connection().a().coaster() == c) { plugin.trains().destroy(t); break; }
                }
                plugin.storage().deleteFile(c);
                net.deleteCoaster(c);
                ses.selected.clear();
                ok(s, "Achterbahn " + a[1] + " gelöscht (Szenerie-Blöcke bleiben stehen).");
            }
            default -> trackHelp(s);
        }
    }

    private Coaster selectedCoaster(Player p, EditorManager.Session ses) {
        if (!ses.selected.isEmpty()) return ses.selected.iterator().next().coaster();
        if (ses.coaster != null) return plugin.network().coaster(p.getWorld(), ses.coaster);
        TrackNode n = plugin.network().nearestNode(p.getWorld(), MathUtil.of(p.getLocation()), 32);
        return n == null ? null : n.coaster();
    }

    private void trackHelp(CommandSender s) {
        String[] l = {"give – Editor-Werkzeug", "mode <" + Arrays.stream(EditorManager.Mode.values()).map(Enum::name).collect(Collectors.joining("|")) + ">",
                "undo | redo", "copy | cut | paste | delete", "select <all|clear> [achterbahn]", "list | info", "lock | unlock",
                "save | reload", "export [nl2] [datei] | import <datei>", "posx|posy|posz [add|align|average] <wert>",
                "orientation <x y z | up|down|north|... | roll <grad> | reset>", "rail <x y z | up|down|... | reset>",
                "animation <select|play|add|remove|clear> [name] [sekunden]", "sign <add|list|remove|clear> ... (virtuelle Node-Schilder)",
                "destination <name|none> | switch <index>", "style <visible|rail|spine|tie|gauge|ties> <wert>", "render <on|off|rebuild|purge>",
                "deletecoaster <name>"};
        s.sendMessage(Component.text("/tcc – Strecken-Befehle", NamedTextColor.GOLD));
        for (String x : l) info(s, " /tcc " + x);
    }

    private void pos(Player p, EditorManager.Session ses, char axis, String[] a) {
        if (ses.selected.isEmpty() || a.length == 0) { err(p, "/tcc pos" + axis + " [add|align|average] <wert>"); return; }
        EditorManager ed = plugin.editor();
        EditorManager.Snapshot before = ed.snapshot(EditorManager.ids(ses.selected));
        String mode = a[0].toLowerCase(Locale.ROOT);
        double avg = 0;
        for (TrackNode n : ses.selected) avg += comp(n.posRef(), axis);
        avg /= ses.selected.size();
        for (TrackNode n : ses.selected) {
            Vector3d q = n.pos();
            double v = comp(q, axis);
            double nv = switch (mode) {
                case "add" -> v + Double.parseDouble(a[1]);
                case "align" -> Math.floor(v) + Double.parseDouble(a[1]);
                case "average" -> avg;
                default -> Double.parseDouble(a[0]);
            };
            setComp(q, axis, nv);
            plugin.network().moveNode(n, q);
        }
        ed.record(ses, before, ed.snapshot(EditorManager.ids(ses.selected)));
        ok(p, ses.selected.size() + " Nodes geändert.");
    }

    private static double comp(Vector3d v, char a) { return a == 'x' ? v.x : a == 'y' ? v.y : v.z; }
    private static void setComp(Vector3d v, char a, double d) { if (a == 'x') v.x = d; else if (a == 'y') v.y = d; else v.z = d; }

    private static Vector3d face(String f) {
        BlockFace bf = BlockFace.valueOf(f.toUpperCase(Locale.ROOT));
        return new Vector3d(bf.getModX(), bf.getModY(), bf.getModZ());
    }

    private void orientation(Player p, EditorManager.Session ses, String[] a) {
        if (ses.selected.isEmpty() || a.length == 0) { err(p, "/tcc orientation <x y z | up|north|... | roll <grad> | reset>"); return; }
        EditorManager ed = plugin.editor();
        EditorManager.Snapshot before = ed.snapshot(EditorManager.ids(ses.selected));
        for (TrackNode n : ses.selected) {
            Vector3d up;
            if (a[0].equalsIgnoreCase("roll")) up = MathUtil.rotateAround(MathUtil.orthoUp(n.direction(), n.up()), n.direction(), Math.toRadians(Double.parseDouble(a[1])));
            else if (a[0].equalsIgnoreCase("reset")) up = new Vector3d(0, 1, 0);
            else if (a.length >= 3) up = new Vector3d(Double.parseDouble(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]));
            else up = face(a[0]);
            plugin.network().setUp(n, up);
        }
        ed.record(ses, before, ed.snapshot(EditorManager.ids(ses.selected)));
        ok(p, "Ausrichtung gesetzt.");
    }

    private void rail(Player p, EditorManager.Session ses, String[] a) {
        if (ses.selected.isEmpty() || a.length == 0) { err(p, "/tcc rail <x y z | up|down|... | reset>"); return; }
        for (TrackNode n : ses.selected) {
            if (a[0].equalsIgnoreCase("reset")) n.setRailBlock(null);
            else if (a.length >= 3) n.setRailBlock(new int[]{Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2])});
            else {
                Vector3d d = face(a[0]);
                var b = n.railBlock();
                n.setRailBlock(new int[]{b.getX() + (int) d.x, b.getY() + (int) d.y, b.getZ() + (int) d.z});
            }
            n.coaster().markDirty();
        }
        plugin.signs().invalidate();
        ok(p, "Schienenblock gesetzt.");
    }

    private void animation(Player p, EditorManager.Session ses, String[] a) {
        if (a.length == 0) { err(p, "/tcc animation <select|play|add|remove|clear> [name] [sekunden]"); return; }
        String name = a.length > 1 ? a[1] : ses.animation;
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "select" -> { ses.animation = name; ok(p, "Animation ausgewählt: " + name); }
            case "add" -> {
                for (TrackNode n : ses.selected) { n.animations().put(name, new TrackNode.NodeState(n.pos(), n.up())); n.coaster().markDirty(); }
                ok(p, "Aktuelle Lage als Animation '" + name + "' gespeichert (" + ses.selected.size() + " Nodes).");
            }
            case "remove" -> { for (TrackNode n : ses.selected) { n.animations().remove(name); n.coaster().markDirty(); } ok(p, "Entfernt."); }
            case "clear" -> { for (TrackNode n : ses.selected) { n.animations().clear(); n.coaster().markDirty(); } ok(p, "Alle Animationen entfernt."); }
            case "play" -> {
                double secs = a.length > 2 ? Double.parseDouble(a[2]) : 1.0;
                Collection<TrackNode> nodes = ses.selected.isEmpty() ? plugin.network().allNodes() : ses.selected;
                ok(p, plugin.animator().play(new ArrayList<>(nodes), name, secs) + " Nodes animiert.");
            }
            default -> err(p, "Unbekannt.");
        }
    }

    private void nodeSign(Player p, EditorManager.Session ses, String[] a) {
        if (ses.selected.isEmpty()) { err(p, "Wähle zuerst Nodes aus."); return; }
        String op = a.length == 0 ? "list" : a[0].toLowerCase(Locale.ROOT);
        switch (op) {
            case "add" -> {
                // /tcc sign add [+train] station 10s | 0.3  -> lines separated by |
                String joined = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
                String[] parts = joined.split("\\|", -1);
                List<String> lines = new ArrayList<>();
                for (String x : parts) lines.add(x.trim());
                if (lines.isEmpty() || !de.themepark.coasters.sign.SignData.isHeader(lines.get(0))) lines.add(0, "[+train]");
                while (lines.size() < 4) lines.add("");
                String[] l = lines.subList(0, 4).toArray(new String[0]);
                var d = de.themepark.coasters.sign.SignData.parse(l, null, null);
                if (d == null || plugin.signs().action(d.type) == null) { err(p, "Unbekannter Schildtyp. /tpc signs"); return; }
                for (TrackNode n : ses.selected) { n.signs().add(l.clone()); n.coaster().markDirty(); }
                plugin.signs().invalidate();
                ok(p, "Schild an " + ses.selected.size() + " Node(s): " + String.join(" | ", l));
            }
            case "remove" -> {
                int idx = a.length > 1 ? Integer.parseInt(a[1]) : 0;
                for (TrackNode n : ses.selected) if (idx < n.signs().size()) { n.signs().remove(idx); n.coaster().markDirty(); }
                plugin.signs().invalidate();
                ok(p, "Schild entfernt.");
            }
            case "clear" -> { for (TrackNode n : ses.selected) { n.signs().clear(); n.coaster().markDirty(); } plugin.signs().invalidate(); ok(p, "Schilder entfernt."); }
            default -> {
                for (TrackNode n : ses.selected) for (int i = 0; i < n.signs().size(); i++) info(p, i + ": " + String.join(" | ", n.signs().get(i)));
            }
        }
    }

    private void style(Player p, EditorManager.Session ses, String[] a) {
        Coaster c = selectedCoaster(p, ses);
        if (c == null || a.length < 2) { err(p, "/tcc style <visible|rail|spine|tie|gauge|ties> <wert>"); return; }
        Coaster.TrackStyle st = c.style();
        Material m = Material.matchMaterial(a[1]);
        st = switch (a[0].toLowerCase(Locale.ROOT)) {
            case "visible" -> st.withVisible(Boolean.parseBoolean(a[1]));
            case "rail" -> new Coaster.TrackStyle(st.visible(), m == null ? st.rail() : m, st.spine(), st.tie(), st.gauge(), st.tieSpacing());
            case "spine" -> new Coaster.TrackStyle(st.visible(), st.rail(), m == null ? st.spine() : m, st.tie(), st.gauge(), st.tieSpacing());
            case "tie" -> new Coaster.TrackStyle(st.visible(), st.rail(), st.spine(), m == null ? st.tie() : m, st.gauge(), st.tieSpacing());
            case "gauge" -> new Coaster.TrackStyle(st.visible(), st.rail(), st.spine(), st.tie(), Double.parseDouble(a[1]), st.tieSpacing());
            case "ties" -> new Coaster.TrackStyle(st.visible(), st.rail(), st.spine(), st.tie(), st.gauge(), Double.parseDouble(a[1]));
            default -> st;
        };
        c.setStyle(st);
        plugin.renderer().rebuild(c);
        ok(p, "Stil von " + c.name() + " geändert.");
    }

    // ------------------------------------------------------------------ /train

    private Train target(CommandSender s) {
        if (!(s instanceof Player p)) return null;
        Train t = plugin.trains().ridden(p);
        if (t == null) t = plugin.trains().nearest(p.getLocation(), 24);
        return t;
    }

    private void train(CommandSender s, String[] a) {
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        if (!sub.equals("list") && !sub.equals("types") && !sub.equals("help") && !s.hasPermission("themepark.train")) { err(s, "Keine Rechte (themepark.train)."); return; }
        switch (sub) {
            case "types", "typen" -> {
                for (TrainType t : plugin.trainTypes().all())
                    info(s, t.id + " – " + t.displayName + " (" + t.cars + " Wagen × " + t.seats.size() + " Sitze" + (t.carModel != null ? ", Modell " + t.carModel : ", Block-Modell") + ")");
            }
            case "list" -> {
                if (plugin.trains().all().isEmpty()) { info(s, "Keine Züge."); return; }
                for (Train t : plugin.trains().all()) info(s, t.describe());
            }
            case "spawn" -> {
                TrainType type = plugin.trainTypes().get(a.length > 1 ? a[1] : "classic");
                if (type == null) { err(s, "Unbekannter Zugtyp. /train types"); return; }
                if (a.length > 2 && plugin.network().findCoaster(a[2]) != null) {
                    // /train spawn <typ> <achterbahn>: in die Station der Achterbahn
                    Coaster c = plugin.network().findCoaster(a[2]);
                    TrackNode st = null;
                    for (TrackNode n : c.nodes()) {
                        for (String[] l : n.signs()) {
                            String t = l[1].toLowerCase(Locale.ROOT);
                            if (t.startsWith("coaster") || t.startsWith("station") || t.startsWith("parkbahn")) { st = n; break; }
                        }
                        if (st != null) break;
                    }
                    if (st == null && !c.nodes().isEmpty()) st = c.nodes().get(0);
                    Train t = st == null ? null : plugin.trains().spawnAt(type, st, st.direction(), c.name());
                    if (t == null) err(s, "Konnte keinen Zug spawnen."); else ok(s, "Zug " + t.name() + " in " + c.name() + " gespawnt.");
                    return;
                }
                if (!(s instanceof Player p)) { err(s, "Konsole: /train spawn <typ> <achterbahn>"); return; }
                TrackNode n = plugin.network().nearestNode(p.getWorld(), MathUtil.of(p.getLocation()), 16);
                if (n == null) { err(s, "Kein Node in der Nähe (16 Blöcke)."); return; }
                org.bukkit.util.Vector look = p.getLocation().getDirection();
                Train t = plugin.trains().spawnAt(type, n, new Vector3d(look.getX(), look.getY(), look.getZ()), null);
                if (t == null) { err(s, "Der Node hat keine Strecke."); return; }
                if (a.length > 2) t.setController(new Controllers.TargetSpeed(t, MathUtil.parseSpeed(a[2], 0.3), 3, false, null));
                t.setLapbars(true);
                ok(s, "Zug " + t.name() + " gespawnt.");
            }
            case "destroy" -> {
                String w = a.length > 1 ? a[1] : "nearest";
                List<Train> list = new ArrayList<>();
                if (w.equalsIgnoreCase("all")) list.addAll(plugin.trains().all());
                else if (w.equalsIgnoreCase("nearest")) { Train t = target(s); if (t != null) list.add(t); }
                else list.addAll(plugin.trains().matching(w));
                list.forEach(plugin.trains()::destroy);
                ok(s, list.size() + " Zug/Züge entfernt.");
            }
            default -> {
                Train t = target(s);
                if (sub.equals("help") || t == null) { trainHelp(s, t == null && !sub.equals("help")); return; }
                switch (sub) {
                    case "info" -> {
                        info(s, t.describe());
                        info(s, "Eigenschaften: gravity=" + t.props().gravity + " friction=" + t.props().friction + " maxspeed=" + MathUtil.fmt(t.props().maxSpeed)
                                + " tags=" + t.props().tags + " ziel=" + t.props().destination + " bügel=" + (t.lapbarsOpen() ? "offen" : "zu"));
                    }
                    case "property", "prop" -> {
                        if (a.length < 3) { info(s, "Eigenschaften: " + String.join(", ", TrainProperties.KEYS)); return; }
                        String e = t.props().set(a[1], String.join(" ", Arrays.copyOfRange(a, 2, a.length)));
                        if (e != null) err(s, e); else ok(s, "Gesetzt.");
                    }
                    case "launch" -> {
                        double v = MathUtil.parseSpeed(a.length > 1 ? a[1] : "0.5", 0.5);
                        double d = a.length > 2 ? Double.parseDouble(a[2]) : 5;
                        t.markDeparted();
                        t.setController(new Controllers.TargetSpeed(t, v, d, false, null));
                        ok(s, "Launch auf " + MathUtil.fmt(v) + " b/t.");
                    }
                    case "stop" -> { t.setController(new Controllers.TargetSpeed(t, 0, 2, false, null)); ok(s, "Zug hält an."); }
                    case "lapbar", "buegel", "animate" -> {
                        boolean open = a.length > 1 && (a[1].equalsIgnoreCase("auf") || a[1].equalsIgnoreCase("open"));
                        t.setLapbars(open);
                        ok(s, "Bügel " + (open ? "auf" : "zu") + ".");
                    }
                    case "eject" -> { t.ejectAll(); ok(s, "Alle ausgestiegen."); }
                    case "enter" -> { if (s instanceof Player p) { boolean o = t.lapbarsOpen(); t.setLapbars(true); t.enterNearby(6); t.setLapbars(o); } }
                    case "name", "rename" -> { if (a.length > 1) { t.setName(a[1]); ok(s, "Umbenannt."); } }
                    case "dest", "destination" -> { t.props().destination = a.length > 1 ? String.join(" ", Arrays.copyOfRange(a, 1, a.length)) : null; ok(s, "Ziel gesetzt."); }
                    default -> trainHelp(s, false);
                }
            }
        }
    }

    private void trainHelp(CommandSender s, boolean noTrain) {
        if (noTrain) err(s, "Kein Zug in der Nähe – steig ein oder stell dich daneben.");
        s.sendMessage(Component.text("/train – Zug-Befehle", NamedTextColor.GOLD));
        for (String x : new String[]{"types | list", "spawn <typ> [speed]", "destroy [nearest|all|name*]", "info", "property <eigenschaft> <wert>",
                "launch <speed> [strecke] | stop", "lapbar <auf|zu>", "eject | enter", "name <neu> | dest <ziel>"}) info(s, " /train " + x);
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        String c = cmd.getName().toLowerCase(Locale.ROOT);
        List<String> out;
        if (c.equals("tcc")) out = tabTrack(a);
        else if (c.equals("train")) out = tabTrain(a);
        else {
            if (a.length == 1) out = List.of("help", "ride", "track", "train", "signs", "pack", "status", "save", "reload");
            else if (a[0].equalsIgnoreCase("ride")) {
                if (a.length == 2) out = List.of("build", "remove", "list");
                else if (a.length == 3) out = a[1].equalsIgnoreCase("remove") ? plugin.network().allCoasters().stream().map(Coaster::name).toList() : new ArrayList<>(RideLibrary.RIDES.keySet());
                else out = List.of("szenerie", "1", "2", "3");
            } else if (a[0].equalsIgnoreCase("track") || a[0].equalsIgnoreCase("tcc")) out = tabTrack(Arrays.copyOfRange(a, 1, a.length));
            else if (a[0].equalsIgnoreCase("train")) out = tabTrain(Arrays.copyOfRange(a, 1, a.length));
            else if (a[0].equalsIgnoreCase("signs")) out = List.of("traincarts", "advanced");
            else out = List.of();
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
        return out.stream().filter(x -> x.toLowerCase(Locale.ROOT).startsWith(last)).collect(Collectors.toList());
    }

    private List<String> tabTrack(String[] a) {
        if (a.length <= 1) return List.of("give", "mode", "undo", "redo", "copy", "cut", "paste", "delete", "select", "list", "info", "lock", "unlock",
                "save", "reload", "export", "import", "posx", "posy", "posz", "orientation", "rail", "animation", "sign", "destination", "switch", "style", "render", "deletecoaster");
        return switch (a[0].toLowerCase(Locale.ROOT)) {
            case "mode" -> Arrays.stream(EditorManager.Mode.values()).map(m -> m.name().toLowerCase(Locale.ROOT)).toList();
            case "select" -> List.of("all", "clear");
            case "export" -> List.of("nl2");
            case "posx", "posy", "posz" -> List.of("add", "align", "average");
            case "orientation" -> List.of("up", "down", "north", "east", "south", "west", "roll", "reset");
            case "rail" -> List.of("up", "down", "north", "east", "south", "west", "reset");
            case "animation" -> a.length == 2 ? List.of("select", "play", "add", "remove", "clear") : List.of();
            case "sign" -> a.length == 2 ? List.of("add", "list", "remove", "clear") : plugin.signs().uniqueActions().stream().map(SignAction::name).toList();
            case "style" -> a.length == 2 ? List.of("visible", "rail", "spine", "tie", "gauge", "ties") : List.of("true", "false", "LIGHT_GRAY_CONCRETE", "LIME_TERRACOTTA");
            case "render" -> List.of("on", "off", "rebuild", "purge");
            case "deletecoaster" -> plugin.network().allCoasters().stream().map(Coaster::name).toList();
            default -> List.of();
        };
    }

    private List<String> tabTrain(String[] a) {
        if (a.length <= 1) return List.of("types", "list", "spawn", "destroy", "info", "property", "launch", "stop", "lapbar", "eject", "enter", "name", "dest");
        return switch (a[0].toLowerCase(Locale.ROOT)) {
            case "spawn" -> new ArrayList<>(plugin.trainTypes().ids());
            case "destroy" -> List.of("nearest", "all");
            case "property" -> a.length == 2 ? Arrays.asList(TrainProperties.KEYS) : List.of("true", "false");
            case "lapbar" -> List.of("auf", "zu");
            default -> List.of();
        };
    }
}
