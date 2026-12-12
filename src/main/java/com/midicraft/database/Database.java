package com.midicraft.database;

import com.midicraft.MidiCraft;
import com.midicraft.data.*;

import java.io.File;
import java.sql.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.*;
import java.util.logging.Level;

public class Database {

    private final MidiCraft plugin;
    private Connection connection;
    private ExecutorService dbExecutor;

    public Database(MidiCraft plugin) { this.plugin = plugin; }

    // ── lifecycle ─────────────────────────────────────────────────────────────

    public boolean connect() {
        try {
            File dbFile = new File(plugin.getDataFolder(), "midicraft.db");
            connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            applyPragmas();
            createTables();
            applyMigrations();
            dbExecutor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "MidiCraft-DB");
                t.setDaemon(true);
                return t;
            });
            // Schedule periodic WAL checkpoint every 5 minutes
            plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin,
                () -> submitDb(() -> { try (Statement s = connection.createStatement()) { s.execute("PRAGMA wal_checkpoint(TRUNCATE)"); } catch (Exception ignored) {} }),
                6000L, 6000L);
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to connect to SQLite database", e);
            return false;
        }
    }

    public void disconnect() {
        if (dbExecutor != null) { dbExecutor.shutdown(); try { dbExecutor.awaitTermination(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {} }
        try { if (connection != null && !connection.isClosed()) connection.close(); }
        catch (SQLException e) { plugin.getLogger().log(Level.WARNING, "Error closing DB", e); }
    }

    private void applyPragmas() throws SQLException {
        try (Statement s = connection.createStatement()) {
            s.execute("PRAGMA foreign_keys = ON");
            s.execute("PRAGMA journal_mode = WAL");
            s.execute("PRAGMA synchronous = NORMAL");
        }
    }

    /** Applies non-destructive schema migrations for columns added after initial release. */
    private void applyMigrations() {
        try (Statement s = connection.createStatement()) {
            // v2: per-track transpose
            try { s.execute("ALTER TABLE tracks ADD COLUMN transpose_offset INTEGER NOT NULL DEFAULT 0"); } catch (SQLException ignored) {}
            // v2: per-song icon block
            try { s.execute("ALTER TABLE songs ADD COLUMN block TEXT NOT NULL DEFAULT 'MUSIC_DISC_CAT'"); } catch (SQLException ignored) {}
            try { s.execute("ALTER TABLE songs ADD COLUMN file_path TEXT"); } catch (SQLException ignored) {}
            // Removed: unused 'drafts' table (the client mod stores drafts locally). Drop if present.
            try { s.execute("DROP INDEX IF EXISTS idx_drafts_author"); } catch (SQLException ignored) {}
            try { s.execute("DROP TABLE IF EXISTS drafts"); } catch (SQLException ignored) {}
            // v2: playlists is_system flag
            try { s.execute("ALTER TABLE playlists ADD COLUMN is_system INTEGER NOT NULL DEFAULT 0"); } catch (SQLException ignored) {}
            // v3 (1.1.0): store each song's length so song lists can show it without loading notes
            boolean addedDuration = false;
            try { s.execute("ALTER TABLE songs ADD COLUMN duration_ticks INTEGER NOT NULL DEFAULT 0"); addedDuration = true; }
            catch (SQLException ignored) {}
            if (addedDuration) {
                int n = s.executeUpdate("UPDATE songs SET duration_ticks = 20 + COALESCE("
                    + "(SELECT MAX(n.tick) FROM notes n JOIN tracks t ON n.track_id = t.id WHERE t.song_id = songs.id), 0)");
                plugin.getLogger().info("Stored song lengths for " + n + " existing songs.");
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Migration warning (non-fatal): " + e.getMessage());
        }
    }

    private void createTables() throws SQLException {
        try (Statement s = connection.createStatement()) {
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS songs (
                    id               TEXT PRIMARY KEY,
                    name             TEXT    NOT NULL,
                    author_uuid      TEXT    NOT NULL,
                    author_name      TEXT    NOT NULL,
                    description      TEXT    NOT NULL DEFAULT '',
                    created_at       INTEGER NOT NULL,
                    updated_at       INTEGER NOT NULL,
                    play_count       INTEGER NOT NULL DEFAULT 0,
                    likes            INTEGER NOT NULL DEFAULT 0,
                    is_public        INTEGER NOT NULL DEFAULT 1,
                    tempo_multiplier REAL    NOT NULL DEFAULT 1.0,
                    pitch_offset     INTEGER NOT NULL DEFAULT 0,
                    looping          INTEGER NOT NULL DEFAULT 0,
                    block            TEXT    NOT NULL DEFAULT 'MUSIC_DISC_CAT'
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS tracks (
                    id         TEXT PRIMARY KEY,
                    song_id    TEXT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
                    name       TEXT NOT NULL,
                    instrument TEXT NOT NULL,
                    volume           REAL    NOT NULL DEFAULT 1.0,
                    muted            INTEGER NOT NULL DEFAULT 0,
                    transpose_offset INTEGER NOT NULL DEFAULT 0
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS notes (
                    id       INTEGER PRIMARY KEY AUTOINCREMENT,
                    track_id TEXT    NOT NULL REFERENCES tracks(id) ON DELETE CASCADE,
                    tick     INTEGER NOT NULL,
                    pitch    INTEGER NOT NULL,
                    velocity REAL    NOT NULL DEFAULT 1.0
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS likes (
                    player_uuid TEXT NOT NULL,
                    song_id     TEXT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
                    PRIMARY KEY (player_uuid, song_id)
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS playlists (
                    id          TEXT PRIMARY KEY,
                    name        TEXT    NOT NULL,
                    author_uuid TEXT    NOT NULL,
                    author_name TEXT    NOT NULL,
                    description TEXT    NOT NULL DEFAULT '',
                    block       TEXT    NOT NULL DEFAULT 'JUKEBOX',
                    created_at  INTEGER NOT NULL,
                    updated_at  INTEGER NOT NULL,
                    play_count  INTEGER NOT NULL DEFAULT 0,
                    likes       INTEGER NOT NULL DEFAULT 0,
                    is_public   INTEGER NOT NULL DEFAULT 0,
                    is_system   INTEGER NOT NULL DEFAULT 0
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS playlist_songs (
                    playlist_id TEXT    NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                    song_id     TEXT    NOT NULL REFERENCES songs(id)     ON DELETE CASCADE,
                    position    INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (playlist_id, song_id)
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS playlist_likes (
                    player_uuid TEXT NOT NULL,
                    playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                    PRIMARY KEY (player_uuid, playlist_id)
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS submissions (
                    id               TEXT PRIMARY KEY,
                    submitter_uuid   TEXT NOT NULL,
                    submitter_name   TEXT NOT NULL,
                    suggested_name   TEXT NOT NULL,
                    suggested_author TEXT NOT NULL,
                    source_url       TEXT NOT NULL,
                    file_path        TEXT NOT NULL,
                    submitted_at     INTEGER NOT NULL,
                    status           TEXT NOT NULL DEFAULT 'PENDING',
                    reviewed_by      TEXT,
                    review_note      TEXT NOT NULL DEFAULT ''
                )""");
            // Pending messages for offline players (e.g. submission approved/rejected), delivered on next join
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS notifications (
                    id          INTEGER PRIMARY KEY AUTOINCREMENT,
                    player_uuid TEXT NOT NULL,
                    message     TEXT NOT NULL,
                    created_at  INTEGER NOT NULL
                )""");

            // Indexes
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_songs_author  ON songs(author_uuid)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_songs_public  ON songs(is_public, play_count DESC)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_tracks_song   ON tracks(song_id)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_notes_track   ON notes(track_id, tick)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_pl_author     ON playlists(author_uuid)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_pl_public     ON playlists(is_public, play_count DESC)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_pl_songs      ON playlist_songs(playlist_id)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_sub_status    ON submissions(status, submitted_at DESC)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_notif_player  ON notifications(player_uuid)");
        }
    }

    // ── Offline notifications ─────────────────────────────────────────────────

    /** Queue a message (legacy § colour codes allowed) to show the player next time they join. */
    public void queueNotification(java.util.UUID playerUuid, String message) {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO notifications (player_uuid, message, created_at) VALUES (?, ?, ?)")) {
            ps.setString(1, playerUuid.toString());
            ps.setString(2, message);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException e) {
            plugin.getLogger().warning("queueNotification failed: " + e.getMessage());
        }
    }

    /** Fetch and remove all pending messages for a player (oldest first). */
    public java.util.List<String> drainNotifications(java.util.UUID playerUuid) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT message FROM notifications WHERE player_uuid = ? ORDER BY id ASC")) {
            ps.setString(1, playerUuid.toString());
            try (var rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("drainNotifications read failed: " + e.getMessage());
            return out;
        }
        if (!out.isEmpty()) {
            try (PreparedStatement del = connection.prepareStatement(
                    "DELETE FROM notifications WHERE player_uuid = ?")) {
                del.setString(1, playerUuid.toString());
                del.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().warning("drainNotifications delete failed: " + e.getMessage());
            }
        }
        return out;
    }

    // ── Song CRUD ─────────────────────────────────────────────────────────────

    public boolean saveSong(Song song) {
        try {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement ps = connection.prepareStatement("""
                        INSERT INTO songs
                            (id,name,author_uuid,author_name,description,created_at,updated_at,
                             play_count,likes,is_public,tempo_multiplier,pitch_offset,looping,block,duration_ticks)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        ON CONFLICT(id) DO UPDATE SET
                            name=excluded.name, description=excluded.description,
                            author_uuid=excluded.author_uuid, author_name=excluded.author_name,
                            updated_at=excluded.updated_at, is_public=excluded.is_public,
                            tempo_multiplier=excluded.tempo_multiplier,
                            pitch_offset=excluded.pitch_offset, looping=excluded.looping,
                            block=excluded.block, duration_ticks=excluded.duration_ticks""")) {
                    ps.setString(1,  song.getId().toString());
                    ps.setString(2,  song.getName());
                    ps.setString(3,  song.getAuthorUuid().toString());
                    ps.setString(4,  song.getAuthorName());
                    ps.setString(5,  song.getDescription());
                    ps.setLong  (6,  song.getCreatedAt());
                    ps.setLong  (7,  System.currentTimeMillis());
                    ps.setInt   (8,  song.getPlayCount());
                    ps.setInt   (9,  song.getLikes());
                    ps.setInt   (10, song.isPublic() ? 1 : 0);
                    ps.setFloat (11, song.getTempoMultiplier());
                    ps.setInt   (12, song.getPitchOffset());
                    ps.setInt   (13, song.isLooping() ? 1 : 0);
                    ps.setString(14, song.getBlock());
                    ps.setLong  (15, song.getDurationTicks());
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = connection.prepareStatement(
                        "DELETE FROM tracks WHERE song_id = ?")) {
                    ps.setString(1, song.getId().toString()); ps.executeUpdate();
                }
                for (Track track : song.getTracks()) {
                    try (PreparedStatement ps = connection.prepareStatement(
                            "INSERT INTO tracks (id,song_id,name,instrument,volume,muted,transpose_offset) VALUES (?,?,?,?,?,?,?)")) {
                        ps.setString(1, track.getId().toString());
                        ps.setString(2, song.getId().toString());
                        ps.setString(3, track.getName());
                        ps.setString(4, track.getInstrument().name());
                        ps.setFloat (5, track.getVolume());
                        ps.setInt   (6, track.isMuted() ? 1 : 0);
                        ps.setInt   (7, track.getTransposeOffset());
                        ps.executeUpdate();
                    }
                    if (!track.getNotes().isEmpty()) {
                        try (PreparedStatement ps = connection.prepareStatement(
                                "INSERT INTO notes (track_id,tick,pitch,velocity) VALUES (?,?,?,?)")) {
                            for (Note note : track.getNotes()) {
                                ps.setString(1, track.getId().toString());
                                ps.setLong  (2, note.getTick());
                                ps.setInt   (3, note.getPitch());
                                ps.setFloat (4, note.getVelocity());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                    }
                }
                connection.commit();
                return true;
            } catch (SQLException e) { connection.rollback(); throw e; }
            finally { connection.setAutoCommit(true); }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save song", e); return false;
        }
    }

    /** Load song metadata only (no tracks/notes) - fast for list display. */
    public Song loadSongMeta(UUID songId) {
        List<Song> results = querySongs("SELECT * FROM songs WHERE id=?",
            ps -> ps.setString(1, songId.toString()));
        return results.isEmpty() ? null : results.get(0);
    }

    public Song loadSong(UUID songId) {
        try {
            Song song = null;
            try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM songs WHERE id=?")) {
                ps.setString(1, songId.toString());
                ResultSet rs = ps.executeQuery();
                if (rs.next()) song = songFromRow(rs);
            }
            if (song == null) return null;
            loadTracksAndNotes(song);
            return song;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to load song: " + songId, e); return null;
        }
    }

    public boolean deleteSong(UUID songId) {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM songs WHERE id=?")) {
            ps.setString(1, songId.toString()); return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to delete song", e); return false;
        }
    }

    /** Every song id, private ones included (for /midi admin reimport all). */
    public List<UUID> getAllSongIds() {
        List<UUID> ids = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT id FROM songs");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) ids.add(UUID.fromString(rs.getString(1)));
        } catch (SQLException e) { plugin.getLogger().log(Level.SEVERE, "Failed to list songs", e); }
        return ids;
    }

    /** Who imported the song a track belongs to, or null if the track doesn't exist. */
    public UUID getTrackSongAuthor(UUID trackId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT s.author_uuid FROM tracks t JOIN songs s ON s.id = t.song_id WHERE t.id = ?")) {
            ps.setString(1, trackId.toString());
            try (var rs = ps.executeQuery()) {
                return rs.next() ? UUID.fromString(rs.getString(1)) : null;
            }
        } catch (SQLException | IllegalArgumentException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to look up track owner", e); return null;
        }
    }

    /** Rename a song without rewriting its tracks and notes. */
    public boolean setSongName(UUID songId, String newName) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE songs SET name=?, updated_at=? WHERE id=?")) {
            ps.setString(1, newName);
            ps.setLong  (2, System.currentTimeMillis());
            ps.setString(3, songId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to rename song", e); return false;
        }
    }

    /** Update just the display author name on a song (for /midi admin setauthor). UUID stays as the importer. */
    public boolean setSongAuthor(UUID songId, String newAuthorName) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE songs SET author_name=?, updated_at=? WHERE id=?")) {
            ps.setString(1, newAuthorName);
            ps.setLong  (2, System.currentTimeMillis());
            ps.setString(3, songId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to set song author", e); return false;
        }
    }

    /** Update the icon block for a song. */
    public boolean setSongBlock(UUID songId, String block) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE songs SET block=?, updated_at=? WHERE id=?")) {
            ps.setString(1, block);
            ps.setLong  (2, System.currentTimeMillis());
            ps.setString(3, songId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to set song block", e); return false;
        }
    }

    /** Store the path of the raw .mid file for a song (used by the client mod). */
    public boolean setSongFilePath(UUID songId, String filePath) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE songs SET file_path=? WHERE id=?")) {
            ps.setString(1, filePath);
            ps.setString(2, songId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to set song file path", e); return false;
        }
    }

    /** Get the raw .mid file path for a song, or null if not stored. */
    public String getSongFilePath(UUID songId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT file_path FROM songs WHERE id=?")) {
            ps.setString(1, songId.toString());
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return rs.getString("file_path");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to get song file path", e);
        }
        return null;
    }

    public List<Song> searchSongs(String query, int limit, int offset) {
        String like = "%" + query.toLowerCase() + "%";
        return querySongs("""
                SELECT * FROM songs WHERE is_public=1
                AND (LOWER(name) LIKE ? OR LOWER(author_name) LIKE ?)
                ORDER BY play_count DESC, likes DESC LIMIT ? OFFSET ?""",
                ps -> { ps.setString(1,like); ps.setString(2,like); ps.setInt(3,limit); ps.setInt(4,offset); });
    }

    public List<Song> getPopularSongs(int limit, int offset) {
        return querySongs(
                "SELECT * FROM songs WHERE is_public=1 ORDER BY play_count DESC, likes DESC LIMIT ? OFFSET ?",
                ps -> { ps.setInt(1,limit); ps.setInt(2,offset); });
    }

    public List<Song> getSongsByPlayer(UUID playerUuid, boolean includePrivate) {
        String sql = includePrivate
                ? "SELECT * FROM songs WHERE author_uuid=? ORDER BY updated_at DESC"
                : "SELECT * FROM songs WHERE author_uuid=? AND is_public=1 ORDER BY updated_at DESC";
        return querySongs(sql, ps -> ps.setString(1, playerUuid.toString()));
    }

    /** Returns random public songs, avoiding recently played ones. */
    public List<Song> getRandomPublicSongs(int count, Set<UUID> exclude) {
        try {
            String placeholders = exclude.isEmpty() ? ""
                    : " AND id NOT IN (" + String.join(",", Collections.nCopies(exclude.size(), "?")) + ")";
            String sql = "SELECT * FROM songs WHERE is_public=1" + placeholders
                    + " ORDER BY RANDOM() LIMIT ?";
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                int i = 1;
                for (UUID id : exclude) ps.setString(i++, id.toString());
                ps.setInt(i, count);
                ResultSet rs = ps.executeQuery();
                List<Song> results = new ArrayList<>();
                while (rs.next()) results.add(songFromRow(rs));
                return results;
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to get random songs", e);
            return Collections.emptyList();
        }
    }

    public boolean songNameExists(UUID playerUuid, String name) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM songs WHERE author_uuid=? AND LOWER(name)=LOWER(?) LIMIT 1")) {
            ps.setString(1, playerUuid.toString()); ps.setString(2, name);
            return ps.executeQuery().next();
        } catch (SQLException e) { return false; }
    }

    public int getSongCountByPlayer(UUID playerUuid) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT COUNT(*) FROM songs WHERE author_uuid=?")) {
            ps.setString(1, playerUuid.toString());
            ResultSet rs = ps.executeQuery(); return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) { return 0; }
    }

    public void incrementPlayCount(UUID songId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE songs SET play_count=play_count+1 WHERE id=?")) {
            ps.setString(1, songId.toString()); ps.executeUpdate();
        } catch (SQLException e) { plugin.getLogger().log(Level.WARNING, "Failed to increment play count", e); }
    }

    // ── Likes (synced with Liked Songs playlist) ──────────────────────────────

    /**
     * Toggle like on a song. Also adds/removes from the player's
     * "Liked Songs" system playlist. Returns true if now liked.
     */
    public boolean toggleLike(UUID playerUuid, UUID songId, String playerName) {
        try {
            connection.setAutoCommit(false);
            try {
                boolean liked;
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT 1 FROM likes WHERE player_uuid=? AND song_id=?")) {
                    ps.setString(1,playerUuid.toString()); ps.setString(2,songId.toString());
                    liked = ps.executeQuery().next();
                }
                if (liked) {
                    exec("DELETE FROM likes WHERE player_uuid=? AND song_id=?",
                         playerUuid.toString(), songId.toString());
                    exec("UPDATE songs SET likes=MAX(0,likes-1) WHERE id=?", songId.toString());
                } else {
                    exec("INSERT INTO likes(player_uuid,song_id) VALUES(?,?)",
                         playerUuid.toString(), songId.toString());
                    exec("UPDATE songs SET likes=likes+1 WHERE id=?", songId.toString());
                }
                connection.commit();
                // Sync with Liked Songs playlist (outside the song likes transaction)
                UUID likedPlaylistId = getOrCreateLikedPlaylist(playerUuid, playerName);
                if (likedPlaylistId != null) {
                    if (!liked) {
                        addSongToPlaylist(likedPlaylistId, songId);
                    } else {
                        removeSongFromPlaylist(likedPlaylistId, songId);
                    }
                }
                return !liked;
            } catch (SQLException e) { connection.rollback(); throw e; }
            finally { connection.setAutoCommit(true); }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to toggle song like", e); return false;
        }
    }

    public boolean hasLiked(UUID playerUuid, UUID songId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM likes WHERE player_uuid=? AND song_id=?")) {
            ps.setString(1,playerUuid.toString()); ps.setString(2,songId.toString());
            return ps.executeQuery().next();
        } catch (SQLException e) { return false; }
    }

    // ── Liked Songs system playlist ───────────────────────────────────────────

    private static final String LIKED_PLAYLIST_NAME = "Liked Songs";

    /**
     * Gets or creates the "Liked Songs" system playlist for a player.
     * Returns the playlist UUID.
     */
    public UUID getOrCreateLikedPlaylist(UUID playerUuid, String playerName) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT id FROM playlists WHERE author_uuid=? AND is_system=1 AND name=? LIMIT 1")) {
            ps.setString(1, playerUuid.toString());
            ps.setString(2, LIKED_PLAYLIST_NAME);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return UUID.fromString(rs.getString("id"));

            // Create it
            UUID id = UUID.randomUUID();
            long now = System.currentTimeMillis();
            try (PreparedStatement ps2 = connection.prepareStatement("""
                    INSERT INTO playlists
                        (id,name,author_uuid,author_name,description,block,
                         created_at,updated_at,play_count,likes,is_public,is_system)
                    VALUES (?,?,?,?,?,?,?,?,0,0,0,1)""")) {
                ps2.setString(1, id.toString());
                ps2.setString(2, LIKED_PLAYLIST_NAME);
                ps2.setString(3, playerUuid.toString());
                ps2.setString(4, playerName);
                ps2.setString(5, "Songs you've liked");
                ps2.setString(6, "JUKEBOX");
                ps2.setLong  (7, now);
                ps2.setLong  (8, now);
                ps2.executeUpdate();
            }
            return id;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to get/create liked playlist", e);
            return null;
        }
    }

    // ── Playlist CRUD ─────────────────────────────────────────────────────────

    public boolean savePlaylist(Playlist pl) {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO playlists
                    (id,name,author_uuid,author_name,description,block,created_at,updated_at,
                     play_count,likes,is_public,is_system)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,0)
                ON CONFLICT(id) DO UPDATE SET
                    name=excluded.name, description=excluded.description,
                    block=excluded.block, updated_at=excluded.updated_at,
                    is_public=excluded.is_public""")) {
            ps.setString(1,  pl.getId().toString());
            ps.setString(2,  pl.getName());
            ps.setString(3,  pl.getAuthorUuid().toString());
            ps.setString(4,  pl.getAuthorName());
            ps.setString(5,  pl.getDescription());
            ps.setString(6,  pl.getBlock());
            ps.setLong  (7,  pl.getCreatedAt());
            ps.setLong  (8,  System.currentTimeMillis());
            ps.setInt   (9,  pl.getPlayCount());
            ps.setInt   (10, pl.getLikes());
            ps.setInt   (11, pl.isPublic() ? 1 : 0);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save playlist", e); return false;
        }
    }

    public Playlist loadPlaylist(UUID playlistId) {
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT p.*,
                    (SELECT COUNT(*) FROM playlist_songs WHERE playlist_id=p.id) AS song_count
                FROM playlists p WHERE p.id=?""")) {
            ps.setString(1, playlistId.toString());
            ResultSet rs = ps.executeQuery();
            if (!rs.next()) return null;
            Playlist pl = playlistFromRow(rs);
            try (PreparedStatement ps2 = connection.prepareStatement(
                    "SELECT song_id FROM playlist_songs WHERE playlist_id=? ORDER BY position")) {
                ps2.setString(1, playlistId.toString());
                ResultSet rs2 = ps2.executeQuery();
                while (rs2.next()) pl.getSongIds().add(UUID.fromString(rs2.getString("song_id")));
            }
            return pl;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to load playlist", e); return null;
        }
    }

    public boolean updateTrackInstrument(UUID trackId, String instrumentName) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE tracks SET instrument=? WHERE id=?")) {
            ps.setString(1, instrumentName);
            ps.setString(2, trackId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to update track instrument", e); return false;
        }
    }

    public boolean updateTrackVolume(UUID trackId, float volume) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE tracks SET volume=? WHERE id=?")) {
            ps.setFloat(1, Math.max(0f, Math.min(1f, volume)));
            ps.setString(2, trackId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to update track volume", e); return false;
        }
    }

    public boolean updateTrackMuted(UUID trackId, boolean muted) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE tracks SET muted=? WHERE id=?")) {
            ps.setInt(1, muted ? 1 : 0);
            ps.setString(2, trackId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to update track muted", e); return false;
        }
    }

    public boolean updateTrackTranspose(UUID trackId, int semitones) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE tracks SET transpose_offset=? WHERE id=?")) {
            ps.setInt(1, Math.max(-36, Math.min(36, semitones)));
            ps.setString(2, trackId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to update track transpose", e); return false;
        }
    }

    public boolean renamePlaylist(UUID playlistId, String newName) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE playlists SET name=?, updated_at=strftime('%s','now') WHERE id=?")) {
            ps.setString(1, newName);
            ps.setString(2, playlistId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to rename playlist", e); return false;
        }
    }

    public boolean deletePlaylist(UUID playlistId) {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM playlists WHERE id=?")) {
            ps.setString(1, playlistId.toString()); return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to delete playlist", e); return false;
        }
    }

    public List<Playlist> getPlaylistsByPlayer(UUID playerUuid, boolean includePrivate) {
        String sql = """
                SELECT p.*,
                    (SELECT COUNT(*) FROM playlist_songs WHERE playlist_id=p.id) AS song_count
                FROM playlists p WHERE p.author_uuid=?"""
                + (includePrivate ? "" : " AND p.is_public=1")
                + " ORDER BY p.is_system DESC, p.updated_at DESC";
        return queryPlaylists(sql, ps -> ps.setString(1, playerUuid.toString()));
    }

    public List<Playlist> getPopularPlaylists(int limit, int offset) {
        return queryPlaylists("""
                SELECT p.*,
                    (SELECT COUNT(*) FROM playlist_songs WHERE playlist_id=p.id) AS song_count
                FROM playlists p WHERE p.is_public=1
                ORDER BY p.play_count DESC, p.likes DESC LIMIT ? OFFSET ?""",
                ps -> { ps.setInt(1,limit); ps.setInt(2,offset); });
    }

    public List<Playlist> searchPlaylists(String query, int limit, int offset) {
        String like = "%" + query.toLowerCase() + "%";
        return queryPlaylists("""
                SELECT p.*,
                    (SELECT COUNT(*) FROM playlist_songs WHERE playlist_id=p.id) AS song_count
                FROM playlists p
                WHERE p.is_public=1 AND (LOWER(p.name) LIKE ? OR LOWER(p.author_name) LIKE ?)
                ORDER BY p.play_count DESC LIMIT ? OFFSET ?""",
                ps -> { ps.setString(1,like); ps.setString(2,like); ps.setInt(3,limit); ps.setInt(4,offset); });
    }

    public boolean playlistNameExists(UUID playerUuid, String name) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM playlists WHERE author_uuid=? AND LOWER(name)=LOWER(?) LIMIT 1")) {
            ps.setString(1, playerUuid.toString()); ps.setString(2, name);
            return ps.executeQuery().next();
        } catch (SQLException e) { return false; }
    }

    public boolean addSongToPlaylist(UUID playlistId, UUID songId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR IGNORE INTO playlist_songs(playlist_id,song_id,position) " +
                "SELECT ?,?,COALESCE(MAX(position)+1,0) FROM playlist_songs WHERE playlist_id=?")) {
            ps.setString(1, playlistId.toString());
            ps.setString(2, songId.toString());
            ps.setString(3, playlistId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to add song to playlist", e); return false;
        }
    }

    public boolean removeSongFromPlaylist(UUID playlistId, UUID songId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM playlist_songs WHERE playlist_id=? AND song_id=?")) {
            ps.setString(1, playlistId.toString()); ps.setString(2, songId.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to remove song from playlist", e); return false;
        }
    }

    public boolean isSongInPlaylist(UUID playlistId, UUID songId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM playlist_songs WHERE playlist_id=? AND song_id=?")) {
            ps.setString(1, playlistId.toString()); ps.setString(2, songId.toString());
            return ps.executeQuery().next();
        } catch (SQLException e) { return false; }
    }

    public List<Song> getPlaylistSongs(UUID playlistId) {
        List<Song> songs = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT s.* FROM songs s
                JOIN playlist_songs ps ON s.id=ps.song_id
                WHERE ps.playlist_id=? ORDER BY ps.position""")) {
            ps.setString(1, playlistId.toString());
            ResultSet rs = ps.executeQuery();
            while (rs.next()) songs.add(songFromRow(rs));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to load playlist songs", e);
        }
        return songs;
    }

    public void incrementPlaylistPlayCount(UUID playlistId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE playlists SET play_count=play_count+1 WHERE id=?")) {
            ps.setString(1, playlistId.toString()); ps.executeUpdate();
        } catch (SQLException e) { plugin.getLogger().log(Level.WARNING, "Failed to increment playlist count", e); }
    }

    public boolean togglePlaylistLike(UUID playerUuid, UUID playlistId) {
        try {
            connection.setAutoCommit(false);
            try {
                boolean liked;
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT 1 FROM playlist_likes WHERE player_uuid=? AND playlist_id=?")) {
                    ps.setString(1,playerUuid.toString()); ps.setString(2,playlistId.toString());
                    liked = ps.executeQuery().next();
                }
                if (liked) {
                    exec("DELETE FROM playlist_likes WHERE player_uuid=? AND playlist_id=?",
                         playerUuid.toString(), playlistId.toString());
                    exec("UPDATE playlists SET likes=MAX(0,likes-1) WHERE id=?", playlistId.toString());
                } else {
                    exec("INSERT INTO playlist_likes(player_uuid,playlist_id) VALUES(?,?)",
                         playerUuid.toString(), playlistId.toString());
                    exec("UPDATE playlists SET likes=likes+1 WHERE id=?", playlistId.toString());
                }
                connection.commit();
                return !liked;
            } catch (SQLException e) { connection.rollback(); throw e; }
            finally { connection.setAutoCommit(true); }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to toggle playlist like", e); return false;
        }
    }

    public boolean hasLikedPlaylist(UUID playerUuid, UUID playlistId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM playlist_likes WHERE player_uuid=? AND playlist_id=?")) {
            ps.setString(1,playerUuid.toString()); ps.setString(2,playlistId.toString());
            return ps.executeQuery().next();
        } catch (SQLException e) { return false; }
    }

    // ── Submissions ───────────────────────────────────────────────────────────

    public boolean saveSubmission(Submission sub) {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO submissions
                    (id,submitter_uuid,submitter_name,suggested_name,suggested_author,
                     source_url,file_path,submitted_at,status,reviewed_by,review_note)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT(id) DO UPDATE SET
                    status=excluded.status, reviewed_by=excluded.reviewed_by,
                    review_note=excluded.review_note""")) {
            ps.setString(1, sub.getId().toString());
            ps.setString(2, sub.getSubmitterUuid().toString());
            ps.setString(3, sub.getSubmitterName());
            ps.setString(4, sub.getSuggestedName());
            ps.setString(5, sub.getSuggestedAuthor());
            ps.setString(6, sub.getSourceUrl());
            ps.setString(7, sub.getFilePath());
            ps.setLong  (8, sub.getSubmittedAt());
            ps.setString(9, sub.getStatus().name());
            ps.setString(10, sub.getReviewedBy() != null ? sub.getReviewedBy().toString() : null);
            ps.setString(11, sub.getReviewNote() != null ? sub.getReviewNote() : "");
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save submission", e); return false;
        }
    }

    public Submission loadSubmission(UUID id) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT * FROM submissions WHERE id=?")) {
            ps.setString(1, id.toString());
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return submissionFromRow(rs);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to load submission", e);
        }
        return null;
    }


    public List<Submission> getPendingSubmissions() {
        List<Submission> list = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT * FROM submissions WHERE status='PENDING' ORDER BY submitted_at ASC")) {
            ResultSet rs = ps.executeQuery();
            while (rs.next()) list.add(submissionFromRow(rs));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to load pending submissions", e);
        }
        return list;
    }

    public int getPendingSubmissionCount() {
        try (Statement s = connection.createStatement()) {
            ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM submissions WHERE status='PENDING'");
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) { return 0; }
    }

    /** Check if this player already has a pending submission with this song name. */
    public boolean hasPendingSubmission(UUID playerUuid, String suggestedName) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM submissions WHERE submitter_uuid=? AND LOWER(suggested_name)=LOWER(?) AND status='PENDING' LIMIT 1")) {
            ps.setString(1, playerUuid.toString()); ps.setString(2, suggestedName);
            return ps.executeQuery().next();
        } catch (SQLException e) { return false; }
    }

    /** Get all submissions by a specific player, most recent first. */
    public List<Submission> getSubmissionsByPlayer(UUID playerUuid) {
        List<Submission> list = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT * FROM submissions WHERE submitter_uuid=? ORDER BY submitted_at DESC")) {
            ps.setString(1, playerUuid.toString());
            ResultSet rs = ps.executeQuery();
            while (rs.next()) list.add(submissionFromRow(rs));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to load player submissions", e);
        }
        return list;
    }

    /** Cancel (delete) a pending submission — only if it belongs to the given player. */
    public boolean cancelSubmission(UUID submissionId, UUID playerUuid) {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM submissions WHERE id=? AND submitter_uuid=? AND status='PENDING'")) {
            ps.setString(1, submissionId.toString());
            ps.setString(2, playerUuid.toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to cancel submission", e); return false;
        }
    }

    // ── internal helpers ──────────────────────────────────────────────────────

    /** Submit work to the single-threaded DB executor. Fire-and-forget. */
    public void submitDb(Runnable task) {
        if (dbExecutor != null && !dbExecutor.isShutdown()) dbExecutor.submit(task);
        else task.run(); // fallback during startup/shutdown
    }


    @FunctionalInterface private interface Binder { void bind(PreparedStatement ps) throws SQLException; }

    private List<Song> querySongs(String sql, Binder binder) {
        List<Song> results = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            binder.bind(ps); ResultSet rs = ps.executeQuery();
            while (rs.next()) results.add(songFromRow(rs));
        } catch (SQLException e) { plugin.getLogger().log(Level.SEVERE, "Song query failed", e); }
        return results;
    }

    private List<Playlist> queryPlaylists(String sql, Binder binder) {
        List<Playlist> results = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            binder.bind(ps); ResultSet rs = ps.executeQuery();
            while (rs.next()) results.add(playlistFromRow(rs));
        } catch (SQLException e) { plugin.getLogger().log(Level.SEVERE, "Playlist query failed", e); }
        return results;
    }

    private void exec(String sql, String... params) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setString(i+1, params[i]);
            ps.executeUpdate();
        }
    }

    private Song songFromRow(ResultSet rs) throws SQLException {
        String block = "MUSIC_DISC_CAT";
        try { block = rs.getString("block"); if (block == null) block = "MUSIC_DISC_CAT"; } catch (SQLException ignored) {}
        Song song = new Song(
                UUID.fromString(rs.getString("id")),
                rs.getString("name"),
                UUID.fromString(rs.getString("author_uuid")),
                rs.getString("author_name"),
                rs.getString("description"),
                rs.getLong  ("created_at"),
                rs.getLong  ("updated_at"),
                rs.getInt   ("play_count"),
                rs.getInt   ("likes"),
                rs.getInt   ("is_public") == 1,
                rs.getFloat ("tempo_multiplier"),
                rs.getInt   ("pitch_offset"),
                rs.getInt   ("looping") == 1,
                block
        );
        try { song.setStoredDurationTicks(rs.getLong("duration_ticks")); } catch (SQLException ignored) {}
        return song;
    }

    private Playlist playlistFromRow(ResultSet rs) throws SQLException {
        int songCount = 0;
        try { songCount = rs.getInt("song_count"); } catch (SQLException ignored) {}
        boolean isSystem = false;
        try { isSystem = rs.getInt("is_system") == 1; } catch (SQLException ignored) {}
        Playlist pl = new Playlist(
                UUID.fromString(rs.getString("id")),
                rs.getString("name"),
                UUID.fromString(rs.getString("author_uuid")),
                rs.getString("author_name"),
                rs.getString("description"),
                rs.getString("block"),
                rs.getLong  ("created_at"),
                rs.getLong  ("updated_at"),
                rs.getInt   ("play_count"),
                rs.getInt   ("likes"),
                rs.getInt   ("is_public") == 1,
                songCount
        );
        pl.setSystem(isSystem);
        return pl;
    }

    private Submission submissionFromRow(ResultSet rs) throws SQLException {
        String reviewedByStr = rs.getString("reviewed_by");
        UUID reviewedBy = reviewedByStr != null ? UUID.fromString(reviewedByStr) : null;
        Submission.Status status;
        try { status = Submission.Status.valueOf(rs.getString("status")); }
        catch (IllegalArgumentException e) { status = Submission.Status.PENDING; }
        return new Submission(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("submitter_uuid")),
                rs.getString("submitter_name"),
                rs.getString("suggested_name"),
                rs.getString("suggested_author"),
                rs.getString("source_url"),
                rs.getString("file_path"),
                rs.getLong  ("submitted_at"),
                status,
                reviewedBy,
                rs.getString("review_note")
        );
    }

    private void loadTracksAndNotes(Song song) throws SQLException {
        Map<UUID, Track> byId = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT * FROM tracks WHERE song_id=?")) {
            ps.setString(1, song.getId().toString());
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                UUID id = UUID.fromString(rs.getString("id"));
                McInstrument inst;
                try { inst = McInstrument.valueOf(rs.getString("instrument")); }
                catch (IllegalArgumentException e) { inst = McInstrument.HARP; }
                int transpose = 0;
                try { transpose = rs.getInt("transpose_offset"); } catch (Exception ignored) {}
                Track t = new Track(id, song.getId(), rs.getString("name"), inst,
                        rs.getFloat("volume"), rs.getInt("muted") == 1, transpose);
                byId.put(id, t);
                song.addTrack(t);
            }
        }
        if (byId.isEmpty()) return;
        String ph = String.join(",", Collections.nCopies(byId.size(), "?"));
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT track_id,tick,pitch,velocity FROM notes WHERE track_id IN ("
                + ph + ") ORDER BY tick")) {
            int i = 1;
            for (UUID id : byId.keySet()) ps.setString(i++, id.toString());
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                UUID tid = UUID.fromString(rs.getString("track_id"));
                Track t = byId.get(tid);
                if (t != null) t.addNote(new Note(rs.getLong("tick"), rs.getInt("pitch"), rs.getFloat("velocity")));
            }
        }
    }
}
