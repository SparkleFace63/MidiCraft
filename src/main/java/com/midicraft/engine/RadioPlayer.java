package com.midicraft.engine;

import com.midicraft.MidiCraft;
import com.midicraft.data.Song;
import org.bukkit.entity.Player;

import java.util.*;

/** Plays an endless stream of random public songs. */
public class RadioPlayer {

    private static final int BATCH_SIZE = 20;

    private final MidiCraft       plugin;
    private final Player          controller;
    private final SongPlayer.Mode mode;
    private final double          radius;

    private SongPlayer  currentSongPlayer;
    private boolean     stopped   = false;
    private boolean     sustained = false;
    private final Set<UUID> recentlyPlayed = new LinkedHashSet<>();

    public RadioPlayer(MidiCraft plugin, Player controller,
                       SongPlayer.Mode mode, double radius) {
        this.plugin     = plugin;
        this.controller = controller;
        this.mode       = mode;
        this.radius     = radius;
    }

    public void start() { playNext(); }

    public void stop() {
        stopped = true;
        if (currentSongPlayer != null) currentSongPlayer.stop();
    }

    public void setSustained(boolean sustained) {
        this.sustained = sustained;
        if (currentSongPlayer != null) currentSongPlayer.setSustained(sustained);
    }

    public boolean    isStopped()            { return stopped; }
    public Player     getController()        { return controller; }
    public SongPlayer getCurrentSongPlayer() { return currentSongPlayer; }
    public Song       getCurrentSong()       { return currentSongPlayer != null ? currentSongPlayer.getSong() : null; }

    private void playNext() {
        if (stopped) return;

        List<Song> candidates = plugin.getDatabase()
                .getRandomPublicSongs(BATCH_SIZE, recentlyPlayed);

        if (candidates.isEmpty()) {
            recentlyPlayed.clear();
            candidates = plugin.getDatabase().getRandomPublicSongs(BATCH_SIZE, Collections.emptySet());
        }

        if (candidates.isEmpty()) {
            controller.sendMessage("§cNo songs in the database yet.");
            stopped = true;
            plugin.getPlaybackEngine().notifyRadioStopped(controller.getUniqueId());
            return;
        }

        Song meta = candidates.get(0);
        recentlyPlayed.add(meta.getId());
        if (recentlyPlayed.size() > 100) {
            recentlyPlayed.remove(recentlyPlayed.iterator().next());
        }

        Song song = plugin.getDatabase().loadSong(meta.getId());
        if (song == null) { playNext(); return; } // deleted — skip

        currentSongPlayer = new SongPlayer(plugin, song, controller, mode, radius);
        currentSongPlayer.setLooping(false);
        currentSongPlayer.setSustained(sustained);
        currentSongPlayer.setOnFinish(this::playNext);
        currentSongPlayer.start();

        plugin.getDatabase().incrementPlayCount(song.getId());
        controller.sendMessage("§d📻 §e" + song.getName() + " §7by §f" + song.getAuthorName());

    }
}
