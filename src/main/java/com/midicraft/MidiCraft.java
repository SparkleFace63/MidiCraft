package com.midicraft;

import com.midicraft.commands.MidiCommand;
import com.midicraft.database.Database;
import com.midicraft.engine.PlaybackEngine;
import com.midicraft.gui.GuiManager;
import com.midicraft.midi.MidiImporter;
import com.midicraft.mod.ModProtocol;
import com.midicraft.mod.ModProtocolHandler;
import org.bukkit.plugin.java.JavaPlugin;

public class MidiCraft extends JavaPlugin {

    private Database            database;
    private PlaybackEngine      playbackEngine;
    private GuiManager          guiManager;
    private ModProtocolHandler  modHandler;

    // Rotating disc icon for newly imported/approved songs
    private static final String[] DISC_ROTATION = {
        "MUSIC_DISC_13", "MUSIC_DISC_CAT", "MUSIC_DISC_BLOCKS", "MUSIC_DISC_CHIRP",
        "MUSIC_DISC_FAR", "MUSIC_DISC_MALL", "MUSIC_DISC_MELLOHI", "MUSIC_DISC_STAL",
        "MUSIC_DISC_STRAD", "MUSIC_DISC_WARD", "MUSIC_DISC_11", "MUSIC_DISC_WAIT",
        "MUSIC_DISC_OTHERSIDE", "MUSIC_DISC_RELIC", "MUSIC_DISC_5", "MUSIC_DISC_PRECIPICE"
    };
    private static int discIndex = 0;

    public static String nextDisc() {
        return DISC_ROTATION[(discIndex++) % DISC_ROTATION.length];
    }

    /**
     * Send a message to a player now if they're online, otherwise store it so it's
     * shown the next time they join. {@code legacyMsg} may use § colour codes.
     * Call on the main thread.
     */
    public void notifyOrQueue(java.util.UUID playerUuid, String legacyMsg) {
        org.bukkit.entity.Player p = org.bukkit.Bukkit.getPlayer(playerUuid);
        if (p != null && p.isOnline()) {
            p.sendMessage(net.kyori.adventure.text.serializer.legacy
                .LegacyComponentSerializer.legacySection().deserialize(legacyMsg));
        } else {
            database.queueNotification(playerUuid, legacyMsg);
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getDataFolder().mkdirs();
        new java.io.File(getDataFolder(), getConfig().getString("midi-import-dir", "midi")).mkdirs();
        new java.io.File(getDataFolder(), "submissions").mkdirs();
        new java.io.File(getDataFolder(), "songs").mkdirs(); // raw .mid storage for client mod

        MidiImporter.MAX_TRACKS         = getConfig().getInt("midi-max-tracks", 32);
        MidiImporter.MAX_NOTES          = getConfig().getInt("midi-max-notes", 100000);
        MidiImporter.MAX_DURATION_TICKS = getConfig().getLong("midi-max-duration-ticks", 36000);

        database = new Database(this);
        if (!database.connect()) {
            getLogger().severe("Failed to connect to database — disabling MidiCraft.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        playbackEngine = new PlaybackEngine(this);
        guiManager     = new GuiManager(this);
        getServer().getPluginManager().registerEvents(guiManager, this);

        // Plugin channel for client mod
        modHandler = new ModProtocolHandler(this);
        getServer().getPluginManager().registerEvents(modHandler, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, ModProtocol.CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this, ModProtocol.CHANNEL, modHandler);
        getLogger().info("MidiCraft client mod channel registered: " + ModProtocol.CHANNEL);

        MidiCommand midiCmd = new MidiCommand(this);
        getCommand("midi").setExecutor(midiCmd);
        getCommand("midi").setTabCompleter(midiCmd);
        getCommand("song").setExecutor(midiCmd);
        getCommand("like").setExecutor(midiCmd);

        // Hide namespaced command aliases from non-admin tab complete
        getServer().getScheduler().runTask(this, () -> {
            org.bukkit.command.Command primary = getServer().getCommandMap().getCommand("midi");
            for (String alias : java.util.List.of("midicraft:song", "midicraft:like")) {
                org.bukkit.command.Command cmd = getServer().getCommandMap().getCommand(alias);
                if (cmd != null && cmd != primary) cmd.setPermission("midicraft.admin");
            }
        });

        int pending = database.getPendingSubmissionCount();
        getLogger().info("MidiCraft enabled."
            + (pending > 0 ? " (" + pending + " pending submission" + (pending==1?"":"s") + ")" : ""));
    }

    @Override
    public void onDisable() {
        if (playbackEngine != null) playbackEngine.stopAll();
        if (database       != null) database.disconnect();
        if (modHandler     != null) {
            getServer().getMessenger().unregisterIncomingPluginChannel(this, ModProtocol.CHANNEL);
            getServer().getMessenger().unregisterOutgoingPluginChannel(this, ModProtocol.CHANNEL);
        }
        getLogger().info("MidiCraft disabled.");
    }

    /**
     * Returns why this player can't add another song (the max-songs-per-player limit),
     * or null if they can. Approved songs and pending submissions both count. Admins are exempt.
     * Does database work, so call it off the main thread where possible.
     */
    public String songLimitMessage(org.bukkit.entity.Player p) {
        if (p.hasPermission("midicraft.admin")) return null;
        int max = getConfig().getInt("max-songs-per-player", 50);
        if (max <= 0) return null;
        java.util.UUID id = p.getUniqueId();
        long pending = database.getSubmissionsByPlayer(id).stream()
            .filter(s -> s.getStatus() == com.midicraft.data.Submission.Status.PENDING).count();
        int total = database.getSongCountByPlayer(id) + (int) pending;
        return total >= max
            ? "You've reached the limit of " + max + " songs (including ones waiting for review)."
            : null;
    }

    public Database           getDatabase()       { return database; }
    public PlaybackEngine     getPlaybackEngine() { return playbackEngine; }
    public GuiManager         getGuiManager()     { return guiManager; }
    public ModProtocolHandler getModHandler()     { return modHandler; }
}
