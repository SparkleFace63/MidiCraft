package com.midicraft.data;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class Playlist {

    private final UUID   id;
    private String       name;
    private final UUID   authorUuid;
    private final String authorName;
    private String       description;
    private String       block;       // Material name for the icon
    private final long   createdAt;
    private long         updatedAt;
    private int          playCount;
    private int          likes;
    private boolean      isPublic;
    private boolean      isSystem;     // true for "Liked Songs" etc.
    private int          songCount;   // cached from DB query
    private final List<UUID> songIds = new ArrayList<>();

    /** New playlist. */
    public Playlist(String name, UUID authorUuid, String authorName, String block) {
        this(UUID.randomUUID(), name, authorUuid, authorName, "", block,
             System.currentTimeMillis(), System.currentTimeMillis(), 0, 0, true, 0);
    }

    /** Full constructor — used when loading from DB. */
    public Playlist(UUID id, String name, UUID authorUuid, String authorName,
                    String description, String block, long createdAt, long updatedAt,
                    int playCount, int likes, boolean isPublic, int songCount) {
        this.id          = id;
        this.name        = name;
        this.authorUuid  = authorUuid;
        this.authorName  = authorName;
        this.description = description;
        this.block       = block;
        this.createdAt   = createdAt;
        this.updatedAt   = updatedAt;
        this.playCount   = playCount;
        this.likes       = likes;
        this.isPublic    = isPublic;
        this.songCount   = songCount;
    }

    public Material getMaterial() {
        try { return Material.valueOf(block); }
        catch (IllegalArgumentException e) { return Material.JUKEBOX; }
    }

    // getters
    public UUID         getId()          { return id; }
    public String       getName()        { return name; }
    public UUID         getAuthorUuid()  { return authorUuid; }
    public String       getAuthorName()  { return authorName; }
    public String       getDescription() { return description; }
    public String       getBlock()       { return block; }
    public long         getCreatedAt()   { return createdAt; }
    public long         getUpdatedAt()   { return updatedAt; }
    public int          getPlayCount()   { return playCount; }
    public int          getLikes()       { return likes; }
    public boolean      isPublic()       { return isPublic; }
    public boolean      isSystem()       { return isSystem; }
    public int          getSongCount()   { return songCount; }
    public List<UUID>   getSongIds()     { return songIds; }

    // setters
    public void setName(String name)           { this.name        = name; }
    public void setDescription(String desc)    { this.description = desc; }
    public void setBlock(String block)         { this.block       = block; }
    public void setUpdatedAt(long ts)          { this.updatedAt   = ts; }
    public void setPublic(boolean pub)         { this.isPublic    = pub; }
    public void setLikes(int likes)            { this.likes       = likes; }
    public void setSystem(boolean system)      { this.isSystem    = system; }
    public void setSongCount(int n)            { this.songCount   = n; }
    public void incrementPlayCount()           { this.playCount++; }
}
