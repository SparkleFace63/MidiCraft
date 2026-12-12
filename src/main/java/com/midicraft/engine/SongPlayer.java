package com.midicraft.engine;

import com.midicraft.MidiCraft;
import com.midicraft.data.*;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

/**
 * Plays a Song for one player (or a radius of players).
 *
 * Uses a single repeating 1-tick pump task instead of thousands of individual
 * runTaskLater calls, which was causing server stutter on real servers.
 */
public class SongPlayer {

    public enum Mode { SELF, RADIUS, BROADCAST }

    private static final int SUSTAIN_WINDOW_TICKS    = 100;
    private static final int SUSTAIN_RETRIGGER_TICKS = 5;

    private final MidiCraft plugin;
    private final Song      song;
    private final Player    controller;
    private final Mode      mode;
    private final double    radius;

    private float   tempoMultiplier;
    private int     pitchOffset;
    private boolean looping;
    private boolean sustained = false;

    private volatile boolean stopped = false;
    private volatile boolean paused  = false;

    private long startedAtMs     = 0;
    private long pausedElapsedMs = 0;

    private final List<BukkitTask> tasks = new ArrayList<>();

    // Modded listeners already routed to client-side playback (so they're skipped for note-block sound)
    private final java.util.Set<java.util.UUID> notifiedMod =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    private Runnable onFinish;

    public SongPlayer(MidiCraft plugin, Song song, Player controller,
                      Mode mode, double radius) {
        this.plugin          = plugin;
        this.song            = song;
        this.controller      = controller;
        this.mode            = mode;
        this.radius          = radius;
        this.tempoMultiplier = song.getTempoMultiplier();
        this.pitchOffset     = song.getPitchOffset();
        this.looping         = song.isLooping();
    }

    public void setOnFinish(Runnable r)          { this.onFinish = r; }
    public void setSustained(boolean sustained)  { this.sustained = sustained; }

    // ── control ───────────────────────────────────────────────────────────────

    public void start() {
        startedAtMs = System.currentTimeMillis();
        scheduleFrom(0);
    }

    public void stop() {
        stopped = true;
        cancelTasks();
        stopModded();
    }

    /**
     * If this player has the client mod, route them to client-side playback (full pitch range +
     * their own instruments/soundfonts) instead of note-block sound. Returns true if they're modded
     * (and therefore should NOT also receive the note-block sound).
     */
    private boolean routeModded(org.bukkit.entity.Player p) {
        java.util.UUID id = p.getUniqueId();
        if (plugin.getModHandler() == null || !plugin.getModHandler().hasMod(id)) return false;
        if (notifiedMod.add(id)) {
            // sync the client to the song's current position
            long startEpoch = System.currentTimeMillis() - getElapsedMs();
            plugin.getModHandler().sendNowPlaying(p, song, startEpoch, false, mode == Mode.BROADCAST);
            plugin.getModHandler().setClientPlaying(id, song, startEpoch); // keep server state accurate
        }
        return true;
    }

    private void clientStoppedFor(java.util.UUID id) {
        if (plugin.getModHandler() != null) plugin.getModHandler().clearClientPlaying(id);
    }

    /** Tell every routed modded client to stop, and forget them. */
    private void stopModded() {
        if (notifiedMod.isEmpty()) return;
        for (java.util.UUID id : notifiedMod) {
            org.bukkit.entity.Player p = plugin.getServer().getPlayer(id);
            if (p != null && plugin.getModHandler() != null) plugin.getModHandler().sendPlaybackStop(p);
            clientStoppedFor(id);
        }
        notifiedMod.clear();
    }

    /** RADIUS mode: start modded players who entered the radius (synced), stop those who left. */
    private void updateRadiusAudience() {
        if (plugin.getModHandler() == null) return;
        Location src = controller.getLocation();
        if (src.getWorld() == null) return;
        double r2 = radius * radius;
        for (java.util.UUID id : notifiedMod) {
            org.bukkit.entity.Player p = plugin.getServer().getPlayer(id);
            if (p == null || p.getWorld() != src.getWorld()
                    || p.getLocation().distanceSquared(src) > r2) {
                if (p != null) plugin.getModHandler().sendPlaybackStop(p);
                notifiedMod.remove(id);
                clientStoppedFor(id);
            }
        }
        for (org.bukkit.entity.Player p : src.getWorld().getPlayers())
            if (p.getLocation().distanceSquared(src) <= r2)
                routeModded(p);
    }

    public void pause() {
        if (paused || stopped) return;
        paused = true;
        pausedElapsedMs += System.currentTimeMillis() - startedAtMs;
        cancelTasks();
        stopModded(); // modded clients stop now; they're re-synced on resume
    }

    public void resume() {
        if (!paused || stopped) return;
        paused = false;
        startedAtMs = System.currentTimeMillis();
        scheduleFrom(pausedElapsedMs / 50L);
    }

    // ── accessors ─────────────────────────────────────────────────────────────

    public boolean isStopped()     { return stopped; }
    public boolean isPaused()      { return paused; }
    public boolean isSustained()   { return sustained; }
    public Song    getSong()       { return song; }
    public Player  getController() { return controller; }
    public Mode    getMode()       { return mode; }

    public void setTempoMultiplier(float m) { this.tempoMultiplier = m; }
    public void setPitchOffset(int s)       { this.pitchOffset = s; }
    public void setLooping(boolean l)       { this.looping = l; }

    public long getElapsedMs() {
        if (stopped) return 0;
        if (paused)  return pausedElapsedMs;
        return pausedElapsedMs + (System.currentTimeMillis() - startedAtMs);
    }

    public long getDurationMs() {
        return (long)(song.getDurationTicks() * 50L / tempoMultiplier);
    }

    // ── scheduling ────────────────────────────────────────────────────────────

    private void scheduleFrom(long fromTick) {
        if (stopped) return;

        // Build tick → events map (CPU only, no I/O)
        TreeMap<Long, List<NoteEvent>> timeline = new TreeMap<>();
        for (Track track : song.getTracks()) {
            if (track.isMuted()) continue;
            int trackTranspose = track.getTransposeOffset();
            for (Note note : track.getNotes()) {
                long adjTick = Math.max(1L, Math.round(note.getTick() / (double) tempoMultiplier));
                timeline.computeIfAbsent(adjTick, k -> new ArrayList<>())
                        .add(new NoteEvent(track, note, trackTranspose));
            }
        }
        if (timeline.isEmpty()) return;

        final long songEnd = timeline.lastKey() + 20;
        // Use array so lambda can write to it
        final long[] tickPtr = {fromTick};

        // ONE repeating task instead of thousands of individual runTaskLater calls
        BukkitTask pump = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (stopped) return;
            if (paused)  return;
            if (!controller.isOnline()) { stop(); return; }

            long tick = tickPtr[0]++;

            if (tick > songEnd) {
                if (looping) {
                    pausedElapsedMs = 0;
                    startedAtMs     = System.currentTimeMillis();
                    tickPtr[0]      = 0;
                    notifiedMod.clear(); // re-notify modded clients so their playback loops too
                } else {
                    stopped = true;
                    cancelTasks();
                    if (onFinish != null) onFinish.run();
                    else plugin.getPlaybackEngine().notifyStopped(controller.getUniqueId());
                }
                return;
            }

            // Keep modded listeners in sync with the broadcast radius:
            // walk in -> start (synced to current spot), walk out -> stop.
            if (mode == Mode.RADIUS && tick % 10 == 0) updateRadiusAudience();

            List<NoteEvent> events = timeline.get(tick);
            if (events == null) return;

            Location src = controller.getLocation();

            if (sustained) {
                for (NoteEvent ev : events) playNote(ev, src);
                for (int rt = SUSTAIN_RETRIGGER_TICKS; rt < SUSTAIN_WINDOW_TICKS;
                        rt += SUSTAIN_RETRIGGER_TICKS) {
                    final List<NoteEvent> evCopy = List.copyOf(events);
                    BukkitTask st = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                        if (stopped || paused) return;
                        Location s2 = controller.getLocation();
                        for (NoteEvent ev : evCopy) playNote(ev, s2);
                    }, rt);
                    tasks.add(st);
                }
            } else {
                for (NoteEvent ev : events) playNote(ev, src);
            }
        }, 1L, 1L);

        tasks.add(pump);
    }

    private void cancelTasks() {
        for (BukkitTask t : tasks) { try { t.cancel(); } catch (Exception ignored) {} }
        tasks.clear();
    }

    // ── note playback ─────────────────────────────────────────────────────────

    private record NoteEvent(Track track, Note note, int trackTranspose) {}

    private void playNote(NoteEvent ev, Location src) {
        Track track = ev.track();
        com.midicraft.data.Note note = ev.note();
        int pitch = note.getPitch() + ev.trackTranspose() + pitchOffset;
        // Note blocks only span two octaves: fold anything outside by octaves (keeps the note's name)
        while (pitch < 0)  pitch += 12;
        while (pitch > 24) pitch -= 12;

        // pitch 0=F#3(0.5x), 12=F#4(1.0x), 24=F#5(2.0x)
        // Formula: 2^((pitch-12)/12)
        float pitchMult = (float) Math.pow(2.0, (pitch - 12) / 12.0);
        float vol       = Math.max(0.01f, Math.min(1f, note.getVelocity() * track.getVolume()));
        org.bukkit.Sound sound = track.getInstrument().getSound();

        switch (mode) {
            case SELF -> {
                if (!routeModded(controller))
                    controller.playSound(controller.getLocation(), sound,
                            org.bukkit.SoundCategory.RECORDS, vol, pitchMult);
            }
            case RADIUS -> {
                double r2 = radius * radius;
                if (src.getWorld() != null)
                    for (org.bukkit.entity.Player p : src.getWorld().getPlayers())
                        if (p.getLocation().distanceSquared(src) <= r2 && !routeModded(p))
                            p.playSound(src, sound, org.bukkit.SoundCategory.RECORDS, vol, pitchMult);
            }
            case BROADCAST -> {
                if (controller.getWorld() != null)
                    for (org.bukkit.entity.Player p : controller.getWorld().getPlayers())
                        if (!routeModded(p))
                            p.playSound(controller.getLocation(), sound,
                                    org.bukkit.SoundCategory.RECORDS, vol, pitchMult);
            }
        }
    }
}
