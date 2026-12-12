package com.midicraft.data;

/**
 * A single note event inside a Track.
 *
 * <p>Minecraft note blocks cover exactly 25 semitones, pitch index 0-24. Where that sits depends on
 * the instrument (see McInstrument.lowestMidiNote): F#3-F#5 for the harp, two octaves lower for bass.
 *
 * <p>MIDI note → MC pitch conversion:
 * <ul>
 *   <li>pitch = MIDI note - instrument's lowest note</li>
 *   <li>Notes outside that range are octave-shifted into it.</li>
 * </ul>
 */
public class Note {

    private long  tick;      // Minecraft tick offset from song start (50 ms / tick)
    private int   pitch;     // 0–24  (F#3 → F#5)
    private float velocity;  // 0.0–1.0

    public Note(long tick, int pitch, float velocity) {
        this.tick     = tick;
        this.pitch    = clampPitch(pitch);
        this.velocity = clamp01(velocity);
    }

    // ── accessors ────────────────────────────────────────────────────────────

    public long  getTick()     { return tick; }
    public int   getPitch()    { return pitch; }
    public float getVelocity() { return velocity; }



    // ── static helpers ───────────────────────────────────────────────────────


    private static int   clampPitch(int p) { return Math.max(0, Math.min(24, p)); }
    private static float clamp01(float v)  { return Math.max(0f, Math.min(1f, v)); }
}
