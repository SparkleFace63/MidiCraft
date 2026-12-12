package com.midicraft.engine;

import com.midicraft.MidiCraft;
import com.midicraft.data.Playlist;
import com.midicraft.data.Song;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.*;

public class PlaybackEngine {

    private final MidiCraft plugin;
    private final Map<UUID, SongPlayer>      active    = new HashMap<>();
    private final Map<UUID, PlaylistPlayer>  playlists = new HashMap<>();
    private final Map<UUID, RadioPlayer>     radios    = new HashMap<>();

    /** Server-wide default broadcast radius, set by admin command. */
    private double broadcastRadius;

    /** Server-wide sustained mode toggle. */
    private boolean sustainedMode = false;

    public PlaybackEngine(MidiCraft plugin) {
        this.plugin = plugin;
        this.broadcastRadius = plugin.getConfig().getDouble("default-broadcast-radius", 16);
    }

    // ── Song playback ─────────────────────────────────────────────────────────

    public SongPlayer playSelf(Player controller, Song song) {
        return startSong(controller, song, SongPlayer.Mode.SELF, 0);
    }

    public SongPlayer playNearby(Player controller, Song song) {
        double cap = plugin.getConfig().getDouble("max-broadcast-radius", 64);
        return startSong(controller, song, SongPlayer.Mode.RADIUS, Math.min(broadcastRadius, cap));
    }

    /**
     * Admin: play a song for a specific list of players (from a selector).
     * Each player hears it privately.
     */
    public void playForPlayers(List<Player> targets, Song song) {
        for (Player target : targets) {
            Song full = plugin.getDatabase().loadSong(song.getId());
            if (full == null) continue;
            startSong(target, full, SongPlayer.Mode.SELF, 0);
        }
    }

    // ── Radio ─────────────────────────────────────────────────────────────────

    public RadioPlayer playRadio(Player controller) {
        stop(controller.getUniqueId());
        RadioPlayer rp = new RadioPlayer(plugin, controller, SongPlayer.Mode.SELF, 0);
        rp.setSustained(sustainedMode);
        radios.put(controller.getUniqueId(), rp);
        rp.start();
        return rp;
    }

    public RadioPlayer playRadioNearby(Player controller) {
        stop(controller.getUniqueId());
        double cap = plugin.getConfig().getDouble("max-broadcast-radius", 64);
        RadioPlayer rp = new RadioPlayer(plugin, controller, SongPlayer.Mode.RADIUS,
                Math.min(broadcastRadius, cap));
        rp.setSustained(sustainedMode);
        radios.put(controller.getUniqueId(), rp);
        rp.start();
        return rp;
    }

    // ── Playlist playback ─────────────────────────────────────────────────────

    public PlaylistPlayer playPlaylist(Player controller, Playlist playlist) {
        stop(controller.getUniqueId());
        PlaylistPlayer pp = new PlaylistPlayer(plugin, playlist, controller,
                SongPlayer.Mode.SELF, 0);
        pp.setSustained(sustainedMode);
        playlists.put(controller.getUniqueId(), pp);
        pp.start();
        return pp;
    }

    public PlaylistPlayer playPlaylistNearby(Player controller, Playlist playlist) {
        stop(controller.getUniqueId());
        double cap = plugin.getConfig().getDouble("max-broadcast-radius", 64);
        PlaylistPlayer pp = new PlaylistPlayer(plugin, playlist, controller,
                SongPlayer.Mode.RADIUS, Math.min(broadcastRadius, cap));
        pp.setSustained(sustainedMode);
        playlists.put(controller.getUniqueId(), pp);
        pp.start();
        return pp;
    }

    // ── Broadcast toggle ──────────────────────────────────────────────────────

    /**
     * Toggle a player's active SongPlayer between SELF and NEARBY.
     * Returns the new mode.
     */
    public String toggleBroadcast(Player controller) {
        SongPlayer sp = getActiveSongPlayer(controller.getUniqueId());
        // Just set a flag on the player; restart with new mode on next play
        // For now we re-start playback. Simplest correct behaviour.
        if (sp == null) return "no song playing";

        // Restart with flipped mode
        Song song = sp.getSong();
        SongPlayer.Mode current = sp.getMode();
        stop(controller.getUniqueId());

        if (current == SongPlayer.Mode.SELF) {
            Song full = plugin.getDatabase().loadSong(song.getId());
            if (full != null) playNearby(controller, full);
            return "NEARBY — nearby players can hear";
        } else {
            Song full = plugin.getDatabase().loadSong(song.getId());
            if (full != null) playSelf(controller, full);
            return "SELF — only you can hear";
        }
    }

    // ── Sustained mode ────────────────────────────────────────────────────────

    public boolean isSustainedMode() { return sustainedMode; }

    public boolean toggleSustained() {
        sustainedMode = !sustainedMode;
        // Apply immediately to all active players
        for (SongPlayer sp : active.values())     sp.setSustained(sustainedMode);
        for (PlaylistPlayer pp : playlists.values())
            if (pp.getCurrentSongPlayer() != null) pp.getCurrentSongPlayer().setSustained(sustainedMode);
        for (RadioPlayer rp : radios.values())
            if (rp.getCurrentSongPlayer() != null) rp.getCurrentSongPlayer().setSustained(sustainedMode);
        return sustainedMode;
    }

    // ── Pause / Resume ────────────────────────────────────────────────────────

    public void pause(UUID uuid) {
        SongPlayer sp = getActiveSongPlayer(uuid);
        if (sp != null) sp.pause();
    }

    public void resume(UUID uuid) {
        SongPlayer sp = getActiveSongPlayer(uuid);
        if (sp != null) sp.resume();
    }

    public boolean isPaused(UUID uuid) {
        SongPlayer sp = getActiveSongPlayer(uuid);
        return sp != null && sp.isPaused();
    }

    // ── Stop ──────────────────────────────────────────────────────────────────

    public void stop(UUID uuid) {
        SongPlayer sp = active.remove(uuid);         if (sp != null) sp.stop();
        PlaylistPlayer pp = playlists.remove(uuid);  if (pp != null) pp.stop();
        RadioPlayer rp = radios.remove(uuid);        if (rp != null) rp.stop();

    }

    public void stopAll() {
        active.values().forEach(SongPlayer::stop);       active.clear();
        playlists.values().forEach(PlaylistPlayer::stop); playlists.clear();
        radios.values().forEach(RadioPlayer::stop);      radios.clear();
    }

    // ── Queries ───────────────────────────────────────────────────────────────

    public boolean isPlaying(UUID uuid) {
        SongPlayer sp = active.get(uuid);
        if (sp != null && !sp.isStopped()) return true;
        PlaylistPlayer pp = playlists.get(uuid);
        if (pp != null && !pp.isStopped()) return true;
        RadioPlayer rp = radios.get(uuid);
        return rp != null && !rp.isStopped();
    }

    public boolean isRadio(UUID uuid) {
        RadioPlayer rp = radios.get(uuid);
        return rp != null && !rp.isStopped();
    }

    public boolean isBroadcasting(UUID uuid) {
        SongPlayer sp = getActiveSongPlayer(uuid);
        return sp != null && sp.getMode() == SongPlayer.Mode.RADIUS;
    }

    public double getBroadcastRadius()          { return broadcastRadius; }
    public void   setBroadcastRadius(double r)  { this.broadcastRadius = r; }

    public SongPlayer getPlayer(UUID uuid)             { return active.get(uuid); }
    public PlaylistPlayer getPlaylistPlayer(UUID uuid) { return playlists.get(uuid); }
    public RadioPlayer getRadioPlayer(UUID uuid)       { return radios.get(uuid); }
    public Collection<SongPlayer> allPlayers()         { return active.values(); }

    public SongPlayer getActiveSongPlayer(UUID uuid) {
        SongPlayer sp = active.get(uuid);
        if (sp != null && !sp.isStopped()) return sp;
        PlaylistPlayer pp = playlists.get(uuid);
        if (pp != null && !pp.isStopped()) return pp.getCurrentSongPlayer();
        RadioPlayer rp = radios.get(uuid);
        if (rp != null && !rp.isStopped()) return rp.getCurrentSongPlayer();
        return null;
    }

    // ── Callbacks ─────────────────────────────────────────────────────────────

    public void notifyStopped(UUID uuid)         { active.remove(uuid); }
    public void notifyPlaylistStopped(UUID uuid) { playlists.remove(uuid); }
    public void notifyRadioStopped(UUID uuid)    { radios.remove(uuid); }

    // ── Internal ──────────────────────────────────────────────────────────────

    private SongPlayer startSong(Player controller, Song song,
                                  SongPlayer.Mode mode, double radius) {
        stop(controller.getUniqueId());
        SongPlayer sp = new SongPlayer(plugin, song, controller, mode, radius);
        sp.setSustained(sustainedMode);
        active.put(controller.getUniqueId(), sp);
        sp.start();
        plugin.getDatabase().incrementPlayCount(song.getId());
        return sp;
    }
}
