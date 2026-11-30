package de.themepark.coasters;

import org.bukkit.configuration.file.FileConfiguration;

/** Values from config.yml. Speeds in blocks/tick, accelerations in blocks/tick². */
public final class Settings {
    public double gravity;
    public double rollingFriction;
    public double airDrag;
    public double maxSpeed;
    public double stopDecel;
    public boolean useResourcePackModels;
    public boolean renderTrack;
    public int autosaveSeconds;
    public String packUrl;
    public String packSha1;
    public boolean sendPackOnJoin;

    public void load(FileConfiguration c) {
        gravity = c.getDouble("physics.gravity", 0.0245);
        rollingFriction = c.getDouble("physics.rolling-friction", 0.00008);
        airDrag = c.getDouble("physics.air-drag", 0.0006);
        maxSpeed = c.getDouble("physics.max-speed", 4.0);
        stopDecel = c.getDouble("physics.station-deceleration", 0.012);
        useResourcePackModels = c.getBoolean("models.use-resource-pack", true);
        renderTrack = c.getBoolean("track.render", true);
        autosaveSeconds = c.getInt("autosave-seconds", 60);
        packUrl = c.getString("resource-pack.url", "");
        packSha1 = c.getString("resource-pack.sha1", "");
        sendPackOnJoin = c.getBoolean("resource-pack.send-on-join", false);
    }
}
