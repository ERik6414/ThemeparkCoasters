package de.themepark.coasters.sign;

import de.themepark.coasters.track.TrackNode;
import de.themepark.coasters.train.Train;
import org.bukkit.entity.Player;

import java.util.List;

/** One type of action sign. */
public interface SignAction {
    /** Main name used on line 2 (lower case). */
    String name();

    default List<String> aliases() { return List.of(); }

    /** Short German description for /tpc signs and build messages. */
    String description();

    /** Usage, e.g. "station | <wartezeit> | <abfahrtsgeschwindigkeit>". */
    String usage();

    /** Category for the sign list. */
    default String category() { return "TrainCarts"; }

    /** Validate a newly built sign. Return an error message or null. */
    default String validate(SignData data) { return null; }

    /** A train (or for [cart] signs: a car) passes the node. */
    default void execute(SignContext ctx) {}

    /** Should the train stop at this node? Called by the train's lookahead. */
    default StopRequest stop(SignContext ctx) { return null; }

    /** Redstone pulse / remote control (only called for pulse-mode or remote signs). Train may be null. */
    default void redstone(SignContext ctx, boolean powered) {}

    /** Whether this action can be used on remote control signs ([train name]). */
    default boolean remoteCapable() { return false; }

    default boolean canBuild(Player p) {
        return p.hasPermission("themepark.sign." + name()) || p.hasPermission("themepark.sign.*");
    }

    /** Where the train stops relative to the node and what happens on arrival. */
    record StopRequest(double offset, Runnable onArrive) {}

    /** Context helper for actions that need a train and node. */
    interface Helper {
        static double centerOffset(Train t) { return t.length() / 2.0; }
        static boolean same(TrackNode a, TrackNode b) { return a != null && b != null && a.id().equals(b.id()); }
    }
}
