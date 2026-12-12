package com.midicraft.engine;

import com.midicraft.MidiCraft;
import com.midicraft.data.Playlist;
import com.midicraft.data.Song;
import org.bukkit.entity.Player;

import java.util.*;

/** Plays a playlist in shuffle order, advancing automatically between songs. */
public class PlaylistPlayer {

    private final MidiCraft      plugin;
    private final Playlist       playlist;
    private final Player         controller;
    private final SongPlayer.Mode mode;
    private final double          radius;

    private final List<UUID> shuffledIds;
    private int              currentIndex = 0;
    private SongPlayer       currentSongPlayer;
    private boolean          stopped   = false;
    private boolean          sustained = false;

    public PlaylistPlayer(MidiCraft plugin, Playlist playlist, Player controller,
                          SongPlayer.Mode mode, double radius) {
        this.plugin     = plugin;
        this.playlist   = playlist;
        this.controller = controller;
        this.mode       = mode;
        this.radius     = radius;

        shuffledIds = new ArrayList<>(playlist.getSongIds());
        Collections.shuffle(shuffledIds);
    }

    public void start() {
        if (shuffledIds.isEmpty()) {
            controller.sendMessage("§cThis playlist has no songs.");
            stopped = true;
            plugin.getPlaybackEngine().notifyPlaylistStopped(controller.getUniqueId());
            return;
        }
        plugin.getDatabase().incrementPlaylistPlayCount(playlist.getId());
        playNext();
    }

    public void stop() {
        stopped = true;
        if (currentSongPlayer != null) currentSongPlayer.stop();
    }

    public boolean    isStopped()            { return stopped; }

    public void setSustained(boolean sustained) {
        this.sustained = sustained;
        if (currentSongPlayer != null) currentSongPlayer.setSustained(sustained);
    }
    public Playlist   getPlaylist()          { return playlist; }
    public Player     getController()        { return controller; }
    public SongPlayer getCurrentSongPlayer() { return currentSongPlayer; }
    public Song       getCurrentSong()       { return currentSongPlayer != null ? currentSongPlayer.getSong() : null; }

    private void playNext() {
        if (stopped || currentIndex >= shuffledIds.size()) {
            stopped = true;
            plugin.getPlaybackEngine().notifyPlaylistStopped(controller.getUniqueId());
            return;
        }

        UUID songId = shuffledIds.get(currentIndex++);
        Song song   = plugin.getDatabase().loadSong(songId);

        if (song == null) { playNext(); return; } // song was deleted — skip

        currentSongPlayer = new SongPlayer(plugin, song, controller, mode, radius);
        currentSongPlayer.setLooping(false);
        currentSongPlayer.setSustained(sustained);
        currentSongPlayer.setOnFinish(this::playNext);
        currentSongPlayer.start();

        plugin.getDatabase().incrementPlayCount(song.getId());
        controller.sendMessage("§d♫ §e[" + currentIndex + "/" + shuffledIds.size() + "] §f"
            + song.getName() + " §7— §e" + playlist.getName());

    }
}
