package de.themepark.coasters.train;

import de.themepark.coasters.track.TrackPosition;
import de.themepark.coasters.util.MathUtil;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Transformation;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** One car of a train: its track position and all display / seat entities. */
public final class Car {
    public static final String TAG = "tpc_train";
    final Train train;
    final int index;
    TrackPosition pos;
    private final TrainType type;

    // pose
    private Vector3d origin = new Vector3d();
    private Quaterniond rot = new Quaterniond();
    private Vector3d forward = new Vector3d(0, 0, -1);

    // entities
    private ItemDisplay body;
    private final List<BlockDisplay> bodyBoxes = new ArrayList<>();
    final List<ItemDisplay> seatEntities = new ArrayList<>();
    final List<Interaction> clickBoxes = new ArrayList<>();
    private final List<Display> lapbars = new ArrayList<>();          // ItemDisplay per seat, or
    private final List<List<BlockDisplay>> lapbarBoxes = new ArrayList<>(); // fallback boxes per seat
    private boolean spawned;

    Car(Train train, int index, TrackPosition pos) {
        this.train = train;
        this.index = index;
        this.pos = pos;
        this.type = train.type();
    }

    public int index() { return index; }
    public TrackPosition position() { return pos; }
    public Vector3d origin() { return new Vector3d(origin); }
    public Vector3d forward() { return new Vector3d(forward); }
    public Quaterniond rotation() { return new Quaterniond(rot); }

    /** Compute the pose from the track (bogie tracking: direction from the rear to the front wheel). */
    void updatePose() {
        double half = type.wheelDistance / 2;
        Vector3d c = pos.pos();
        Vector3d front = train.walk(pos, half).pos();
        Vector3d back = train.walk(pos, -half).pos();
        Vector3d f = MathUtil.safeNormalize(front.sub(back), pos.dir());
        Vector3d up = MathUtil.orthoUp(f, pos.up());
        forward = f;
        rot = MathUtil.frameRotation(f, up);
        origin = c.add(new Vector3d(up).mul(type.rideHeight));
    }

    Vector3d local(Vector3d l) { return new Vector3d(origin).add(rot.transform(new Vector3d(l))); }

    public Location seatLocation(int seat) {
        TrainType.Seat s = type.seats.get(seat);
        Vector3d p = local(new Vector3d(s.pos()).add(0, type.riderOffsetY, 0));
        Location l = MathUtil.loc(train.world(), p);
        l.setYaw(yawOf(forward));
        return l;
    }

    static float yawOf(Vector3d f) { return (float) Math.toDegrees(Math.atan2(-f.x, f.z)); }

    // ------------------------------------------------------------------ entities

    private ItemStack modelItem(String key) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        NamespacedKey k = NamespacedKey.fromString(key);
        if (k != null) m.setItemModel(k);
        it.setItemMeta(m);
        return it;
    }

    void spawn(boolean useModels) {
        if (spawned) return;
        spawned = true;
        World w = train.world();
        Location at = MathUtil.loc(w, origin);
        if (useModels && type.carModel != null) {
            body = w.spawn(at, ItemDisplay.class, d -> {
                init(d);
                d.setItemStack(modelItem(type.carModel));
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            });
        } else {
            for (TrainType.Box b : type.fallbackBoxes) {
                bodyBoxes.add(w.spawn(at, BlockDisplay.class, d -> { init(d); d.setBlock(b.material().createBlockData()); }));
            }
        }
        for (int i = 0; i < type.seats.size(); i++) {
            Location sl = seatLocation(i);
            seatEntities.add(w.spawn(sl, ItemDisplay.class, d -> { init(d); d.setTeleportDuration(1); }));
            clickBoxes.add(w.spawn(sl.clone().add(0, -0.4, 0), Interaction.class, it -> {
                it.setPersistent(false);
                it.addScoreboardTag(TAG);
                it.setInteractionWidth(0.85f);
                it.setInteractionHeight(1.4f);
                it.setResponsive(true);
            }));
            if (useModels && type.lapbarModel != null) {
                lapbars.add(w.spawn(at, ItemDisplay.class, d -> {
                    init(d);
                    d.setItemStack(modelItem(type.lapbarModel));
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                }));
            } else {
                List<BlockDisplay> l = new ArrayList<>();
                for (TrainType.Box b : type.fallbackLapbar) l.add(w.spawn(at, BlockDisplay.class, d -> { init(d); d.setBlock(b.material().createBlockData()); }));
                lapbarBoxes.add(l);
            }
        }
        applyVisuals(0);
    }

    private static void init(Display d) {
        d.setPersistent(false);
        d.addScoreboardTag(TAG);
        d.setTeleportDuration(2);
        d.setInterpolationDuration(2);
        d.setViewRange(2.0f);
        d.setShadowRadius(0f);
    }

    void remove() {
        for (ItemDisplay s : seatEntities) { s.eject(); s.remove(); }
        seatEntities.clear();
        for (Interaction i : clickBoxes) i.remove();
        clickBoxes.clear();
        if (body != null) body.remove();
        body = null;
        bodyBoxes.forEach(Entity::remove);
        bodyBoxes.clear();
        lapbars.forEach(Entity::remove);
        lapbars.clear();
        lapbarBoxes.forEach(l -> l.forEach(Entity::remove));
        lapbarBoxes.clear();
        spawned = false;
    }

    boolean isSpawned() { return spawned; }

    /** Move all entities to the current pose. */
    void applyVisuals(double lapbarProgress) {
        if (!spawned) return;
        Location at = MathUtil.loc(train.world(), origin);
        Quaternionf q = MathUtil.toF(rot);
        // Minecraft renders item displays turned by 180° around Y; undo that so the model's front (-Z) points forward
        Quaternionf qItem = MathUtil.toF(new Quaterniond(rot).rotateY(Math.PI));
        if (body != null) {
            float s = (float) type.carModelScale;
            // item models are rendered around their (8,8,8) point; the car origin sits at model y = carModelOffsetY px
            Vector3d corr = rot.transform(new Vector3d(0, -(type.carModelOffsetY - 8) / 16.0 * s, 0));
            move(body, at);
            setTransform(body, MathUtil.toF(corr), qItem, new Vector3f(s, s, s));
        }
        for (int i = 0; i < bodyBoxes.size(); i++) {
            TrainType.Box b = type.fallbackBoxes.get(i);
            Vector3d t = rot.transform(new Vector3d(b.min()));
            Vector3d size = new Vector3d(b.max()).sub(b.min());
            move(bodyBoxes.get(i), at);
            setTransform(bodyBoxes.get(i), MathUtil.toF(t), q, MathUtil.toF(size));
        }
        double ang = Math.toRadians(type.lapbarOpenAngle * lapbarProgress);
        double lift = type.lapbarOpenLift * lapbarProgress;
        // +angle tips the top of the bar forward (towards -Z): rotation around +X by -angle in a right handed frame
        Quaterniond bar = new Quaterniond(rot).rotateX(-ang);
        Quaternionf barF = MathUtil.toF(bar);
        Quaternionf barItem = MathUtil.toF(new Quaterniond(bar).rotateY(Math.PI));
        for (int i = 0; i < type.seats.size(); i++) {
            TrainType.Seat seat = type.seats.get(i);
            Vector3d hingeLocal = new Vector3d(seat.hinge()).add(0, lift, 0);
            Vector3d hingeOffset = rot.transform(new Vector3d(hingeLocal));
            if (i < lapbars.size()) {
                Display d = lapbars.get(i);
                float s = (float) type.lapbarModelScale;
                move(d, at);
                setTransform(d, MathUtil.toF(hingeOffset), barItem, new Vector3f(s, s, s));
            }
            if (i < lapbarBoxes.size()) {
                List<BlockDisplay> l = lapbarBoxes.get(i);
                for (int j = 0; j < l.size(); j++) {
                    TrainType.Box b = type.fallbackLapbar.get(j);
                    Vector3d t = new Vector3d(hingeOffset).add(bar.transform(new Vector3d(b.min())));
                    move(l.get(j), at);
                    setTransform(l.get(j), MathUtil.toF(t), barF, MathUtil.toF(new Vector3d(b.max()).sub(b.min())));
                }
            }
            if (i < seatEntities.size()) {
                ItemDisplay seatE = seatEntities.get(i);
                Location sl = seatLocation(i);
                seatE.teleport(sl, TeleportFlag.EntityState.RETAIN_PASSENGERS);
            }
            if (i < clickBoxes.size()) clickBoxes.get(i).teleport(seatLocation(i).add(0, -0.4, 0));
        }
    }

    private static void move(Entity e, Location at) {
        if (e.getLocation().distanceSquared(at) > 1e-8) e.teleport(at, TeleportFlag.EntityState.RETAIN_PASSENGERS);
    }

    private static void setTransform(Display d, Vector3f translation, Quaternionf rot, Vector3f scale) {
        Transformation old = d.getTransformation();
        if (old.getTranslation().distanceSquared(translation) < 1e-8 && old.getLeftRotation().equals(rot, 1e-6f)
                && old.getScale().distanceSquared(scale) < 1e-8) return;
        d.setInterpolationDelay(0);
        d.setTransformation(new Transformation(translation, rot, scale, new Quaternionf()));
    }

    /** Players sitting in this car. */
    public List<Player> riders() {
        List<Player> out = new ArrayList<>();
        for (ItemDisplay s : seatEntities) for (Entity p : s.getPassengers()) if (p instanceof Player pl) out.add(pl);
        return out;
    }

    int seatIndexOf(Entity e) {
        for (int i = 0; i < seatEntities.size(); i++) if (seatEntities.get(i).equals(e)) return i;
        for (int i = 0; i < clickBoxes.size(); i++) if (clickBoxes.get(i).equals(e)) return i;
        return -1;
    }
}
