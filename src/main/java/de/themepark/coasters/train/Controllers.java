package de.themepark.coasters.train;

import de.themepark.coasters.util.MathUtil;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.*;

/** All built-in train controllers. */
public final class Controllers {
    private Controllers() {}

    // ------------------------------------------------------------------ speed change

    /** Accelerate or brake to a target speed over a distance (launcher / brake). */
    public static final class TargetSpeed implements Controller {
        private final double target;
        private double accel;
        private final boolean keep;
        private final boolean physicsAfter;
        private final Runnable onDone;

        /**
         * @param target       speed in blocks/tick (sign = direction relative to the train)
         * @param distance     distance over which the speed is reached; &lt;= 0 means instantly
         * @param keep         keep the target speed until replaced (lift / constant speed)
         */
        public TargetSpeed(Train t, double target, double distance, boolean keep, Runnable onDone) {
            this.target = target;
            double v = t.speed();
            this.accel = distance <= 0 ? Double.MAX_VALUE : Math.max(0.0005, Math.abs(target * target - v * v) / (2 * distance));
            this.keep = keep;
            this.physicsAfter = false;
            this.onDone = onDone;
        }

        public TargetSpeed withAccel(double perTick) { this.accel = perTick; return this; }
        public double target() { return target; }
        public boolean keep() { return keep; }

        @Override public boolean tick(Train t) {
            double v = t.speed();
            if (Math.abs(target - v) <= accel) {
                t.setSpeed(target);
                if (!keep) { if (onDone != null) onDone.run(); return true; }
                return false;
            }
            t.setSpeed(v + Math.signum(target - v) * accel);
            return false;
        }
        @Override public boolean physics() { return physicsAfter; }
        @Override public boolean interruptible() { return true; }
        @Override public String describe() { return (keep ? "Konstant " : "Ziel ") + MathUtil.fmt(target) + " b/t"; }
    }

    /** Chain lift: constant speed, the classic clack sound, until a "lift end" sign. */
    public static final class Lift implements Controller {
        final double speed;
        private int tick;
        public Lift(double speed) { this.speed = speed; }
        @Override public boolean tick(Train t) {
            double v = t.speed();
            double a = 0.01;
            if (Math.abs(speed - v) <= a) t.setSpeed(speed); else t.setSpeed(v + Math.signum(speed - v) * a);
            if (++tick % 6 == 0) t.playSound(Sound.BLOCK_CHAIN_STEP, 0.6f, 0.7f);
            return false;
        }
        @Override public boolean interruptible() { return true; }
        @Override public String describe() { return "Lift " + MathUtil.fmt(speed) + " b/t"; }
    }

    /** Stop exactly at a point ahead (used by the lookahead for stations, holds, blocks). */
    public static final class ApproachStop implements Controller {
        final UUID node;
        final double offset;
        final double decel;
        final Runnable onArrive;
        private double remaining;

        public ApproachStop(UUID node, double remaining, double offset, double decel, Runnable onArrive) {
            this.node = node;
            this.remaining = remaining;
            this.offset = offset;
            this.decel = decel;
            this.onArrive = onArrive;
        }

        public UUID node() { return node; }

        @Override public boolean tick(Train t) {
            remaining = t.distanceToNode(node, 200) + offset;
            if (remaining < 0) remaining = 0;
            double v = t.speed();
            if (remaining <= 0.02) {
                t.moveBy(remaining);
                t.setSpeed(0);
                onArrive.run();
                return true;
            }
            // speed profile v = sqrt(2 a d) with a crawl floor so we always arrive
            double allowed = Math.sqrt(2 * decel * remaining);
            double next = Math.min(Math.max(v, 0.06), allowed);
            if (v < 0.06) next = Math.min(remaining, 0.08);
            if (next > remaining) next = remaining;
            t.setSpeed(next);
            return false;
        }
        @Override public String describe() { return "Anhalten in " + MathUtil.fmt(remaining) + " Blöcken"; }
    }

    /** Hold for a fixed time, then run the release action. */
    public static final class Hold implements Controller {
        private int ticks;
        private final Runnable release;
        private final String label;
        public Hold(int ticks, String label, Runnable release) { this.ticks = ticks; this.label = label; this.release = release; }
        @Override public boolean tick(Train t) {
            t.setSpeed(0);
            if (--ticks <= 0) { if (release != null) release.run(); return true; }
            return false;
        }
        @Override public String describe() { return label + " (" + (ticks / 20) + "s)"; }
    }

    /** Hold until a condition becomes true (blocks, waiter, mutex). */
    public static final class WaitUntil implements Controller {
        private final java.util.function.BooleanSupplier free;
        private final Runnable release;
        private final String label;
        public WaitUntil(java.util.function.BooleanSupplier free, String label, Runnable release) { this.free = free; this.label = label; this.release = release; }
        @Override public boolean tick(Train t) {
            t.setSpeed(0);
            if (free.getAsBoolean()) { if (release != null) release.run(); return true; }
            return false;
        }
        @Override public String describe() { return label; }
    }

    /**
     * Backward free fall on a vertical lift (Schwur des Kärnan): the lift lets go, the train falls back for a distance,
     * is caught by the brakes, pauses and is lifted again.
     */
    public static final class Rollback implements Controller {
        private enum Phase { RELEASE, FALL, CATCH, PAUSE, RELIFT }
        private Phase phase = Phase.RELEASE;
        private final double fallDistance;
        private final int pauseTicks;
        private final double liftSpeed;
        private double fallen;
        private int timer;

        public Rollback(double fallDistance, int pauseTicks, double liftSpeed) {
            this.fallDistance = fallDistance;
            this.pauseTicks = pauseTicks;
            this.liftSpeed = liftSpeed;
        }

        @Override public boolean tick(Train t) {
            switch (phase) {
                case RELEASE -> {
                    t.setSpeed(0);
                    t.playSound(Sound.BLOCK_PISTON_CONTRACT, 1f, 0.6f);
                    t.riders().forEach(p -> p.sendActionBar(Component.text("Der Lift lässt los ...", NamedTextColor.RED)));
                    phase = Phase.FALL;
                }
                case FALL -> {
                    t.applyGravity(1.0);
                    if (t.speed() < 0) fallen += -t.speed();
                    if (fallen >= fallDistance) { phase = Phase.CATCH; t.playSound(Sound.BLOCK_ANVIL_LAND, 0.7f, 0.5f); }
                }
                case CATCH -> {
                    double v = t.speed();
                    double a = 0.06;
                    if (Math.abs(v) <= a) { t.setSpeed(0); phase = Phase.PAUSE; timer = pauseTicks; }
                    else t.setSpeed(v + (v < 0 ? a : -a));
                }
                case PAUSE -> {
                    t.setSpeed(0);
                    if (--timer <= 0) phase = Phase.RELIFT;
                }
                case RELIFT -> {
                    t.setController(new Lift(liftSpeed));
                    return false;
                }
            }
            return false;
        }
        @Override public String describe() { return "Rückwärts-Freifall (" + phase + ")"; }
    }

    /** AdvancedSigns "freefall": hang, fall freely (capped), brake to an end speed. */
    public static final class Freefall implements Controller {
        private final double maxSpeed, endSpeed, fallDistance, brakeDistance;
        private int hang;
        private double fallen;
        private int phase;

        public Freefall(double maxSpeed, double endSpeed, int hangTicks, double fallDistance, double brakeDistance) {
            this.maxSpeed = maxSpeed;
            this.endSpeed = endSpeed;
            this.hang = hangTicks;
            this.fallDistance = fallDistance;
            this.brakeDistance = brakeDistance;
        }

        @Override public boolean tick(Train t) {
            if (phase == 0) {
                t.setSpeed(0);
                if (--hang <= 0) { phase = 1; t.playSound(Sound.BLOCK_PISTON_CONTRACT, 1f, 1.4f); }
                return false;
            }
            if (phase == 1) {
                double v = Math.min(maxSpeed, t.speed() + t.gravityAccelAbs());
                t.setSpeed(v);
                fallen += v;
                if (fallen >= fallDistance) phase = 2;
                return false;
            }
            double v = t.speed();
            double a = Math.max(0.002, (v * v - endSpeed * endSpeed) / (2 * Math.max(0.5, brakeDistance)));
            if (v - a <= endSpeed) { t.setSpeed(endSpeed); return true; }
            t.setSpeed(v - a);
            return false;
        }
        @Override public String describe() { return "Freifall"; }
    }

    // ------------------------------------------------------------------ stations

    /**
     * Full station cycle: lap bars open, riders enter/exit, countdown (boss bar), bars close, dispatch.
     * Covers TrainCarts "station", AdvancedSigns "coaster" and "parkbahn".
     */
    public static class Station implements Controller {
        public enum Kind { STATION, COASTER, PARK, UNLOAD }
        private final Kind kind;
        private final int waitTicks;
        private final boolean timerOnEnter;
        private final double launchSpeed;
        private final double launchDistance;
        private final Block redstoneBlock;
        private final String name;
        private int state; // 0 = opening, 1 = boarding, 2 = closing, 3 = dispatch
        private boolean ejected;
        private int timer;
        private boolean timerRunning;
        private BossBar bar;
        private Material previousBlock;
        private final Set<UUID> viewers = new HashSet<>();

        public Station(Kind kind, String name, int waitTicks, boolean timerOnEnter, double launchSpeed, double launchDistance, Block redstoneBlock) {
            this.kind = kind;
            this.name = name;
            this.waitTicks = Math.max(20, waitTicks);
            this.timerOnEnter = timerOnEnter;
            this.launchSpeed = launchSpeed;
            this.launchDistance = launchDistance;
            this.redstoneBlock = redstoneBlock;
        }

        @Override public boolean tick(Train t) {
            t.setSpeed(0);
            switch (state) {
                case 0 -> {
                    t.setLapbars(true);
                    t.playSound(Sound.BLOCK_IRON_DOOR_OPEN, 1f, 0.8f);
                    if (redstoneBlock != null) {
                        previousBlock = redstoneBlock.getType();
                        redstoneBlock.setType(Material.REDSTONE_BLOCK);
                    }
                    timer = waitTicks;
                    timerRunning = !timerOnEnter || !t.riders().isEmpty();
                    bar = BossBar.bossBar(Component.text(name), 1f, BossBar.Color.YELLOW, BossBar.Overlay.NOTCHED_10);
                    state = 1;
                }
                case 1 -> {
                    if (kind == Kind.UNLOAD) {
                        timerRunning = true;
                        if (!ejected && t.lapbarProgress() >= 1) {
                            ejected = true;
                            t.riders().forEach(p -> p.sendActionBar(Component.text("Ausstieg – bitte alle aussteigen!", NamedTextColor.GOLD)));
                            t.ejectAll();
                        }
                    }
                    if (!timerRunning && !t.riders().isEmpty()) timerRunning = true;
                    if (timerRunning) timer--;
                    updateBar(t);
                    if (timerRunning && timer <= 60 && t.lapbarsOpen()) {
                        t.setLapbars(false);
                        t.playSound(Sound.BLOCK_IRON_DOOR_CLOSE, 1f, 0.8f);
                        t.riders().forEach(p -> p.sendActionBar(Component.text("Bügel schließen – bitte zurücklehnen!", NamedTextColor.GOLD)));
                    }
                    if (timerRunning && timer <= 0) state = 2;
                }
                case 2 -> {
                    if (t.lapbarsOpen()) t.setLapbars(false);
                    if (t.lapbarProgress() > 0.001) return false; // wait for the bars
                    if (redstoneBlock != null && redstoneBlock.getType() == Material.REDSTONE_BLOCK) {
                        redstoneBlock.setType(previousBlock == null ? Material.AIR : previousBlock);
                    }
                    hideBar();
                    if (kind != Kind.UNLOAD) {
                        t.playSound(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.6f);
                        t.riders().forEach(p -> p.showTitle(net.kyori.adventure.title.Title.title(
                                Component.text("Gute Fahrt!", NamedTextColor.GOLD), Component.text(name, NamedTextColor.YELLOW))));
                    }
                    t.markDeparted();
                    if (kind == Kind.PARK) {
                        double v = launchSpeed > 0 ? launchSpeed : Math.max(0.15, t.lastCruiseSpeed());
                        t.setController(new TargetSpeed(t, v, Math.max(1, launchDistance), true, null));
                    } else {
                        t.setController(new TargetSpeed(t, launchSpeed, launchDistance, false, null));
                    }
                    return false;
                }
                default -> { return true; }
            }
            return false;
        }

        private void updateBar(Train t) {
            if (bar == null) return;
            float prog = (float) MathUtil.clamp(timer / (double) waitTicks, 0, 1);
            bar.progress(prog);
            String txt = timerRunning ? name + " – Abfahrt in " + Math.max(0, (timer + 19) / 20) + "s" : name + " – Bitte einsteigen";
            bar.name(Component.text(txt, NamedTextColor.YELLOW));
            Location c = t.centerLocation();
            Set<UUID> now = new HashSet<>();
            if (c != null) {
                World w = c.getWorld();
                for (Player p : w.getPlayers()) {
                    if (p.getLocation().distanceSquared(c) < 24 * 24 || t.riders().contains(p)) {
                        now.add(p.getUniqueId());
                        if (viewers.add(p.getUniqueId())) p.showBossBar(bar);
                    }
                }
                for (UUID id : new ArrayList<>(viewers)) {
                    if (!now.contains(id)) {
                        Player p = org.bukkit.Bukkit.getPlayer(id);
                        if (p != null) p.hideBossBar(bar);
                        viewers.remove(id);
                    }
                }
            }
            if (timerRunning && timer > 0 && timer % 20 == 0 && timer <= 100) t.playSound(Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1.5f);
        }

        private void hideBar() {
            if (bar == null) return;
            for (UUID id : viewers) {
                Player p = org.bukkit.Bukkit.getPlayer(id);
                if (p != null) p.hideBossBar(bar);
            }
            viewers.clear();
            bar = null;
        }

        @Override public void cancel(Train t) {
            hideBar();
            if (redstoneBlock != null && redstoneBlock.getType() == Material.REDSTONE_BLOCK) redstoneBlock.setType(previousBlock == null ? Material.AIR : previousBlock);
        }

        @Override public String describe() { return "Station " + name + (timerRunning ? " (" + timer / 20 + "s)" : ""); }
    }
}
