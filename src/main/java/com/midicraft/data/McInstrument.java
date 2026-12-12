package com.midicraft.data;

import org.bukkit.Sound;

/**
 * Maps General MIDI instrument families and percussion notes to
 * Minecraft note-block sounds.
 */
public enum McInstrument {

    HARP        ("Harp",          Sound.BLOCK_NOTE_BLOCK_HARP),
    BASS        ("Bass",          Sound.BLOCK_NOTE_BLOCK_BASS),
    BASS_DRUM   ("Bass Drum",     Sound.BLOCK_NOTE_BLOCK_BASEDRUM),
    SNARE       ("Snare",         Sound.BLOCK_NOTE_BLOCK_SNARE),
    HAT         ("Hi-Hat",        Sound.BLOCK_NOTE_BLOCK_HAT),
    BELL        ("Bell",          Sound.BLOCK_NOTE_BLOCK_BELL),
    FLUTE       ("Flute",         Sound.BLOCK_NOTE_BLOCK_FLUTE),
    CHIME       ("Chime",         Sound.BLOCK_NOTE_BLOCK_CHIME),
    GUITAR      ("Guitar",        Sound.BLOCK_NOTE_BLOCK_GUITAR),
    XYLOPHONE   ("Xylophone",     Sound.BLOCK_NOTE_BLOCK_XYLOPHONE),
    IRON_XYL    ("Iron Xylophone",Sound.BLOCK_NOTE_BLOCK_IRON_XYLOPHONE),
    COW_BELL    ("Cow Bell",      Sound.BLOCK_NOTE_BLOCK_COW_BELL),
    DIDGERIDOO  ("Didgeridoo",    Sound.BLOCK_NOTE_BLOCK_DIDGERIDOO),
    BIT         ("Bit",           Sound.BLOCK_NOTE_BLOCK_BIT),
    BANJO       ("Banjo",         Sound.BLOCK_NOTE_BLOCK_BANJO),
    PLING       ("Pling",         Sound.BLOCK_NOTE_BLOCK_PLING);

    // ── fields ──────────────────────────────────────────────────────────────

    private final String displayName;
    private final Sound  sound;

    McInstrument(String displayName, Sound sound) {
        this.displayName = displayName;
        this.sound       = sound;
    }

    public String getDisplayName() { return displayName; }
    public Sound  getSound()       { return sound; }

    // ── MIDI mappings ────────────────────────────────────────────────────────

    /**
     * Map this instrument to a UNIQUE General MIDI program number.
     *
     * <p>These numbers are the canonical client/server contract: the client mod's
     * {@code Instruments.mcToGm} uses identical values, so every instrument
     * (drums included) survives the editor -> export -> import round-trip exactly.
     */
    public int toGmProgram() {
        return switch (this) {
            case HARP       ->   0; // Acoustic Grand Piano
            case BASS       ->  33; // Electric Bass (finger)
            case BASS_DRUM  -> 116; // Taiko Drum
            case SNARE      -> 115; // Woodblock
            case HAT        -> 114; // Steel Drums
            case BELL       ->   9; // Glockenspiel
            case FLUTE      ->  73; // Flute
            case CHIME      ->  14; // Tubular Bells
            case GUITAR     ->  24; // Acoustic Guitar (nylon)
            case XYLOPHONE  ->  13; // Xylophone
            case IRON_XYL   ->  11; // Vibraphone
            case COW_BELL   -> 112; // Tinkle Bell
            case DIDGERIDOO -> 109; // Bag pipe
            case BIT        ->  80; // Lead 1 (square)
            case BANJO      -> 105; // Banjo
            case PLING      ->   6; // Harpsichord
        };
    }

    /**
     * Map a General MIDI program number (0–127) to the closest McInstrument.
     * Exact matches for our own 16 programs first (perfect round-trip with the
     * client editor), then GM-family ranges for third-party MIDI files.
     * Channel 9 (percussion) should use {@link #fromPercussion(int)} instead.
     */
    public static McInstrument fromMidiProgram(int program) {
        switch (program) {            // exact recognition of our own programs
            case   0: return HARP;
            case  33: return BASS;
            case 116: return BASS_DRUM;
            case 115: return SNARE;
            case 114: return HAT;
            case   9: return BELL;
            case  73: return FLUTE;
            case  14: return CHIME;
            case  24: return GUITAR;
            case  13: return XYLOPHONE;
            case  11: return IRON_XYL;
            case 112: return COW_BELL;
            case 109: return DIDGERIDOO;
            case  80: return BIT;
            case 105: return BANJO;
            case   6: return PLING;
            default:  break;
        }
        if (program <=  7) return HARP;         // Piano
        if (program <= 15) return XYLOPHONE;    // Chromatic Perc
        if (program <= 23) return BELL;         // Organ
        if (program <= 31) return GUITAR;       // Guitar
        if (program <= 39) return BASS;         // Bass
        if (program <= 47) return COW_BELL;     // Strings
        if (program <= 55) return BANJO;        // Ensemble
        if (program <= 63) return IRON_XYL;     // Brass
        if (program <= 71) return FLUTE;        // Reed
        if (program <= 79) return FLUTE;        // Pipe
        if (program <= 87) return BIT;          // Synth Lead
        if (program <= 95) return DIDGERIDOO;   // Synth Pad
        if (program <= 103) return CHIME;       // Synth FX
        if (program <= 111) return DIDGERIDOO;  // Ethnic
        return PLING;                           // Percussive / SFX
    }

    /**
     * Map a General MIDI percussion note (MIDI channel 9) to a drum-like instrument.
     */
    public static McInstrument fromPercussion(int midiNote) {
        return switch (midiNote) {
            // Kicks and low/mid toms
            case 35, 36, 41, 43, 45, 47 -> BASS_DRUM;
            // Hi-hats, cymbals, tambourine, shakers
            case 42, 44, 46, 49, 51, 52, 53, 54, 55, 57, 59, 69, 70, 82 -> HAT;
            case 56 -> COW_BELL;
            // Snares, claps, high toms, everything else
            default -> SNARE;
        };
    }

    /**
     * Lowest MIDI note this instrument's note block plays (pitch 0); its range is two octaves up from
     * here. Minecraft records the instruments in different octaves, e.g. bass two below the harp.
     */
    public int lowestMidiNote() {
        return switch (this) {
            case BASS, DIDGERIDOO       -> 30; // F#1
            case GUITAR                 -> 42; // F#2
            case FLUTE, COW_BELL        -> 66; // F#4
            case BELL, CHIME, XYLOPHONE -> 78; // F#5
            default                     -> 54; // F#3: harp, iron xylophone, bit, banjo, pling
        };
    }

    /** Track name for each drum sound when a drum part is split on import. */
    public static String drumTrackName(McInstrument drum) {
        return switch (drum) {
            case BASS_DRUM -> "Drums: Kick & Toms";
            case HAT       -> "Drums: Hi-hat & Cymbals";
            case COW_BELL  -> "Drums: Cowbell";
            default        -> "Drums: Snare & Claps";
        };
    }
}
