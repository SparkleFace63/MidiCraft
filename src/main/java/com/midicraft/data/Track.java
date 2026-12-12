package com.midicraft.data;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One instrument lane inside a {@link Song}. */
public class Track {

    private final UUID   id;
    private final UUID   songId;
    private String       name;
    private McInstrument instrument;
    private float        volume;   // 0.0–1.0
    private boolean      muted;
    private int          transposeOffset; // semitones, applied at playback time
    private final List<Note> notes = new ArrayList<>();

    // ── constructors ─────────────────────────────────────────────────────────

    /** Create a brand-new track (generates a random UUID). */
    public Track(UUID songId, String name, McInstrument instrument) {
        this(UUID.randomUUID(), songId, name, instrument, 1.0f, false, 0);
    }

    public Track(UUID id, UUID songId, String name, McInstrument instrument,
                 float volume, boolean muted, int transposeOffset) {
        this.id              = id;
        this.songId          = songId;
        this.name            = name;
        this.instrument      = instrument;
        this.volume          = clamp01(volume);
        this.muted           = muted;
        this.transposeOffset = transposeOffset;
    }

    // ── note management ──────────────────────────────────────────────────────

    public void addNote(Note note) { notes.add(note); }

    public void removeNote(long tick, int pitch) {
        notes.removeIf(n -> n.getTick() == tick && n.getPitch() == pitch);
    }

    public boolean hasNote(long tick, int pitch) {
        return notes.stream().anyMatch(n -> n.getTick() == tick && n.getPitch() == pitch);
    }

    // ── accessors ────────────────────────────────────────────────────────────

    public UUID         getId()         { return id; }
    public UUID         getSongId()     { return songId; }
    public String       getName()       { return name; }
    public McInstrument getInstrument() { return instrument; }
    public float        getVolume()     { return volume; }
    public boolean      isMuted()       { return muted; }
    public int          getTransposeOffset() { return transposeOffset; }
    public List<Note>   getNotes()      { return notes; }

    public void setName(String name)              { this.name       = name; }
    public void setInstrument(McInstrument inst)  { this.instrument = inst; }
    public void setVolume(float v)                { this.volume     = clamp01(v); }
    public void setMuted(boolean muted)           { this.muted      = muted; }
    public void setTransposeOffset(int semitones) { this.transposeOffset = Math.max(-12, Math.min(12, semitones)); }

    private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }
}
