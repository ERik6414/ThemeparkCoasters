package de.themepark.coasters.train;

/**
 * Something that controls a train's speed for a while (launch, brake, hold, lift, station ...).
 * While a controller is active the train's free physics are suspended unless {@link #physics()} returns true.
 */
public interface Controller {
    /** @return true when the controller is finished and should be removed. */
    boolean tick(Train train);

    /** Whether gravity/friction still act while this controller runs. */
    default boolean physics() { return false; }

    /** Whether the lookahead stop logic may replace this controller. */
    default boolean interruptible() { return false; }

    /** Called when the controller is replaced or the train is destroyed. */
    default void cancel(Train train) {}

    String describe();
}
