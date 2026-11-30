package de.themepark.coasters.sign;

import de.themepark.coasters.train.Controllers;
import de.themepark.coasters.train.Train;
import de.themepark.coasters.util.MathUtil;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * AdvancedSigns re-made (no direction line needed, the train knows where it goes) plus many extra ride signs.
 */
public final class AdvancedActions {
    private AdvancedActions() {}

    public static List<SignAction> all() {
        return List.of(new HoldAndRelease(), new EnableSlowdown(), new BrakeAndSlow(), new Freefall(), new Parkbahn(), new CoasterStation(),
                new Lift(), new Rollback(), new BlockSection(), new Trim(), new Wait(), new Splash(), new Photo(), new TitleSign(),
                new Music(), new Countdown(), new Gate(), new CommandSign(), new SpeedLimit(), new Unload());
    }

    /** Unload platform before the boarding station (Kärnan: Ausstieg, then Einstieg). */
    static final class Unload extends Adv implements SignManager.BlockBoundary {
        public String name() { return "unload"; }
        public List<String> aliases() { return List.of("ausstieg"); }
        public String description() { return "Ausstieg: Zug hält, Bügel öffnen, alle steigen aus, Bügel zu, weiter zum Einstieg."; }
        public String usage() { return "unload | <wartezeit s> | <weiterfahr-speed>"; }
        public String sectionId(SignContext c) { return "node:" + c.node.id(); }
        public StopRequest stop(SignContext c) {
            Train t = c.train;
            int wait = MathUtil.parseTicks(c.sign.word(2, 0, "8"), 160);
            double v = MathUtil.parseSpeed(c.sign.word(3, 0, "0.2"), 0.2);
            return new StopRequest(SignAction.Helper.centerOffset(t), () -> {
                t.props().gravity = true;
                t.props().friction = true;
                t.setController(new Controllers.Station(Controllers.Station.Kind.UNLOAD, "Ausstieg", wait, false, v, 2, null));
            });
        }
    }

    abstract static class Adv implements SignAction {
        public String category() { return "Advanced"; }
    }

    // ------------------------------------------------------------------ AdvancedSigns originals (improved)

    /** Holds the train (e.g. at the edge of a dive drop) and then lets gravity take over. */
    static final class HoldAndRelease extends Adv {
        public String name() { return "holdandrelease"; }
        public List<String> aliases() { return List.of("holdingbrake", "hold"); }
        public String description() { return "Hält den Zug an (z.B. vor dem Drop) und lässt ihn nach der Zeit per Schwerkraft los."; }
        public String usage() { return "holdandrelease | <sekunden> | [versatz in blöcken]"; }
        public StopRequest stop(SignContext c) {
            int ticks = MathUtil.parseTicks(c.sign.word(2, 0, "4"), 80);
            double offset = MathUtil.parseDouble(c.sign.word(3, 0, "0"), 0);
            Train t = c.train;
            return new StopRequest(offset, () -> {
                t.playSound(Sound.BLOCK_PISTON_EXTEND, 0.8f, 0.6f);
                t.riders().forEach(p -> p.sendActionBar(Component.text("...", NamedTextColor.DARK_RED)));
                t.setController(new Controllers.Hold(ticks, "Haltebremse", () -> {
                    t.playSound(Sound.BLOCK_PISTON_CONTRACT, 1f, 0.5f);
                    t.props().gravity = true;
                    t.props().friction = true;
                    t.markDeparted();
                    t.setSpeed(0.03);
                }));
            });
        }
    }

    static final class EnableSlowdown extends Adv {
        public String name() { return "enableslowdown"; }
        public String description() { return "Schaltet Schwerkraft und Reibung wieder ein; optional Höchstgeschwindigkeit."; }
        public String usage() { return "enableslowdown | <max-speed>"; }
        public void execute(SignContext c) {
            Train t = c.train;
            t.props().gravity = true;
            t.props().friction = true;
            String m = c.sign.word(2, 0, "");
            if (!m.isEmpty()) t.props().maxSpeed = MathUtil.parseSpeed(m, t.props().maxSpeed);
            if (t.controller() instanceof Controllers.TargetSpeed || t.controller() instanceof Controllers.Lift) t.setController(null);
        }
    }

    static final class BrakeAndSlow extends Adv {
        public String name() { return "brakeandslow"; }
        public List<String> aliases() { return List.of("brakeandnoslowdown"); }
        public String description() { return "Bremst über eine Strecke auf eine Endgeschwindigkeit, danach ohne Schwerkraft/Reibung weiter."; }
        public String usage() { return "brakeandslow | <strecke>,<endspeed>"; }
        public void execute(SignContext c) {
            Train t = c.train;
            double dist = MathUtil.parseDouble(c.sign.word(2, 0, "20"), 20);
            double end = MathUtil.parseSpeed(c.sign.word(2, 1, "0.1"), 0.1);
            t.playSound(Sound.BLOCK_FIRE_EXTINGUISH, 0.6f, 0.6f);
            t.setController(new Controllers.TargetSpeed(t, end, dist, true, null));
            t.props().gravity = false;
            t.props().friction = false;
        }
    }

    static final class Freefall extends Adv {
        public String name() { return "freefall"; }
        public List<String> aliases() { return List.of("droptower", "freifall"); }
        public String description() { return "Freifallturm: oben halten, frei fallen, unten auf Endgeschwindigkeit bremsen."; }
        public String usage() { return "freefall | <maxspeed> <bremsend-speed> <haltezeit s> | <fallstrecke> <bremsstrecke>"; }
        public StopRequest stop(SignContext c) {
            Train t = c.train;
            double max = MathUtil.parseSpeed(c.sign.word(2, 0, "1.6"), 1.6);
            double end = MathUtil.parseSpeed(c.sign.word(2, 1, "0.1"), 0.1);
            int hang = MathUtil.parseTicks(c.sign.word(2, 2, "4"), 80);
            double fall = MathUtil.parseDouble(c.sign.word(3, 0, "40"), 40);
            double brake = MathUtil.parseDouble(c.sign.word(3, 1, "10"), 10);
            return new StopRequest(0, () -> t.setController(new Controllers.Freefall(max, end, hang, fall, brake)));
        }
    }

    static final class Parkbahn extends Adv {
        public String name() { return "parkbahn"; }
        public List<String> aliases() { return List.of("parktrain", "parkstation"); }
        public String description() { return "Parkbahn-Station: anhalten, Bügel/Türen auf, Ein- und Ausstieg, Bügel zu, weiterfahren."; }
        public String usage() { return "parkbahn | <wartezeit s> | [weiterfahr-speed]"; }
        public StopRequest stop(SignContext c) {
            Train t = c.train;
            int wait = MathUtil.parseTicks(c.sign.word(2, 0, "15"), 300);
            double v = MathUtil.parseSpeed(c.sign.word(3, 0, "0"), 0);
            return new StopRequest(SignAction.Helper.centerOffset(t), () -> {
                t.props().gravity = false;
                t.props().friction = false;
                t.setController(new Controllers.Station(Controllers.Station.Kind.PARK, TrainCartsActions.stationName(c), wait, false, v, 3, null));
            });
        }
    }

    /** AdvancedSigns "coaster" station: timer starts when somebody boards, lap bars, redstone block, boss bar. */
    static final class CoasterStation extends Adv implements SignManager.BlockBoundary {
        public String name() { return "coaster"; }
        public List<String> aliases() { return List.of("coasterstation", "ridestation"); }
        public String description() { return "Achterbahn-Station mit Countdown, Bügeln, Redstone-Block (z.B. für Tore) und Abfahrt."; }
        public String usage() { return "coaster [auto] [speed] | <x y z redstone-block oder -> | <wartezeit s>"; }
        public String sectionId(SignContext c) { return "node:" + c.node.id(); }
        public StopRequest stop(SignContext c) {
            Train t = c.train;
            int wait = MathUtil.parseTicks(c.sign.word(3, 0, "15"), 300);
            boolean auto = false;
            double speed = 0.35;
            for (String a : c.sign.typeArgs) {
                if (a.equalsIgnoreCase("auto")) auto = true; else speed = MathUtil.parseSpeed(a, speed);
            }
            Block rb = null;
            String[] w = c.sign.words(2);
            if (w.length >= 3) {
                try { rb = c.world().getBlockAt(Integer.parseInt(w[0]), Integer.parseInt(w[1]), Integer.parseInt(w[2])); } catch (NumberFormatException ignored) {}
            }
            final Block redstone = rb;
            final boolean timerOnEnter = !auto;
            final double launch = speed;
            return new StopRequest(SignAction.Helper.centerOffset(t), () -> {
                t.props().gravity = true;
                t.props().friction = true;
                t.setController(new Controllers.Station(Controllers.Station.Kind.COASTER, TrainCartsActions.stationName(c), wait, timerOnEnter, launch, 6, redstone));
            });
        }
    }

    // ------------------------------------------------------------------ new ride signs

    static final class Lift extends Adv {
        public String name() { return "lift"; }
        public List<String> aliases() { return List.of("chainlift", "kettenlift", "verticallift"); }
        public String description() { return "Kettenlift: fährt mit konstanter Geschwindigkeit bis zum Schild 'lift | end'."; }
        public String usage() { return "lift | <speed, z.B. 0.25 oder 18km/h> oder 'end'"; }
        public void execute(SignContext c) {
            String a = c.sign.line(2).trim().toLowerCase(Locale.ROOT);
            Train t = c.train;
            if (a.equals("end") || a.equals("ende") || a.equals("stop") || a.equals("0")) {
                if (t.controller() instanceof Controllers.Lift) t.setController(null);
                return;
            }
            if (t.speed() < 0) return; // rolling back through the lift entry
            t.setController(new Controllers.Lift(MathUtil.parseSpeed(a, 0.25)));
        }
    }

    /** Backward free fall inside a vertical lift (Schwur des Kärnan). */
    static final class Rollback extends Adv {
        public String name() { return "rollback"; }
        public List<String> aliases() { return List.of("backwardfall", "rueckwaertsfall"); }
        public String description() { return "Rückwärts-Freifall im Lift: Lift lässt los, Zug fällt zurück, wird gefangen und weiter hochgezogen."; }
        public String usage() { return "rollback | <fallstrecke> | <pause s>"; }
        public void execute(SignContext c) {
            Train t = c.train;
            if (t.speed() <= 0 || !t.once("rollback:" + c.node.id())) return;
            double lift = t.controller() instanceof Controllers.Lift l ? Math.max(0.1, t.speed()) : 0.25;
            double dist = MathUtil.parseDouble(c.sign.word(2, 0, "10"), 10);
            int pause = MathUtil.parseTicks(c.sign.word(3, 0, "2"), 40);
            t.setController(new Controllers.Rollback(dist, pause, lift));
        }
    }

    static final class BlockSection extends Adv implements SignManager.BlockBoundary {
        public String name() { return "blocksection"; }
        public List<String> aliases() { return List.of("block", "blockbrake"); }
        public String description() { return "Blockbremse: Zug hält, solange der nächste Abschnitt belegt ist (mehrere Züge pro Bahn)."; }
        public String usage() { return "blocksection | [abschnittsname] | <freigabe-speed>"; }
        public String sectionId(SignContext c) {
            String n = c.sign.line(2).trim();
            return n.isEmpty() ? "node:" + c.node.id() : "block:" + c.node.coaster().name() + ":" + n.toLowerCase(Locale.ROOT);
        }
        public StopRequest stop(SignContext c) {
            Train t = c.train;
            String id = sectionId(c);
            SignManager sm = c.plugin.signs();
            if (sm.sectionFree(id, t)) return null;
            double v = MathUtil.parseSpeed(c.sign.word(3, 0, "0.25"), 0.25);
            return new StopRequest(0, () -> {
                t.playSound(Sound.BLOCK_FIRE_EXTINGUISH, 0.6f, 0.8f);
                t.setController(new Controllers.WaitUntil(() -> sm.sectionFree(id, t), "Blockbremse", () -> {
                    sm.occupy(id, t);
                    t.markDeparted();
                    t.setController(new Controllers.TargetSpeed(t, v, 3, false, null));
                }));
            });
        }
    }

    static final class Trim extends Adv {
        public String name() { return "trim"; }
        public List<String> aliases() { return List.of("trimbrake"); }
        public String description() { return "Trimmbremse: bremst nur, wenn der Zug schneller als erlaubt ist."; }
        public String usage() { return "trim | <max-speed> | [bremsstrecke]"; }
        public void execute(SignContext c) {
            Train t = c.train;
            double max = MathUtil.parseSpeed(c.sign.word(2, 0, "1.0"), 1.0);
            if (t.speed() <= max) return;
            t.playSound(Sound.BLOCK_FIRE_EXTINGUISH, 0.5f, 1.2f);
            t.setController(new Controllers.TargetSpeed(t, max, MathUtil.parseDouble(c.sign.word(3, 0, "4"), 4), false, null));
        }
    }

    static final class Wait extends Adv {
        public String name() { return "wait"; }
        public List<String> aliases() { return List.of("pause"); }
        public String description() { return "Hält den Zug für eine Zeit an und fährt dann mit der alten Geschwindigkeit weiter."; }
        public String usage() { return "wait | <sekunden> | [weiterfahr-speed]"; }
        public StopRequest stop(SignContext c) {
            Train t = c.train;
            int ticks = MathUtil.parseTicks(c.sign.word(2, 0, "3"), 60);
            double v = MathUtil.parseSpeed(c.sign.word(3, 0, "0"), 0);
            return new StopRequest(0, () -> {
                double resume = v > 0 ? v : Math.max(0.12, t.lastCruiseSpeed());
                t.setController(new Controllers.Hold(ticks, "Pause", () -> { t.markDeparted(); t.setController(new Controllers.TargetSpeed(t, resume, 3, false, null)); }));
            });
        }
    }

    static final class Splash extends Adv {
        public String name() { return "splash"; }
        public String description() { return "Wasser-Splash mit Partikeln und Sound (z.B. Krake)."; }
        public String usage() { return "splash | <stärke 1-5>"; }
        public void execute(SignContext c) {
            Location l = c.where();
            if (l == null) return;
            int s = (int) MathUtil.clamp(MathUtil.parseDouble(c.sign.word(2, 0, "3"), 3), 1, 5);
            World w = l.getWorld();
            w.spawnParticle(Particle.SPLASH, l, 250 * s, 2.5, 1.5, 2.5, 0.6);
            w.spawnParticle(Particle.FALLING_WATER, l.clone().add(0, 2, 0), 80 * s, 3, 2, 3, 0);
            w.spawnParticle(Particle.CLOUD, l, 25 * s, 2.5, 0.5, 2.5, 0.05);
            w.playSound(l, Sound.ENTITY_GENERIC_SPLASH, 2f, 0.6f);
            w.playSound(l, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 2f, 0.8f);
        }
    }

    static final class Photo extends Adv {
        public String name() { return "photo"; }
        public List<String> aliases() { return List.of("onridephoto", "foto"); }
        public String description() { return "Onride-Foto: Blitz, Kamera-Sound und eine Foto-Nachricht an die Fahrgäste."; }
        public String usage() { return "photo | <text, z.B. &6Krake>"; }
        public void execute(SignContext c) {
            Location l = c.where();
            if (l == null) return;
            l.getWorld().spawnParticle(Particle.END_ROD, l.clone().add(0, 1.5, 0), 60, 1.5, 1, 1.5, 0.3);
            l.getWorld().playSound(l, Sound.BLOCK_DISPENSER_DISPENSE, 1f, 2f);
            String t = c.sign.line(2).isBlank() ? c.train.type().displayName : c.sign.line(2);
            String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
            for (Player p : c.riders()) {
                p.sendMessage(SignContext.color("&e&l❖ Onride-Foto &7| &f" + t + " &7| " + time + " | Fahrgäste: " + c.riders().size()));
                p.showTitle(Title.title(Component.empty(), SignContext.color("&f&l* KLICK *"),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(300), Duration.ofMillis(300))));
            }
        }
    }

    static final class TitleSign extends Adv {
        public String name() { return "title"; }
        public String description() { return "Zeigt den Fahrgästen einen Titel und Untertitel."; }
        public String usage() { return "title | <titel> | <untertitel>"; }
        public boolean remoteCapable() { return true; }
        public void execute(SignContext c) {
            Title t = Title.title(SignContext.color(c.sign.line(2)), SignContext.color(c.sign.line(3)));
            for (Player p : c.riders()) p.showTitle(t);
        }
        public void redstone(SignContext c, boolean p) { if (p && c.train != null) execute(c); }
    }

    static final class Music extends Adv {
        public String name() { return "music"; }
        public List<String> aliases() { return List.of("onridemusic", "musik"); }
        public String description() { return "Onride-Musik: spielt einen Sound für die Fahrgäste ('stop' beendet ihn)."; }
        public String usage() { return "music | <sound oder stop> | <lautstärke>"; }
        public void execute(SignContext c) {
            String k = c.sign.line(2).trim().toLowerCase(Locale.ROOT);
            if (k.isEmpty()) return;
            if (k.equals("stop")) { for (Player p : c.riders()) p.stopSound(net.kyori.adventure.sound.SoundStop.source(net.kyori.adventure.sound.Sound.Source.RECORD)); return; }
            if (!k.contains(":")) k = "minecraft:" + k;
            float vol = (float) MathUtil.parseDouble(c.sign.word(3, 0, "1"), 1);
            try {
                var s = net.kyori.adventure.sound.Sound.sound(Key.key(k), net.kyori.adventure.sound.Sound.Source.RECORD, vol, 1f);
                for (Player p : c.riders()) p.playSound(s, net.kyori.adventure.sound.Sound.Emitter.self());
            } catch (Exception ignored) { }
        }
    }

    static final class Countdown extends Adv {
        public String name() { return "countdown"; }
        public String description() { return "Countdown für die Fahrgäste in der Actionbar (z.B. vor einem Launch)."; }
        public String usage() { return "countdown | <sekunden> | <text danach, z.B. &cLOS!>"; }
        public void execute(SignContext c) {
            int secs = (int) MathUtil.parseDouble(c.sign.word(2, 0, "3"), 3);
            Train t = c.train;
            String after = c.sign.line(3).isBlank() ? "&c&lLOS!" : c.sign.line(3);
            for (int i = 0; i <= secs; i++) {
                final int left = secs - i;
                Bukkit.getScheduler().runTaskLater(c.plugin, () -> {
                    for (Player p : t.riders()) {
                        p.showTitle(Title.title(SignContext.color(left == 0 ? after : "&e&l" + left), Component.empty(),
                                Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(100))));
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, left == 0 ? 2f : 1f);
                    }
                }, i * 20L);
            }
        }
    }

    static final class Gate extends Adv {
        public String name() { return "gate"; }
        public List<String> aliases() { return List.of("tor", "setblock"); }
        public String description() { return "Setzt einen Block (z.B. Tor auf = AIR, zu = IRON_BARS)."; }
        public String usage() { return "gate | <x y z> | <material>"; }
        public boolean remoteCapable() { return true; }
        public String validate(SignData d) { return Material.matchMaterial(d.line(3).trim()) == null ? "Unbekanntes Material: " + d.line(3) : null; }
        public void execute(SignContext c) {
            String[] w = c.sign.words(2);
            Material m = Material.matchMaterial(c.sign.line(3).trim());
            if (w.length < 3 || m == null || !m.isBlock() || c.world() == null) return;
            try { c.world().getBlockAt(Integer.parseInt(w[0]), Integer.parseInt(w[1]), Integer.parseInt(w[2])).setType(m); } catch (NumberFormatException ignored) {}
        }
        public void redstone(SignContext c, boolean p) { if (p) execute(c); }
    }

    static final class CommandSign extends Adv {
        public String name() { return "command"; }
        public List<String> aliases() { return List.of("cmd"); }
        public String description() { return "Führt einen Konsolenbefehl aus (%player% = pro Fahrgast, %train% = Zugname)."; }
        public String usage() { return "command | <befehl ...> | <... fortsetzung>"; }
        public boolean canBuild(Player p) { return p.hasPermission("themepark.sign.command"); }
        public void execute(SignContext c) {
            String cmd = (c.sign.line(2) + c.sign.line(3)).trim();
            if (cmd.startsWith("/")) cmd = cmd.substring(1);
            if (cmd.isEmpty()) return;
            String base = cmd.replace("%train%", c.train == null ? "" : c.train.name());
            if (base.contains("%player%")) {
                for (Player p : c.riders()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), base.replace("%player%", p.getName()));
            } else Bukkit.dispatchCommand(Bukkit.getConsoleSender(), base);
        }
    }

    static final class SpeedLimit extends Adv {
        public String name() { return "speedlimit"; }
        public List<String> aliases() { return List.of("maxspeed"); }
        public String description() { return "Setzt die Höchstgeschwindigkeit des Zuges."; }
        public String usage() { return "speedlimit | <speed, z.B. 1.5 oder 100km/h>"; }
        public void execute(SignContext c) { c.train.props().maxSpeed = MathUtil.parseSpeed(c.sign.word(2, 0, "4"), 4); }
    }
}
