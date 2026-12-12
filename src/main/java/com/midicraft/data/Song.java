package com.midicraft.data;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The top-level song container stored in the public database. */
public class Song {

    private final UUID   id;
    private String       name;
    private final UUID   authorUuid;
    private final String authorName;
    private String       description;
    private final long   createdAt;
    private long         updatedAt;
    private int          playCount;
    private int          likes;
    private boolean      isPublic;
    private float        tempoMultiplier; // 0.1–5.0
    private int          pitchOffset;     // semitones, −12 to +12
    private boolean      looping;
    private String       block;       // Material name for browser icon
    private final List<Track> tracks = new ArrayList<>();
    /** Length saved in the database, for songs loaded without their notes (lists). */
    private long storedDurationTicks = 0;

    // ── constructors ─────────────────────────────────────────────────────────

    /** Create a brand-new song. */
    public Song(String name, UUID authorUuid, String authorName) {
        this(UUID.randomUUID(), name, authorUuid, authorName,
             "", System.currentTimeMillis(), System.currentTimeMillis(),
             0, 0, true, 1.0f, 0, false, "MUSIC_DISC_CAT");
    }

    /** Full constructor used when loading from the database. */
    public Song(UUID id, String name, UUID authorUuid, String authorName,
                String description, long createdAt, long updatedAt,
                int playCount, int likes, boolean isPublic,
                float tempoMultiplier, int pitchOffset, boolean looping, String block) {
        this.id              = id;
        this.name            = name;
        this.authorUuid      = authorUuid;
        this.authorName      = authorName;
        this.description     = description;
        this.createdAt       = createdAt;
        this.updatedAt       = updatedAt;
        this.playCount       = playCount;
        this.likes           = likes;
        this.isPublic        = isPublic;
        this.tempoMultiplier = clampTempo(tempoMultiplier);
        this.pitchOffset     = clampPitch(pitchOffset);
        this.looping         = looping;
        this.block           = block != null ? block : "MUSIC_DISC_CAT";
    }

    // ── track helpers ────────────────────────────────────────────────────────

    public void  addTrack(Track t)          { tracks.add(t); }


    public void setStoredDurationTicks(long ticks) { this.storedDurationTicks = Math.max(0, ticks); }

    /** Duration in Minecraft ticks (last note tick + 1 second padding). */
    public long getDurationTicks() {
        if (tracks.isEmpty() && storedDurationTicks > 0) return storedDurationTicks; // metadata-only load
        long max = 0;
        for (Track t : tracks)
            for (Note n : t.getNotes())
                if (n.getTick() > max) max = n.getTick();
        return max + 20;
    }

    public int totalNoteCount() {
        return tracks.stream().mapToInt(t -> t.getNotes().size()).sum();
    }

    // ── accessors ────────────────────────────────────────────────────────────

    public UUID        getId()              { return id; }
    public String      getName()            { return name; }
    public UUID        getAuthorUuid()      { return authorUuid; }
    public String      getAuthorName()      { return authorName; }
    public String      getDescription()     { return description; }
    public long        getCreatedAt()       { return createdAt; }
    public long        getUpdatedAt()       { return updatedAt; }
    public int         getPlayCount()       { return playCount; }
    public int         getLikes()           { return likes; }
    public boolean     isPublic()           { return isPublic; }
    public float       getTempoMultiplier() { return tempoMultiplier; }
    public int         getPitchOffset()     { return pitchOffset; }
    public boolean     isLooping()          { return looping; }
    public String      getBlock()           { return block != null ? block : "MUSIC_DISC_CAT"; }
    public List<Track> getTracks()          { return tracks; }

    public void setName(String name)                     { this.name            = name; }
    public void setDescription(String desc)              { this.description     = desc; }
    public void setUpdatedAt(long ts)                    { this.updatedAt       = ts; }
    public void setPublic(boolean pub)                   { this.isPublic        = pub; }
    public void setBlock(String block)                   { this.block           = block; }
    public void setTempoMultiplier(float m)              { this.tempoMultiplier = clampTempo(m); }
    public void setPitchOffset(int semitones)            { this.pitchOffset     = clampPitch(semitones); }
    public void setLooping(boolean looping)              { this.looping         = looping; }
    public void setLikes(int likes)                      { this.likes           = likes; }
    public void incrementPlayCount()                     { this.playCount++; }

    private static float clampTempo(float t) { return Math.max(0.1f, Math.min(5.0f, t)); }
    private static int   clampPitch(int p)   { return Math.max(-12, Math.min(12, p)); }
}
