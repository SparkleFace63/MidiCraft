package com.midicraft.midi;

import com.midicraft.data.Note;
import com.midicraft.data.Song;

import javax.sound.midi.*;
import java.io.*;

/**
 * Converts a decomposed {@link Song} back into a Standard MIDI File (SMF).
 *
 * This is used in two places:
 *  1. When the client mod requests a song that was imported before file storage
 *     was added — we reconstruct a .mid from the decomposed data.
 *  2. As a fallback whenever the original .mid file is missing from disk.
 *
 * The exported .mid will not be identical to the original (tempo events,
 * CC messages, pitch bend etc. were discarded on import) but it will be
 * musically correct.
 */
public class MidiExporter {

    /** Resolution: 480 ticks per beat at 120 BPM → 1 MC tick ≈ 5 MIDI ticks. */
    private static final int PPQ           = 480;
    private static final int TEMPO_US      = 500_000; // 120 BPM
    private static final int MC_TICK_RATIO = 10;      // 480/10 = 48 MIDI ticks per MC tick
    private static final int NOTE_LEN      = 48;      // default note-off offset in MIDI ticks

    /**
     * Export a fully loaded Song (with tracks and notes) to raw .mid bytes.
     * The Song must have its tracks and notes populated (call loadSong, not just metadata).
     */
    /**
     * True if a .mid looks like this class wrote it (rebuilt from stored notes, not the original upload):
     * every note starts on a 48-tick grid and lasts exactly NOTE_LEN. Real songs essentially never do.
     */
    public static boolean looksExported(java.io.File file) {
        try {
            Sequence seq = javax.sound.midi.MidiSystem.getSequence(file);
            if (seq.getResolution() != PPQ) return false;
            int notes = 0;
            for (javax.sound.midi.Track t : seq.getTracks()) {
                java.util.Map<Integer, Long> on = new java.util.HashMap<>();
                for (int i = 0; i < t.size(); i++) {
                    if (!(t.get(i).getMessage() instanceof ShortMessage sm)) continue;
                    long tick = t.get(i).getTick();
                    int key = sm.getChannel() << 7 | sm.getData1();
                    if (sm.getCommand() == ShortMessage.NOTE_ON && sm.getData2() > 0) {
                        if (tick % (PPQ / MC_TICK_RATIO) != 0) return false;
                        on.put(key, tick); notes++;
                    } else if (sm.getCommand() == ShortMessage.NOTE_OFF
                            || (sm.getCommand() == ShortMessage.NOTE_ON && sm.getData2() == 0)) {
                        Long start = on.remove(key);
                        if (start != null && tick - start != NOTE_LEN) return false;
                    }
                }
            }
            return notes > 0;
        } catch (Exception e) { return false; }
    }

    public static byte[] export(Song song) throws Exception {
        Sequence sequence = new Sequence(Sequence.PPQ, PPQ);

        // Track 0: tempo + song name
        javax.sound.midi.Track meta = sequence.createTrack();
        byte[] tempoBytes = {
            (byte)((TEMPO_US >> 16) & 0xFF),
            (byte)((TEMPO_US >>  8) & 0xFF),
            (byte)( TEMPO_US        & 0xFF)
        };
        meta.add(new MidiEvent(new MetaMessage(0x51, tempoBytes, 3), 0));

        // Track name
        byte[] nameBytes = song.getName().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        meta.add(new MidiEvent(new MetaMessage(0x03, nameBytes, nameBytes.length), 0));

        // End of track
        meta.add(new MidiEvent(new MetaMessage(0x2F, new byte[0], 0), 0));

        // One MIDI track per Song track
        int trackIndex = 0;
        for (com.midicraft.data.Track t : song.getTracks()) {
            if (t.getNotes().isEmpty()) continue;

            javax.sound.midi.Track midiTrack = sequence.createTrack();

            // Each track gets its own MIDI channel so importers (and the client mod)
            // can tell them apart. Skip channel 9 (GM percussion). Caps at 16 tracks.
            int channel = trackIndex < 9 ? trackIndex : trackIndex + 1;
            if (channel > 15) channel = 15;
            trackIndex++;

            // Track name
            byte[] tNameBytes = t.getName().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            midiTrack.add(new MidiEvent(new MetaMessage(0x03, tNameBytes, tNameBytes.length), 0));

            // Program change — canonical McInstrument -> GM program (round-trips exactly)
            int program = t.getInstrument().toGmProgram();
            midiTrack.add(new MidiEvent(
                new ShortMessage(ShortMessage.PROGRAM_CHANGE, channel, program, 0), 0));

            // Notes — convert MC pitch (0-24) back to a MIDI note in the instrument's own range
            for (Note note : t.getNotes()) {
                int midiNote  = t.getInstrument().lowestMidiNote() + note.getPitch() + t.getTransposeOffset();
                // Clamp to valid MIDI range
                midiNote      = Math.max(0, Math.min(127, midiNote));
                int velocity  = Math.max(1, Math.min(127, Math.round(note.getVelocity() * 127)));
                long midiTick = note.getTick() * PPQ / MC_TICK_RATIO;

                midiTrack.add(new MidiEvent(
                    new ShortMessage(ShortMessage.NOTE_ON,  channel, midiNote, velocity), midiTick));
                midiTrack.add(new MidiEvent(
                    new ShortMessage(ShortMessage.NOTE_OFF, channel, midiNote, 0), midiTick + NOTE_LEN));
            }

            // End of track
            long lastTick = t.getNotes().isEmpty() ? 0
                : t.getNotes().get(t.getNotes().size()-1).getTick() * PPQ / MC_TICK_RATIO + NOTE_LEN + PPQ;
            midiTrack.add(new MidiEvent(new MetaMessage(0x2F, new byte[0], 0), lastTick));
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        MidiSystem.write(sequence, 1, baos);
        return baos.toByteArray();
    }

}