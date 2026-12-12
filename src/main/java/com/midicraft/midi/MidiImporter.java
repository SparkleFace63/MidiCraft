package com.midicraft.midi;

import com.midicraft.data.*;

import javax.sound.midi.*;
import java.io.File;
import java.util.*;

public class MidiImporter {

    public static int  MAX_TRACKS         = 32;
    public static int  MAX_NOTES          = 100_000;
    public static long MAX_DURATION_TICKS = 36_000L;

    public static Song importMidi(File file, String songName,
                                  UUID authorUuid, String authorName) throws Exception {
        Sequence sequence = MidiSystem.getSequence(file);

        if (sequence.getDivisionType() != Sequence.PPQ)
            throw new IllegalArgumentException(
                "Only PPQ (tempo-based) MIDI files are supported.");

        int ppq = sequence.getResolution();

        // ── Pass 1: Build tempo map ───────────────────────────────────────────
        TreeMap<Long, Long> tempoMap = new TreeMap<>();
        tempoMap.put(0L, 500_000L);
        for (javax.sound.midi.Track t : sequence.getTracks()) {
            for (int i = 0; i < t.size(); i++) {
                MidiEvent ev = t.get(i);
                if (ev.getMessage() instanceof MetaMessage meta && meta.getType() == 0x51) {
                    byte[] d = meta.getData();
                    long tempo = ((d[0] & 0xFF) << 16) | ((d[1] & 0xFF) << 8) | (d[2] & 0xFF);
                    tempoMap.put(ev.getTick(), tempo);
                }
            }
        }

        // ── Pass 2: Collect notes as raw MIDI data ────────────────────────────
        // Store as [mcTick, rawMidiNote, velocityInt] — NO Note objects yet
        // because Note.pitch clamps to 0-24 and we need raw MIDI notes for
        // whole-track transposition.
        Song song = new Song(songName, authorUuid, authorName);
        int[] channelProgram = new int[16];
        Map<Integer, com.midicraft.data.Track>   channelTrack = new LinkedHashMap<>();
        // parallel map: track → list of raw [tick, midiNote, velocity*127]
        Map<com.midicraft.data.Track, List<long[]>> rawNotes  = new LinkedHashMap<>();

        int totalNotes = 0;

        // Names the file gives its tracks (optional free text, e.g. "Vocal Guide"), per channel.
        // Used only for display; a channel shared by differently named tracks gets none.
        Map<Integer, String> channelLabel = new HashMap<>();
        Set<Integer> conflicting = new HashSet<>();
        for (javax.sound.midi.Track midiTrack : sequence.getTracks()) {
            String label = null; Set<Integer> chs = new HashSet<>();
            for (int i = 0; i < midiTrack.size(); i++) {
                MidiMessage m = midiTrack.get(i).getMessage();
                if (label == null && m instanceof MetaMessage meta && meta.getType() == 0x03)
                    label = cleanLabel(new String(meta.getData(), java.nio.charset.StandardCharsets.ISO_8859_1));
                if (m instanceof ShortMessage sm && sm.getCommand() == ShortMessage.NOTE_ON) chs.add(sm.getChannel());
            }
            if (label == null) continue;
            for (int ch : chs) {
                String prev = channelLabel.putIfAbsent(ch, label);
                if (prev != null && !prev.equals(label)) conflicting.add(ch);
            }
        }
        conflicting.forEach(channelLabel::remove);

        // Read every track's events in time order, so an instrument change applies from the moment it
        // happens (not from wherever its track sits in the file). At the same tick: instrument changes first.
        List<MidiEvent> events = new ArrayList<>();
        for (javax.sound.midi.Track midiTrack : sequence.getTracks())
            for (int i = 0; i < midiTrack.size(); i++)
                if (midiTrack.get(i).getMessage() instanceof ShortMessage) events.add(midiTrack.get(i));
        events.sort(Comparator.comparingLong(MidiEvent::getTick).thenComparingInt(e ->
            ((ShortMessage) e.getMessage()).getCommand() == ShortMessage.PROGRAM_CHANGE ? 0 : 1));

        {
            for (MidiEvent ev : events) {
                ShortMessage sm = (ShortMessage) ev.getMessage();

                int  channel = sm.getChannel();
                long mcTick  = midiTickToMcTick(ev.getTick(), ppq, tempoMap);

                if (mcTick > MAX_DURATION_TICKS)
                    throw new IllegalArgumentException(
                        "MIDI file exceeds maximum allowed duration. Trim it before importing.");

                switch (sm.getCommand()) {
                    case ShortMessage.PROGRAM_CHANGE ->
                        channelProgram[channel] = sm.getData1();

                    case ShortMessage.NOTE_ON -> {
                        int midiNote = sm.getData1();
                        int velocity = sm.getData2();
                        if (velocity == 0) break; // NOTE_ON vel=0 = NOTE_OFF per MIDI spec

                        if (totalNotes >= MAX_NOTES)
                            throw new IllegalArgumentException(
                                "MIDI file exceeds " + MAX_NOTES + " notes.");

                        // Drums (channel 10) are split by sound: kick, snare, hi-hat... (keys 100+)
                        McInstrument drum = (channel == 9) ? McInstrument.fromPercussion(midiNote) : null;
                        int trackKey = (drum != null) ? 100 + drum.ordinal() : channel;
                        if (!channelTrack.containsKey(trackKey)
                                && channelTrack.size() >= MAX_TRACKS) break;

                        com.midicraft.data.Track track = channelTrack.computeIfAbsent(trackKey, k -> {
                            McInstrument inst = (drum != null)
                                    ? drum
                                    : McInstrument.fromMidiProgram(channelProgram[channel]);
                            String tName = (drum != null) ? McInstrument.drumTrackName(drum)
                                    : "Ch " + (channel + 1) + " – "
                                      + channelLabel.getOrDefault(channel, inst.getDisplayName());
                            com.midicraft.data.Track t = new com.midicraft.data.Track(
                                    song.getId(), tName, inst);
                            song.addTrack(t);
                            rawNotes.put(t, new ArrayList<>());
                            return t;
                        });

                        rawNotes.get(track).add(new long[]{mcTick, midiNote, velocity});
                        totalNotes++;
                    }
                }
            }
        }

        // List tracks by channel (Ch 1, Ch 2, ...), drum tracks last, instead of by first note
        Map<com.midicraft.data.Track, Integer> order = new HashMap<>();
        channelTrack.forEach((k, t) -> order.put(t, k));
        song.getTracks().sort(Comparator.comparingInt(t -> order.getOrDefault(t, Integer.MAX_VALUE)));

        // ── Pass 3: Whole-track transposition then create Note objects ────────
        for (com.midicraft.data.Track track : song.getTracks()) {
            List<long[]> notes = rawNotes.getOrDefault(track, Collections.emptyList());
            if (notes.isEmpty()) continue;

            if (track.getName().startsWith("Drums")) {
                // Percussion: fixed pitch 12 (middle)
                for (long[] raw : notes) {
                    track.addNote(new Note(raw[0], 12, raw[2] / 127.0f));
                }
                continue;
            }

            // Find the octave shift that leaves the fewest notes outside this instrument's two-octave
            // range (bass sits two octaves below the harp, bells two above...). Ties: smallest shift.
            int lo = track.getInstrument().lowestMidiNote(), hi = lo + 24;
            int bestShift  = 0;
            int bestOOR    = Integer.MAX_VALUE;
            for (int shift : new int[]{0, -12, 12, -24, 24, -36, 36, -48, 48}) {
                int oor = 0;
                for (long[] raw : notes) {
                    int shifted = (int) raw[1] + shift;
                    if (shifted < lo || shifted > hi) oor++;
                }
                if (oor < bestOOR) { bestOOR = oor; bestShift = shift; }
            }

            // Apply shift and create Note objects
            for (long[] raw : notes) {
                int midi = (int) raw[1] + bestShift;
                // Fold any remaining out-of-range notes by octaves
                while (midi < lo) midi += 12;
                while (midi > hi) midi -= 12;
                int pitch = midi - lo; // 0-24
                track.addNote(new Note(raw[0], pitch, raw[2] / 127.0f));
            }
        }

        song.getTracks().removeIf(t -> t.getNotes().isEmpty());

        if (song.getTracks().isEmpty())
            throw new IllegalStateException("No audible notes found in the MIDI file.");

        return song;
    }

    /** Tidies a track name from the file; null if empty or just "Track 3"-style filler. */
    static String cleanLabel(String raw) {
        String t = raw.replaceAll("[\\p{Cntrl}]", "").trim();
        if (t.isEmpty() || t.matches("(?i)(track|channel|ch)\\s*\\d*")) return null;
        return t.length() > 32 ? t.substring(0, 32).trim() : t;
    }

    static long midiTickToMcTick(long midiTick, int ppq, TreeMap<Long, Long> tempoMap) {
        double realTimeMicros = 0.0;
        long   prevMidiTick   = 0;
        long   currentTempo   = 500_000L;
        for (Map.Entry<Long, Long> entry : tempoMap.entrySet()) {
            long changeTick = entry.getKey();
            if (changeTick >= midiTick) break;
            realTimeMicros += (changeTick - prevMidiTick) * (currentTempo / (double) ppq);
            prevMidiTick    = changeTick;
            currentTempo    = entry.getValue();
        }
        realTimeMicros += (midiTick - prevMidiTick) * (currentTempo / (double) ppq);
        return Math.round(realTimeMicros / 50_000.0); // nearest 50 ms tick, not always the earlier one
    }
}
