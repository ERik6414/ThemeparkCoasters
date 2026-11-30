package de.themepark.coasters.sign;

import de.themepark.coasters.ThemeparkCoasters;
import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.train.Car;
import de.themepark.coasters.train.Train;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/** Everything an action needs when it fires. */
public final class SignContext {
    public final ThemeparkCoasters plugin;
    public final Train train;   // may be null for redstone-only actions
    public final Car car;       // set for [cart] signs
    public final TrackNode node; // may be null for remote control
    public final SignData sign;
    public final Vector3d travelDir;

    public SignContext(ThemeparkCoasters plugin, Train train, Car car, TrackNode node, SignData sign, Vector3d travelDir) {
        this.plugin = plugin;
        this.train = train;
        this.car = car;
        this.node = node;
        this.sign = sign;
        this.travelDir = travelDir;
    }

    public List<Player> riders() {
        if (car != null) return car.riders();
        return train == null ? new ArrayList<>() : train.riders();
    }

    public World world() {
        if (train != null) return train.world();
        if (node != null) return node.world();
        return sign.block == null ? null : sign.block.getWorld();
    }

    public Location where() {
        if (car != null) return de.themepark.coasters.util.MathUtil.loc(train.world(), car.origin());
        if (train != null) return train.centerLocation();
        if (node != null) return de.themepark.coasters.util.MathUtil.loc(node.world(), node.pos());
        return sign.block == null ? null : sign.block.getLocation().add(0.5, 0.5, 0.5);
    }

    public Block signBlock() { return sign.block; }

    public static Component color(String s) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(s == null ? "" : s);
    }

    public void tellRiders(String msg) {
        Component c = color(msg);
        for (Player p : riders()) p.sendMessage(c);
    }
}
