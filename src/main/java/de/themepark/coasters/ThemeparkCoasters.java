package de.themepark.coasters;

import de.themepark.coasters.command.Commands;
import de.themepark.coasters.editor.EditorManager;
import de.themepark.coasters.ride.RideLibrary;
import de.themepark.coasters.sign.AdvancedActions;
import de.themepark.coasters.sign.SignManager;
import de.themepark.coasters.sign.TrainCartsActions;
import de.themepark.coasters.track.NodeAnimator;
import de.themepark.coasters.track.TrackNetwork;
import de.themepark.coasters.track.TrackRenderer;
import de.themepark.coasters.track.TrackStorage;
import de.themepark.coasters.train.TrainManager;
import de.themepark.coasters.train.TrainType;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.net.URI;
import java.util.UUID;

/**
 * ThemeparkCoasters – coaster track (TC-Coasters), trains (TrainCarts) and ride signs (AdvancedSigns) in one plugin.
 */
public final class ThemeparkCoasters extends JavaPlugin implements Listener {
    private final Settings settings = new Settings();
    private TrackNetwork network;
    private TrackStorage storage;
    private TrackRenderer renderer;
    private final TrainType.Registry trainTypes = new TrainType.Registry();
    private TrainManager trains;
    private SignManager signs;
    private EditorManager editor;
    private RideLibrary rides;
    private NodeAnimator animator;
    private int autosaveTicks;

    public Settings settings() { return settings; }
    public TrackNetwork network() { return network; }
    public TrackStorage storage() { return storage; }
    public TrackRenderer renderer() { return renderer; }
    public TrainType.Registry trainTypes() { return trainTypes; }
    public TrainManager trains() { return trains; }
    public SignManager signs() { return signs; }
    public EditorManager editor() { return editor; }
    public RideLibrary rides() { return rides; }
    public NodeAnimator animator() { return animator; }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "trains.yml").exists()) saveResource("trains.yml", false);
        settings.load(getConfig());

        network = new TrackNetwork();
        storage = new TrackStorage(getDataFolder().toPath(), network, getLogger());
        renderer = new TrackRenderer(this, network, settings.renderTrack);
        trainTypes.loadDefaults();
        trainTypes.load(new File(getDataFolder(), "trains.yml"), getLogger());
        signs = new SignManager(this);
        TrainCartsActions.all().forEach(signs::register);
        AdvancedActions.all().forEach(signs::register);
        trains = new TrainManager(this);
        editor = new EditorManager(this);
        rides = new RideLibrary(this);
        animator = new NodeAnimator(network);

        var pm = getServer().getPluginManager();
        pm.registerEvents(renderer, this);
        pm.registerEvents(trains, this);
        pm.registerEvents(signs, this);
        pm.registerEvents(editor, this);
        pm.registerEvents(this, this);

        Commands cmds = new Commands(this);
        for (String c : new String[]{"tpc", "tcc", "train"}) {
            PluginCommand pc = getCommand(c);
            if (pc != null) { pc.setExecutor(cmds); pc.setTabCompleter(cmds); }
        }

        int coasters = 0;
        for (World w : getServer().getWorlds()) {
            coasters += storage.loadWorld(w);
            renderer.purgeStray(w);
        }
        renderer.rebuildAll();
        signs.loadWatched();
        getLogger().info(coasters + " Achterbahn(en) geladen, " + signs.uniqueActions().size() + " Schildtypen, "
                + trainTypes.all().size() + " Zugtypen.");

        getServer().getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
        getServer().getScheduler().runTaskLater(this, () -> {
            int n = trains.load(new File(getDataFolder(), "trains-state.yml"));
            if (n > 0) getLogger().info(n + " Zug/Züge wiederhergestellt.");
        }, 5L);
    }

    private void tick() {
        signs.tick();
        animator.tick();
        trains.tick();
        renderer.tick();
        editor.tick();
        if (++autosaveTicks >= Math.max(20, settings.autosaveSeconds * 20)) {
            autosaveTicks = 0;
            storage.saveAll(true);
        }
    }

    @Override
    public void onDisable() {
        if (trains != null) {
            trains.save(new File(getDataFolder(), "trains-state.yml"));
            trains.destroyAll();
        }
        if (storage != null) storage.saveAll(false);
        if (signs != null) signs.saveWatched();
        if (renderer != null) renderer.clearAll();
    }

    public void reloadAll() {
        storage.saveAll(false);
        reloadConfig();
        settings.load(getConfig());
        trainTypes.loadDefaults();
        trainTypes.load(new File(getDataFolder(), "trains.yml"), getLogger());
        renderer.setEnabled(settings.renderTrack);
        signs.invalidate();
    }

    public void sendPack(Player p) {
        if (settings.packUrl == null || settings.packUrl.isBlank()) return;
        try {
            ResourcePackInfo info = ResourcePackInfo.resourcePackInfo(UUID.nameUUIDFromBytes(settings.packUrl.getBytes()),
                    URI.create(settings.packUrl), settings.packSha1 == null ? "" : settings.packSha1);
            p.sendResourcePacks(ResourcePackRequest.resourcePackRequest().packs(info).required(false)
                    .prompt(Component.text("Modelle für Achterbahnen (ThemeparkCoasters)", NamedTextColor.GOLD)));
        } catch (Exception e) {
            getLogger().warning("Resource-Pack konnte nicht gesendet werden: " + e.getMessage());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (settings.sendPackOnJoin) getServer().getScheduler().runTaskLater(this, () -> sendPack(e.getPlayer()), 40L);
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent e) {
        int n = storage.loadWorld(e.getWorld());
        if (n > 0) renderer.rebuildAll();
    }
}
