package de.themepark.coasters.sign;

import de.themepark.coasters.track.TrackConnection;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.track.TrackPosition;
import de.themepark.coasters.train.Car;
import de.themepark.coasters.train.Controllers;
import de.themepark.coasters.train.Train;
import de.themepark.coasters.train.TrainType;
import de.themepark.coasters.util.MathUtil;
import net.kyori.adventure.key.Key;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.joml.Vector3d;

import java.util.*;

/** The classic TrainCarts sign set, re-implemented for coaster track. */
public final class TrainCartsActions {
    private TrainCartsActions() {}

    public static List<SignAction> all() {
        return List.of(new Station(), new Launch(), new Destination(), new Destroy(), new Eject(), new Enter(), new Effect(),
                new SoundSign(), new Announce(), new Animate(), new Property(), new Blocker(), new Waiter(), new Mutex(),
                new Spawn(), new Switcher(), new Skip(), new Reverse(), new Teleport(), new Detector());
    }

    static String stationName(SignContext c) {
        if (c.node != null && c.node.destination() != null) return c.node.destination();
        if (c.node != null) return c.node.coaster().name();
        return "Station";
    }

    // ------------------------------------------------------------------ station

    static final class Station implements SignAction, SignManager.BlockBoundary {
        public String name() { return "station"; }
        public String description() { return "Hält den Zug mittig an, öffnet die Bügel, wartet und schickt ihn wieder los."; }
        public String usage() { return "station | <wartezeit, z.B. 10s> | <abfahrt-speed> [strecke]"; }
        public String sectionId(SignContext c) { return "node:" + c.node.id(); }
        public StopRequest stop(SignContext c) {
            int wait = MathUtil.parseTicks(c.sign.word(2, 0, "10s"), 200);
            double speed = MathUtil.parseSpeed(c.sign.word(3, 0, "0.3"), 0.3);
            double dist = MathUtil.parseDouble(c.sign.word(3, 1, "4"), 4);
            Train t = c.train;
            return new StopRequest(Helper.centerOffset(t), () -> {
                SignManager.setLevers(c.sign.block, true);
                t.setController(new Controllers.Station(Controllers.Station.Kind.STATION, stationName(c), wait, false, speed, dist, null) {
                    @Override public void cancel(Train tr) { super.cancel(tr); SignManager.setLevers(c.sign.block, false); }
                });
            });
        }
    }

    // ------------------------------------------------------------------ launcher

    static final class Launch implements SignAction {
        public String name() { return "launch"; }
        public List<String> aliases() { return List.of("launcher", "brake"); }
        public String description() { return "Beschleunigt oder bremst den Zug über eine Strecke auf eine Geschwindigkeit."; }
        public String usage() { return "launch | <strecke oder zeit, z.B. 10 oder 2s> | <speed, z.B. 1.2 oder 90km/h>"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) { launch(c); }
        public void redstone(SignContext c, boolean powered) { if (powered && c.train != null) launch(c); }
        private void launch(SignContext c) {
            Train t = c.train;
            double target = MathUtil.parseSpeed(c.sign.word(3, 0, "0.5"), 0.5);
            String d = c.sign.word(2, 0, "5");
            double dist;
            if (d.endsWith("s") || d.endsWith("t")) {
                int ticks = Math.max(1, MathUtil.parseTicks(d, 40));
                dist = (Math.abs(t.speed()) + Math.abs(target)) / 2 * ticks;
            } else dist = MathUtil.parseDouble(d, 5);
            if (target > t.speed() + 0.05) t.playSound(Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1f, 0.7f);
            t.setController(new Controllers.TargetSpeed(t, target, dist, false, null));
        }
    }

    // ------------------------------------------------------------------ destination

    static final class Destination implements SignAction {
        public String name() { return "destination"; }
        public List<String> aliases() { return List.of("dest"); }
        public String description() { return "Markiert ein Ziel für die Wegfindung und setzt das nächste Ziel des Zuges."; }
        public String usage() { return "destination | <name dieses ziels> | <nächstes ziel>"; }
        public void execute(SignContext c) {
            String here = c.sign.line(2).trim();
            if (!here.isEmpty() && c.node.destination() == null) { c.node.setDestination(here); c.node.coaster().markDirty(); }
            String next = c.sign.line(3).trim();
            if (!next.isEmpty()) c.train.props().destination = next;
        }
    }

    // ------------------------------------------------------------------ destroy / eject / enter

    static final class Destroy implements SignAction {
        public String name() { return "destroy"; }
        public String description() { return "Entfernt den Zug (Fahrgäste steigen aus)."; }
        public String usage() { return "destroy"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) { Bukkit.getScheduler().runTask(c.plugin, () -> c.plugin.trains().destroy(c.train)); }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    static final class Eject implements SignAction {
        public String name() { return "eject"; }
        public String description() { return "Lässt alle Fahrgäste aussteigen."; }
        public String usage() { return "eject"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) { c.train.ejectAll(); }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    static final class Enter implements SignAction {
        public String name() { return "enter"; }
        public String description() { return "Spieler in der Nähe steigen automatisch ein."; }
        public String usage() { return "enter | <radius>"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) {
            boolean open = c.train.lapbarsOpen();
            c.train.setLapbars(true);
            c.train.enterNearby(MathUtil.parseDouble(c.sign.word(2, 0, "3"), 3));
            c.train.setLapbars(open);
        }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    // ------------------------------------------------------------------ effects

    static final class Effect implements SignAction {
        public String name() { return "effect"; }
        public List<String> aliases() { return List.of("particle"); }
        public String description() { return "Partikel-Effekt am Zug oder Wagen."; }
        public String usage() { return "effect | <partikel, z.B. CLOUD> | <anzahl> [speed]"; }
        public String validate(SignData d) {
            try { Particle.valueOf(d.line(2).trim().toUpperCase(Locale.ROOT)); return null; } catch (Exception e) { return "Unbekannter Partikel: " + d.line(2); }
        }
        public void execute(SignContext c) {
            Particle p;
            try { p = Particle.valueOf(c.sign.line(2).trim().toUpperCase(Locale.ROOT)); } catch (Exception e) { return; }
            if (p.getDataType() != Void.class) return;
            int count = (int) MathUtil.parseDouble(c.sign.word(3, 0, "20"), 20);
            double sp = MathUtil.parseDouble(c.sign.word(3, 1, "0.05"), 0.05);
            Location l = c.where();
            if (l != null) l.getWorld().spawnParticle(p, l.add(0, 1, 0), count, 1.2, 0.6, 1.2, sp);
        }
    }

    static final class SoundSign implements SignAction {
        public String name() { return "sound"; }
        public String description() { return "Spielt einen Sound am Zug (oder nur für Fahrgäste: 'sound riders')."; }
        public String usage() { return "sound [riders] | <sound, z.B. entity.firework_rocket.launch> | <lautstärke> <tonhöhe>"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) { play(c, c.sign.line(2).trim(), c.sign.typeArg(0, "").equalsIgnoreCase("riders")); }
        public void redstone(SignContext c, boolean p) { if (p) execute(c); }
        static void play(SignContext c, String key, boolean ridersOnly) {
            if (key.isEmpty()) return;
            float vol = (float) MathUtil.parseDouble(c.sign.word(3, 0, "1"), 1);
            float pitch = (float) MathUtil.parseDouble(c.sign.word(3, 1, "1"), 1);
            String k = key.toLowerCase(Locale.ROOT).replace('_', '.');
            if (!k.contains(":")) k = "minecraft:" + k;
            net.kyori.adventure.sound.Sound s;
            try { s = net.kyori.adventure.sound.Sound.sound(Key.key(k), net.kyori.adventure.sound.Sound.Source.AMBIENT, vol, pitch); }
            catch (Exception e) { return; }
            if (ridersOnly) { for (Player p : c.riders()) p.playSound(s, net.kyori.adventure.sound.Sound.Emitter.self()); return; }
            Location l = c.where();
            if (l != null) l.getWorld().playSound(s, l.getX(), l.getY(), l.getZ());
        }
    }

    static final class Announce implements SignAction {
        public String name() { return "announce"; }
        public List<String> aliases() { return List.of("message", "msg"); }
        public String description() { return "Schickt den Fahrgästen eine Nachricht (Farbcodes mit &)."; }
        public String usage() { return "announce | <text> | <text>"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) { c.tellRiders((c.sign.line(2) + " " + c.sign.line(3)).trim()); }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    static final class Animate implements SignAction {
        public String name() { return "animate"; }
        public List<String> aliases() { return List.of("lapbar", "buegel", "bügel"); }
        public String description() { return "Spielt eine Zug-Animation: auf/open (Bügel öffnen), zu/close (Bügel schließen)."; }
        public String usage() { return "animate | <auf|zu|buegel_open|buegel_close>"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) {
            String a = c.sign.line(2).trim().toLowerCase(Locale.ROOT);
            if (a.isEmpty()) a = c.sign.typeArg(0, "");
            switch (a) {
                case "auf", "open", "buegel_open", "öffnen", "oeffnen" -> c.train.setLapbars(true);
                case "zu", "close", "buegel_close", "schließen", "schliessen" -> c.train.setLapbars(false);
                default -> { }
            }
        }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    static final class Property implements SignAction {
        public String name() { return "property"; }
        public List<String> aliases() { return List.of("prop", "set"); }
        public String description() { return "Setzt eine Zug-Eigenschaft (gravity, friction, slowdown, maxspeed, addtag, destination, ...)."; }
        public String usage() { return "property | <eigenschaft> | <wert>"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) {
            String err = c.train.props().set(c.sign.line(2).trim(), c.sign.line(3).trim());
            if (err != null) c.plugin.getLogger().fine(err);
        }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    // ------------------------------------------------------------------ waiting

    static final class Blocker implements SignAction {
        public String name() { return "blocker"; }
        public String description() { return "Hält Züge an, solange das Schild Strom hat."; }
        public String usage() { return "blocker"; }
        public StopRequest stop(SignContext c) {
            Train t = c.train;
            SignManager sm = c.plugin.signs();
            return new StopRequest(0, () -> t.setController(new Controllers.WaitUntil(() -> !sm.powered(c.sign), "Blockiert",
                    () -> t.setController(new Controllers.TargetSpeed(t, Math.max(0.15, t.lastCruiseSpeed()), 3, false, null)))));
        }
    }

    static final class Waiter implements SignAction {
        public String name() { return "waiter"; }
        public List<String> aliases() { return List.of("wait-train"); }
        public String description() { return "Wartet, bis die Strecke vor dem Zug frei ist."; }
        public String usage() { return "waiter | <abstand in blöcken>"; }
        public StopRequest stop(SignContext c) {
            double dist = MathUtil.parseDouble(c.sign.word(2, 0, "30"), 30);
            Train t = c.train;
            if (clear(c, t, dist)) return null;
            return new StopRequest(0, () -> t.setController(new Controllers.WaitUntil(() -> clear(c, t, dist), "Wartet auf freie Strecke",
                    () -> t.setController(new Controllers.TargetSpeed(t, Math.max(0.15, t.lastCruiseSpeed()), 3, false, null)))));
        }
        static boolean clear(SignContext c, Train t, double dist) {
            Vector3d p = c.node.pos();
            for (Train o : c.plugin.trains().all()) {
                if (o == t || o.world() != t.world()) continue;
                for (Car car : o.cars()) if (car.origin().distance(p) < dist) return false;
            }
            return true;
        }
    }

    static final class Mutex implements SignAction {
        public String name() { return "mutex"; }
        public List<String> aliases() { return List.of("smartmutex"); }
        public String description() { return "Lässt nur einen Zug gleichzeitig in eine Zone (z.B. Kreuzungen)."; }
        public String usage() { return "mutex | <zonenname> | <zonenlänge>"; }
        public StopRequest stop(SignContext c) {
            String zone = zone(c);
            Train t = c.train;
            if (c.plugin.signs().mutexFree(zone, t)) return null;
            return new StopRequest(0, () -> t.setController(new Controllers.WaitUntil(() -> c.plugin.signs().mutexFree(zone, t), "Wartet auf Zone " + zone,
                    () -> t.setController(new Controllers.TargetSpeed(t, Math.max(0.15, t.lastCruiseSpeed()), 3, false, null)))));
        }
        public void execute(SignContext c) {
            c.plugin.signs().lockMutex(zone(c), c.train, MathUtil.parseDouble(c.sign.word(3, 0, "20"), 20));
        }
        static String zone(SignContext c) {
            String z = c.sign.line(2).trim();
            return z.isEmpty() ? "node:" + c.node.id() : z.toLowerCase(Locale.ROOT);
        }
    }

    // ------------------------------------------------------------------ spawn / switch / misc

    static final class Spawn implements SignAction {
        public String name() { return "spawn"; }
        public String description() { return "Spawnt einen Zug am Node, wenn das Schild Strom bekommt."; }
        public String usage() { return "spawn | <zugtyp, z.B. kaernan> | <start-speed>"; }
        public String validate(SignData d) { return null; }
        public void redstone(SignContext c, boolean powered) {
            if (!powered || c.node == null) return;
            TrainType type = c.plugin.trainTypes().get(c.sign.line(2).trim());
            if (type == null) type = c.plugin.trainTypes().get("classic");
            Vector3d facing = c.sign.facing != null ? new Vector3d(c.sign.facing.getModX(), 0, c.sign.facing.getModZ()) : c.node.direction();
            Train t = c.plugin.trains().spawnAt(type, c.node, facing, null);
            if (t == null) return;
            double v = MathUtil.parseSpeed(c.sign.word(3, 0, "0"), 0);
            if (v != 0) t.setController(new Controllers.TargetSpeed(t, v, 2, false, null));
        }
    }

    static final class Switcher implements SignAction {
        public String name() { return "switcher"; }
        public List<String> aliases() { return List.of("switch", "tag", "random"); }
        public String description() { return "Stellt die nächste Weiche vor dem Zug nach Bedingung (Tag, Ziel, Zufall)."; }
        public String usage() { return "switcher | <bedingung: tag, dest:ziel, random, 30%, *> | <left|right|straight|index>"; }
        public void execute(SignContext c) {
            boolean ok = condition(c.sign.line(2).trim().isEmpty() ? (c.sign.type.equals("random") ? "random" : "*") : c.sign.line(2).trim(), c.train);
            SignManager.setLevers(c.sign.block, ok);
            // find the next junction ahead
            Train t = c.train;
            TrackPosition head = t.head();
            TrackPosition.forEachNodeAhead(c.plugin.network(), head, 40, null, null, (node, dist, via) -> {
                if (node.connections().size() < 3) return true;
                if (!ok) { node.setSwitchedTo(-1); return false; }
                TrackConnection target = pick(node, via, c.sign.line(3).trim().toLowerCase(Locale.ROOT), head.dir());
                node.setSwitchedTo(target == null ? -1 : node.connections().indexOf(target));
                return false;
            });
        }
        static boolean condition(String cond, Train t) {
            String c = cond.toLowerCase(Locale.ROOT);
            if (c.equals("*")) return true;
            if (c.equals("random")) return Math.random() < 0.5;
            if (c.endsWith("%")) return Math.random() * 100 < MathUtil.parseDouble(c.substring(0, c.length() - 1), 50);
            if (c.startsWith("dest:")) return c.substring(5).equalsIgnoreCase(t.props().destination);
            if (c.startsWith("!")) return !t.props().hasTag(c.substring(1));
            return t.props().hasTag(c);
        }
        static TrackConnection pick(TrackNode node, TrackConnection via, String how, Vector3d travel) {
            List<TrackConnection> cand = new ArrayList<>(node.connections());
            cand.remove(via);
            if (cand.isEmpty()) return null;
            try {
                int idx = Integer.parseInt(how);
                return idx >= 0 && idx < node.connections().size() ? node.connections().get(idx) : null;
            } catch (NumberFormatException ignored) { }
            TrackConnection best = null;
            double bestScore = -1e9;
            Vector3d up = node.up();
            for (TrackConnection c : cand) {
                Vector3d t = node.tangentTowards(c.other(node));
                double side = new Vector3d(travel).cross(up).dot(t); // > 0 = right
                double score = switch (how) {
                    case "left", "links", "l" -> -side;
                    case "right", "rechts", "r" -> side;
                    default -> t.dot(travel);
                };
                if (score > bestScore) { bestScore = score; best = c; }
            }
            return best;
        }
    }

    static final class Skip implements SignAction {
        public String name() { return "skip"; }
        public String description() { return "Überspringt die nächsten N Schilder."; }
        public String usage() { return "skip | <anzahl>"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) { c.train.setSkipSigns((int) MathUtil.parseDouble(c.sign.word(2, 0, "1"), 1)); }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    static final class Reverse implements SignAction {
        public String name() { return "reverse"; }
        public List<String> aliases() { return List.of("flip"); }
        public String description() { return "Kehrt die Fahrtrichtung um (Shuttle-Coaster)."; }
        public String usage() { return "reverse"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) { c.train.setSpeed(-c.train.speed()); }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    static final class Teleport implements SignAction {
        public String name() { return "teleport"; }
        public String description() { return "Teleportiert den Zug samt Fahrgästen zu einer Strecke an x y z."; }
        public String usage() { return "teleport | <x y z> | [welt]"; }
        public void execute(SignContext c) {
            String[] w = c.sign.words(2);
            if (w.length < 3) return;
            World world = c.sign.line(3).isBlank() ? c.train.world() : Bukkit.getWorld(c.sign.line(3).trim());
            if (world == null) return;
            Vector3d target = new Vector3d(MathUtil.parseDouble(w[0], 0), MathUtil.parseDouble(w[1], 0), MathUtil.parseDouble(w[2], 0));
            Train old = c.train;
            Bukkit.getScheduler().runTask(c.plugin, () -> {
                TrackPosition p = c.plugin.network().nearestPosition(world, target, 12);
                if (p == null) return;
                List<Player> riders = old.riders();
                double speed = old.speed();
                c.plugin.trains().destroy(old);
                Train t = c.plugin.trains().spawn(old.type(), p, old.name());
                t.setLapbars(true);
                int i = 0;
                outer:
                for (Car car : t.cars()) for (int s = 0; s < old.type().seats.size(); s++) {
                    if (i >= riders.size()) break outer;
                    Player pl = riders.get(i++);
                    pl.teleport(car.seatLocation(s));
                    t.enter(pl, car.index(), s);
                }
                t.setLapbars(false);
                t.setSpeed(speed);
            });
        }
    }

    static final class Detector implements SignAction {
        public String name() { return "detector"; }
        public String description() { return "Schaltet einen Hebel am Schild für eine Zeit ein, wenn ein Zug vorbeifährt."; }
        public String usage() { return "detector | <dauer, z.B. 2s>"; }
        public void execute(SignContext c) {
            if (c.sign.block == null) return;
            SignManager.setLevers(c.sign.block, true);
            int ticks = MathUtil.parseTicks(c.sign.word(2, 0, "2s"), 40);
            Bukkit.getScheduler().runTaskLater(c.plugin, () -> SignManager.setLevers(c.sign.block, false), ticks);
        }
    }

    @SuppressWarnings("unused") private static BlockFace none() { return BlockFace.SELF; }
}
