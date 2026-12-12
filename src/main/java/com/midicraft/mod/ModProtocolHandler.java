package com.midicraft.mod;

import com.midicraft.MidiCraft;
import com.midicraft.data.Song;
import com.midicraft.data.Submission;
import com.midicraft.midi.MidiExporter;
import com.midicraft.midi.MidiImporter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Handles the bidirectional plugin channel between server and the Fabric client mod.
 *
 * Architecture:
 *   - /midi commands always use server-side note scheduling (unchanged for everyone)
 *   - The mod UI sends C_PLAY_CLIENT_SIDE to request client-side playback of a song
 *   - Server sends S_NOW_PLAYING; client then sends C_REQUEST_SONG to fetch the .mid
 *   - Server tracks what mod players are playing client-side for /song and /like
 */
public class ModProtocolHandler implements PluginMessageListener, Listener {

    private final MidiCraft plugin;

    /** Players who have completed the handshake (mod installed). */
    private final Set<UUID> modPlayers = Collections.synchronizedSet(new HashSet<>());

    /**
     * Tracks what song each mod player is currently playing client-side.
     * Used by /song and /like so they work for client-side playback too.
     * Key = player UUID, Value = song being played client-side.
     */
    private final Map<UUID, Song> clientActiveSong = new ConcurrentHashMap<>();

    /** When each client-side song started (epoch ms), for /song progress bar. */
    private final Map<UUID, Long> clientStartTime = new ConcurrentHashMap<>();

    // Chunked upload state: sessionId → UploadSession
    private final Map<UUID, UploadSession> uploadSessions = new ConcurrentHashMap<>();

    // Chunked soundfont upload state
    private final Map<UUID, SfUpload> sfUploads = new ConcurrentHashMap<>();
    private static final int  SF_CHUNK = 28_000;
    private static final long SF_MAX_BYTES = 1_600_000_000L; // ~1.6 GB sanity ceiling (real soundfonts are far smaller)

    private static class SfUpload {
        final String  filename;
        final boolean isOgg;
        final int     totalBytes, totalChunks;
        final byte[][] chunks;
        int received = 0;
        SfUpload(String fn, boolean ogg, int tb, int tc) {
            filename = fn; isOgg = ogg; totalBytes = tb; totalChunks = tc; chunks = new byte[tc][];
        }
    }

    private static class UploadSession {
        final UUID        playerUuid;
        final String      name, author;
        final int         totalBytes, totalChunks;
        final byte[][]    chunks;
        int               received = 0;
        UploadSession(UUID p, String n, String a, int tb, int tc) {
            playerUuid=p; name=n; author=a; totalBytes=tb; totalChunks=tc; chunks=new byte[tc][];
        }
    }

    /** Players already told their mod version doesn't match (cleared when they leave). */
    private final Set<UUID> versionWarned = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public ModProtocolHandler(MidiCraft plugin) {
        this.plugin = plugin;
    }

    public boolean hasMod(UUID uuid)       { return modPlayers.contains(uuid); }

    /** Returns the song a mod player is playing client-side, or null if none. */
    public Song getClientActiveSong(UUID uuid) { return clientActiveSong.get(uuid); }

    /** Returns when the client-side song started (epoch ms), or 0. */
    public long getClientStartTime(UUID uuid) {
        return clientStartTime.getOrDefault(uuid, 0L);
    }

    /** Record that a mod player is now hearing {@code song} (started at {@code startEpochMs}). */
    public void setClientPlaying(UUID uuid, Song song, long startEpochMs) {
        clientActiveSong.put(uuid, song);
        clientStartTime.put(uuid, startEpochMs);
    }

    /** Record that a mod player is no longer hearing anything. */
    public void clearClientPlaying(UUID uuid) {
        clientActiveSong.remove(uuid);
        clientStartTime.remove(uuid);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        modPlayers.remove(uuid);
        clientActiveSong.remove(uuid);
        clientStartTime.remove(uuid);
        uploadSessions.values().removeIf(s -> s.playerUuid.equals(uuid));
        versionWarned.remove(uuid);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        // Deliver any messages queued while the player was offline (e.g. submission results).
        plugin.getServer().getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            java.util.List<String> msgs = plugin.getDatabase().drainNotifications(uuid);
            if (msgs.isEmpty()) return;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                Player p = plugin.getServer().getPlayer(uuid);
                if (p == null || !p.isOnline()) return;
                for (String msg : msgs)
                    p.sendMessage(net.kyori.adventure.text.serializer.legacy
                        .LegacyComponentSerializer.legacySection().deserialize(msg));
            });
        }, 40L); // ~2s after join, so it lands after the usual join spam
    }

    // ── Incoming dispatch ─────────────────────────────────────────────────────

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!ModProtocol.CHANNEL.equals(channel) || message.length == 0) return;
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(message));
        try {
            byte type = in.readByte();
            // Until a client has completed a matching handshake, ignore everything else it sends.
            if (type != ModProtocol.C_HANDSHAKE && !modPlayers.contains(player.getUniqueId())) return;
            switch (type) {
                case ModProtocol.C_HANDSHAKE         -> handleHandshake(player, in);
                case ModProtocol.C_REQUEST_SONG      -> handleRequestSong(player, in);
                case ModProtocol.C_ACTION            -> handleAction(player, in);
                case ModProtocol.C_PLAY_CLIENT_SIDE  -> handlePlayClientSide(player, in);
                case ModProtocol.C_REQUEST_SONG_LIST    -> handleRequestSongList(player);
                case ModProtocol.C_REQUEST_PLAYLIST_LIST -> handleRequestPlaylistList(player);
                case ModProtocol.C_REQUEST_MY_PLAYLISTS  -> handleRequestMyPlaylists(player);
                case ModProtocol.C_SUBMIT_START          -> handleSubmitStart(player, in);
                case ModProtocol.C_REQUEST_PLAYLIST_DETAIL -> handleRequestPlaylistDetail(player, in);
                case ModProtocol.C_PLAYLIST_RENAME         -> handlePlaylistRename(player, in);
                case ModProtocol.C_PLAYLIST_ADD_SONG       -> handlePlaylistAddSong(player, in);
                case ModProtocol.C_PLAYLIST_REMOVE_SONG    -> handlePlaylistRemoveSong(player, in);
                case ModProtocol.C_PLAYLIST_DELETE         -> handlePlaylistDelete(player, in);
                case ModProtocol.C_LIKE_SONG               -> handleLikeSong(player, in);
                case ModProtocol.C_ADMIN_GET_SUBMISSIONS   -> handleAdminGetSubmissions(player);
                case ModProtocol.C_ADMIN_APPROVE           -> handleAdminApprove(player, in);
                case ModProtocol.C_ADMIN_REJECT            -> handleAdminReject(player, in);
                case ModProtocol.C_ADMIN_DELETE_SONG       -> handleAdminDeleteSong(player, in);
                case ModProtocol.C_ADMIN_GET_PENDING_SF    -> handleAdminGetPendingSf(player);
                case ModProtocol.C_ADMIN_APPROVE_SF        -> handleAdminApproveSf(player, in);
                case ModProtocol.C_ADMIN_REJECT_SF         -> handleAdminRejectSf(player, in);
                case ModProtocol.C_ADMIN_SET_BLOCK         -> handleAdminSetBlock(player, in);
                case ModProtocol.C_REQUEST_SONG_TRACKS     -> handleRequestSongTracks(player, in);
                case ModProtocol.C_SET_TRACK_INSTRUMENT    -> handleSetTrackInstrument(player, in);
                case ModProtocol.C_REQUEST_SUBMISSION_DATA -> handleRequestSubmissionData(player, in);
                case ModProtocol.C_SET_TRACK_VOLUME       -> handleSetTrackVolume(player, in);
                case ModProtocol.C_SET_TRACK_MUTED        -> handleSetTrackMuted(player, in);
                case ModProtocol.C_SET_TRACK_TRANSPOSE    -> handleSetTrackTranspose(player, in);
                case ModProtocol.C_SF_UPLOAD_START        -> handleSfUploadStart(player, in);
                case ModProtocol.C_SF_UPLOAD_CHUNK        -> handleSfUploadChunk(player, in);
                case ModProtocol.C_REQUEST_SOUNDFONTS     -> handleRequestSoundfonts(player);
                case ModProtocol.C_SET_PLAYLIST_BLOCK     -> handleSetPlaylistBlock(player, in);
                case ModProtocol.C_PLAYLIST_CREATE        -> handlePlaylistCreate(player, in);
                case ModProtocol.C_LIVE_NOTE              -> handleLiveNote(player, in);
                case ModProtocol.C_SUBMIT_CHUNK          -> handleSubmitChunk(player, in);
                case ModProtocol.C_PLAY_PLAYLIST         -> handlePlayPlaylist(player, in);
                case ModProtocol.C_ADMIN_RENAME_SONG      -> handleAdminRenameSong(player, in);
                case ModProtocol.C_ADMIN_SET_AUTHOR       -> handleAdminSetAuthor(player, in);
                case ModProtocol.C_ADMIN_TOGGLE_SUSTAINED -> handleAdminToggleSustained(player);
                case ModProtocol.C_ADMIN_SET_RADIUS       -> handleAdminSetRadius(player, in);
                case ModProtocol.C_ADMIN_GET_SETTINGS     -> handleAdminGetSettings(player);
                default -> plugin.getLogger().warning(
                    "Unknown packet 0x" + String.format("%02X", type)
                    + " from " + player.getName());
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING,
                "Malformed plugin message from " + player.getName(), e);
        }
    }

    // ── Handlers ─────────────────────────────────────────────────────────────

    private void handleHandshake(Player player, DataInputStream in) throws IOException {
        byte modVersion = in.readByte();
        if (modVersion != ModProtocol.PROTOCOL_VERSION) {
            // Different protocol: don't talk to this client at all, so neither side gets confused.
            // The player still hears music the vanilla way (note blocks).
            modPlayers.remove(player.getUniqueId());
            if (!versionWarned.add(player.getUniqueId())) return; // the mod retries its handshake; warn once
            plugin.getLogger().info(player.getName() + " has MidiCraft mod protocol v" + modVersion
                + " but the server uses v" + ModProtocol.PROTOCOL_VERSION + "; mod features disabled for them.");
            String which = modVersion < ModProtocol.PROTOCOL_VERSION ? "older" : "newer";
            player.sendMessage(net.kyori.adventure.text.Component.text(
                "[MidiCraft] Your MidiCraft mod is " + which + " than this server's plugin, so mod features"
                + " are turned off (you'll hear note blocks instead). Install the matching mod version"
                + " to get them back.", net.kyori.adventure.text.format.NamedTextColor.GOLD));
            return;
        }
        modPlayers.add(player.getUniqueId());
        plugin.getLogger().fine("MidiCraft mod handshake: " + player.getName()
            + " (protocol v" + modVersion + ")");

        boolean canCompose = player.hasPermission("midicraft.compose")
                          || player.hasPermission("midicraft.admin");
        boolean canAdmin   = player.hasPermission("midicraft.admin");
        sendHandshakeAck(player, canCompose, canAdmin);
    }

    private void handleRequestSong(Player player, DataInputStream in) throws IOException {
        UUID songId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                byte[] data = loadMidiBytes(songId);
                if (data == null) { sendError(player, "Song not found."); return; }
                final byte[] d = data;
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    sendSongData(player, songId, d));
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Failed to serve song data", e);
                sendError(player, "Server error: " + e.getMessage());
            }
        });
    }

    private void handlePlayClientSide(Player player, DataInputStream in) throws IOException {
        UUID songId = new UUID(in.readLong(), in.readLong());

        if (!player.hasPermission("midicraft.play") && !player.hasPermission("midicraft.admin")) {
            sendError(player, "You don't have permission to play songs.");
            return;
        }

        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            Song song = plugin.getDatabase().loadSong(songId);
            if (song == null) {
                sendError(player, "Song not found.");
                return;
            }

            plugin.getServer().getScheduler().runTask(plugin, () -> {
                // Track as active client-side song
                long startMs = System.currentTimeMillis();
                clientActiveSong.put(player.getUniqueId(), song);
                clientStartTime.put(player.getUniqueId(), startMs);

                // Also stop any server-side playback so they're not playing two things
                plugin.getPlaybackEngine().stop(player.getUniqueId());

                // Increment play count
                plugin.getDatabase().incrementPlayCount(songId);

                // Tell client to start playing
                sendNowPlaying(player, song, startMs, false, false);
            });
        });
    }

    private void handleRequestSongList(Player player) {
        if (!player.hasPermission("midicraft.browse") && !player.hasPermission("midicraft.play")
                && !player.hasPermission("midicraft.admin")) {
            sendError(player, "You don't have permission to browse songs.");
            return;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            List<Song> songs = plugin.getDatabase().getPopularSongs(500, 0);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendSongList(player, songs));
        });
    }

    private void handleAction(Player player, DataInputStream in) throws IOException {
        byte action = in.readByte();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            switch (action) {
                case ModProtocol.ACTION_LIKE -> {
                    Song song = getEffectiveSong(player);
                    if (song != null) {
                        final Song songFinal = song;
                        // DB write async to avoid main-thread stall
                        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                            boolean liked = plugin.getDatabase().toggleLike(
                                player.getUniqueId(), songFinal.getId(), player.getName());
                            plugin.getServer().getScheduler().runTask(plugin, () ->
                                player.sendMessage(Component.text(
                                    liked ? "❤ Liked: " : "♡ Unliked: ",
                                    liked ? NamedTextColor.RED : NamedTextColor.GRAY)
                                    .append(Component.text(songFinal.getName(), NamedTextColor.YELLOW))));
                        });
                    }
                }
                case ModProtocol.ACTION_SKIP -> {
                    // If playing client-side, just clear tracking (client handles it)
                    if (clientActiveSong.containsKey(player.getUniqueId())) {
                        clientActiveSong.remove(player.getUniqueId());
                        clientStartTime.remove(player.getUniqueId());
                    } else if (plugin.getPlaybackEngine().isRadio(player.getUniqueId())) {
                        plugin.getPlaybackEngine().stop(player.getUniqueId());
                        plugin.getPlaybackEngine().playRadio(player);
                    }
                }
                case ModProtocol.ACTION_PAUSE -> {
                    if (clientActiveSong.containsKey(player.getUniqueId())) {
                        // Pause is handled entirely client-side — server doesn't track it
                    } else {
                        if (plugin.getPlaybackEngine().isPaused(player.getUniqueId()))
                            plugin.getPlaybackEngine().resume(player.getUniqueId());
                        else
                            plugin.getPlaybackEngine().pause(player.getUniqueId());
                    }
                }
                case ModProtocol.ACTION_STOP -> {
                    clientActiveSong.remove(player.getUniqueId());
                    clientStartTime.remove(player.getUniqueId());
                    plugin.getPlaybackEngine().stop(player.getUniqueId());
                    sendPlaybackStop(player);
                }
            }
        });
    }

    /**
     * Returns the song the player is currently listening to — either
     * a client-side song (from the mod UI) or a server-side one (from /midi play).
     * Used by /song and /like.
     */
    public Song getEffectiveSong(Player player) {
        Song clientSong = clientActiveSong.get(player.getUniqueId());
        if (clientSong != null) return clientSong;
        var sp = plugin.getPlaybackEngine().getActiveSongPlayer(player.getUniqueId());
        return sp != null ? sp.getSong() : null;
    }

    /**
     * Returns true if the player is playing something — either client-side
     * or server-side. Used by /song.
     */
    public boolean isPlaying(UUID uuid) {
        return clientActiveSong.containsKey(uuid)
            || plugin.getPlaybackEngine().isPlaying(uuid);
    }

    private void handleSubmitStart(Player player, DataInputStream in) throws java.io.IOException {
        UUID sessionId = new UUID(in.readLong(), in.readLong());
        String name    = readUtf(in);
        String author  = readUtf(in);
        int totalBytes = in.readInt();
        int totalChunks = in.readInt();

        int maxMb    = plugin.getConfig().getInt("max-submission-size-mb", 5);
        int maxBytes = maxMb * 1024 * 1024;
        if (totalBytes <= 0 || totalBytes > maxBytes) {
            sendSubmitAck(player, false, "File too large (max " + maxMb + " MB)."); return;
        }
        // Each chunk is at most 28,000 bytes, so anything far beyond this is a broken or hostile client.
        int maxChunks = totalBytes / 1024 + 2;
        if (totalChunks <= 0 || totalChunks > maxChunks) {
            sendSubmitAck(player, false, "Upload failed (bad chunk count)."); return;
        }
        if (!player.hasPermission("midicraft.suggest") && !player.hasPermission("midicraft.compose")
                && !player.hasPermission("midicraft.admin")) {
            sendError(player, "You don't have permission to submit songs."); return;
        }
        // One upload at a time per player, so abandoned uploads can't pile up in memory.
        uploadSessions.values().removeIf(s -> s.playerUuid.equals(player.getUniqueId()));

        uploadSessions.put(sessionId, new UploadSession(
            player.getUniqueId(), name, author, totalBytes, totalChunks));
        plugin.getLogger().fine("Upload session started: " + name + " (" + totalBytes + " bytes, "
            + totalChunks + " chunks) from " + player.getName());
    }

    private void handleSubmitChunk(Player player, DataInputStream in) throws java.io.IOException {
        UUID sessionId  = new UUID(in.readLong(), in.readLong());
        int  chunkIndex = in.readInt();
        int  chunkLen   = in.readInt();
        byte[] data     = new byte[chunkLen];
        in.readFully(data);

        UploadSession session = uploadSessions.get(sessionId);
        if (session == null || !session.playerUuid.equals(player.getUniqueId())) return;

        if (chunkIndex >= 0 && chunkIndex < session.totalChunks && session.chunks[chunkIndex] == null) {
            session.chunks[chunkIndex] = data;
            session.received++;
        }

        if (session.received >= session.totalChunks) {
            // All chunks received — reassemble and process
            uploadSessions.remove(sessionId);
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            for (byte[] chunk : session.chunks) if (chunk != null) baos.write(chunk);
            byte[] fullData = baos.toByteArray();

            final UploadSession s = session;
            processSubmission(player, s.name, s.author, fullData);
        }
    }

    // ── Track editing ────────────────────────────────────────────────────────────

    private void handleRequestSongTracks(Player player, DataInputStream in) throws java.io.IOException {
        UUID songId = new UUID(in.readLong(), in.readLong());
        // Any logged-in player can view tracks; editing requires compose/admin
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Song song = plugin.getDatabase().loadSong(songId);
            if (song == null) { sendError(player, "Song not found."); return; }
            try {
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
                out.writeByte(ModProtocol.S_SONG_TRACKS);
                out.writeLong(songId.getMostSignificantBits());
                out.writeLong(songId.getLeastSignificantBits());
                out.writeInt(song.getTracks().size());
                for (com.midicraft.data.Track t : song.getTracks()) {
                    out.writeLong(t.getId().getMostSignificantBits());
                    out.writeLong(t.getId().getLeastSignificantBits());
                    writeUtf(out, t.getName());
                    writeUtf(out, t.getInstrument().name());
                    out.writeFloat(t.getVolume());
                    out.writeBoolean(t.isMuted());
                    out.writeInt(t.getTransposeOffset());
                    out.writeInt(t.getNotes().size());
                }
                player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
            } catch (java.io.IOException ignored) {}
        });
    }

    /** Same rule as /midi tracks: admins edit any song; others need compose or tracks.own, and only their own songs. */
    private boolean mayEditTracks(Player player) {
        return player.hasPermission("midicraft.admin")
            || player.hasPermission("midicraft.compose")
            || player.hasPermission("midicraft.tracks.own");
    }

    /** Runs off the main thread (database lookup). */
    private boolean ownsTrackOrAdmin(Player player, UUID trackId) {
        if (player.hasPermission("midicraft.admin")) return true;
        UUID owner = plugin.getDatabase().getTrackSongAuthor(trackId);
        return owner != null && owner.equals(player.getUniqueId());
    }

    private void handleSetTrackVolume(Player player, DataInputStream in) throws java.io.IOException {
        UUID trackId = new UUID(in.readLong(), in.readLong());
        float volume = in.readFloat();
        if (!mayEditTracks(player)) { sendError(player, "You don't have permission to edit tracks."); return; }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            if (!ownsTrackOrAdmin(player, trackId)) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    sendError(player, "You can only edit tracks on your own songs."));
                return;
            }
            plugin.getDatabase().updateTrackVolume(trackId, volume);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendAdminAck(player, true, "Track volume updated."));
        });
    }

    private void handleSetTrackMuted(Player player, DataInputStream in) throws java.io.IOException {
        UUID trackId = new UUID(in.readLong(), in.readLong());
        boolean muted = in.readBoolean();
        if (!mayEditTracks(player)) { sendError(player, "You don't have permission to edit tracks."); return; }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            if (!ownsTrackOrAdmin(player, trackId)) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    sendError(player, "You can only edit tracks on your own songs."));
                return;
            }
            plugin.getDatabase().updateTrackMuted(trackId, muted);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendAdminAck(player, true, muted ? "Track muted." : "Track unmuted."));
        });
    }

    private void handleSetTrackTranspose(Player player, DataInputStream in) throws java.io.IOException {
        UUID trackId = new UUID(in.readLong(), in.readLong());
        int semitones = in.readInt();
        if (!mayEditTracks(player)) { sendError(player, "You don't have permission to edit tracks."); return; }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            if (!ownsTrackOrAdmin(player, trackId)) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    sendError(player, "You can only edit tracks on your own songs."));
                return;
            }
            plugin.getDatabase().updateTrackTranspose(trackId, semitones);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendAdminAck(player, true, "Transpose set to " + semitones + " semitones."));
        });
    }

    private void handleSetTrackInstrument(Player player, DataInputStream in) throws java.io.IOException {
        UUID trackId = new UUID(in.readLong(), in.readLong());
        String instrument = readUtf(in);
        if (!mayEditTracks(player)) { sendError(player, "You don't have permission to edit tracks."); return; }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            if (!ownsTrackOrAdmin(player, trackId)) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    sendError(player, "You can only edit tracks on your own songs."));
                return;
            }
            boolean ok = plugin.getDatabase().updateTrackInstrument(trackId, instrument);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendAdminAck(player, ok, ok ? "Track updated to " + instrument : "Track update failed."));
        });
    }

    private void handleRequestSubmissionData(Player player, DataInputStream in) throws java.io.IOException {
        UUID subId = new UUID(in.readLong(), in.readLong());
        if (!player.hasPermission("midicraft.admin")) { sendError(player, "Admin only."); return; }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Submission sub = plugin.getDatabase().loadSubmission(subId);
            if (sub == null) { sendError(player, "Submission not found."); return; }
            java.io.File f = new java.io.File(sub.getFilePath());
            if (!f.exists()) { sendError(player, "File missing."); return; }
            try {
                byte[] data = java.nio.file.Files.readAllBytes(f.toPath());
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
                out.writeByte(ModProtocol.S_SUBMISSION_DATA);
                out.writeLong(subId.getMostSignificantBits());
                out.writeLong(subId.getLeastSignificantBits());
                out.writeInt(data.length);
                out.write(data);
                player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
            } catch (java.io.IOException e) {
                sendError(player, "Could not read file: " + e.getMessage());
            }
        });
    }

    // ── Admin handlers ──────────────────────────────────────────────────────────

    private void requireAdmin(Player player) throws SecurityException {
        if (!player.hasPermission("midicraft.admin"))
            throw new SecurityException("No admin permission");
    }

    private void handleAdminGetSubmissions(Player player) {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            java.util.List<com.midicraft.data.Submission> subs = plugin.getDatabase().getPendingSubmissions();
            try {
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
                out.writeByte(ModProtocol.S_ADMIN_SUBMISSIONS);
                out.writeInt(subs.size());
                for (com.midicraft.data.Submission s : subs) {
                    out.writeLong(s.getId().getMostSignificantBits());
                    out.writeLong(s.getId().getLeastSignificantBits());
                    writeUtf(out, s.getSuggestedName());
                    writeUtf(out, s.getSuggestedAuthor());
                    writeUtf(out, s.getSubmitterName());
                }
                player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
            } catch (java.io.IOException ignored) {}
        });
    }

    private void handleAdminApprove(Player player, DataInputStream in) throws java.io.IOException {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        UUID subId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Submission sub = plugin.getDatabase().loadSubmission(subId);
            if (sub == null) { sendError(player, "Submission not found."); return; }
            java.io.File f = new java.io.File(sub.getFilePath());
            if (!f.exists()) { sendError(player, "File missing — cannot approve."); return; }
            try {
                com.midicraft.data.Song song = com.midicraft.midi.MidiImporter.importMidi(
                    f, sub.getSuggestedName(), sub.getSubmitterUuid(), sub.getSuggestedAuthor());
                song.setPublic(true);
                song.setBlock(com.midicraft.MidiCraft.nextDisc());
                plugin.getDatabase().saveSong(song);
                sub.setStatus(com.midicraft.data.Submission.Status.APPROVED);
                sub.setReviewedBy(player.getUniqueId());
                plugin.getDatabase().saveSubmission(sub);
                try {
                    java.io.File songDir = new java.io.File(plugin.getDataFolder(), "songs");
                    songDir.mkdirs();
                    java.io.File dest = new java.io.File(songDir, song.getId() + ".mid");
                    java.nio.file.Files.move(f.toPath(), dest.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    plugin.getDatabase().setSongFilePath(song.getId(), dest.getAbsolutePath());
                } catch (Exception ignored) {}
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    sendAdminAck(player, true, "Approved: " + sub.getSuggestedName());
                    plugin.notifyOrQueue(sub.getSubmitterUuid(),
                        "§a🎵 Your submission §e" + sub.getSuggestedName()
                        + "§a was approved and is now public!");
                });
            } catch (Exception e) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    sendAdminAck(player, false, "Approval failed: " + e.getMessage()));
            }
        });
    }

    private void handleAdminReject(Player player, DataInputStream in) throws java.io.IOException {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        UUID subId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Submission sub = plugin.getDatabase().loadSubmission(subId);
            if (sub == null) { sendError(player, "Submission not found."); return; }
            sub.setStatus(com.midicraft.data.Submission.Status.REJECTED);
            sub.setReviewedBy(player.getUniqueId());
            plugin.getDatabase().saveSubmission(sub);
            java.io.File f = new java.io.File(sub.getFilePath());
            if (f.exists()) f.delete();
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                sendAdminAck(player, true, "Rejected: " + sub.getSuggestedName());
                plugin.notifyOrQueue(sub.getSubmitterUuid(),
                    "§cYour submission §e" + sub.getSuggestedName()
                    + "§c was reviewed but not approved.");
            });
        });
    }

    private void handleAdminDeleteSong(Player player, DataInputStream in) throws java.io.IOException {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        UUID songId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            plugin.getDatabase().deleteSong(songId);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendAdminAck(player, true, "Song deleted."));
        });
    }

    private void handleAdminSetBlock(Player player, DataInputStream in) throws java.io.IOException {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        UUID songId = new UUID(in.readLong(), in.readLong());
        String block = readUtf(in);
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            plugin.getDatabase().setSongBlock(songId, block);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendAdminAck(player, true, "Block updated to " + block));
        });
    }

    // ── Admin: rename, credit, sustained, radius (same as the /midi admin commands) ──

    private void handleAdminRenameSong(Player player, DataInputStream in) throws java.io.IOException {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        UUID songId = new UUID(in.readLong(), in.readLong());
        String newName = readUtf(in).trim();
        if (newName.isEmpty() || newName.length() > 48) {
            sendAdminAck(player, false, "Name must be 1-48 characters."); return;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = plugin.getDatabase().setSongName(songId, newName);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendAdminAck(player, ok, ok ? "Renamed to " + newName : "Song not found."));
        });
    }

    private void handleAdminSetAuthor(Player player, DataInputStream in) throws java.io.IOException {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        UUID songId = new UUID(in.readLong(), in.readLong());
        String author = readUtf(in).trim();
        if (author.isEmpty() || author.length() > 48) {
            sendAdminAck(player, false, "Author must be 1-48 characters."); return;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = plugin.getDatabase().setSongAuthor(songId, author);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendAdminAck(player, ok, ok ? "Credited to " + author : "Failed to update author."));
        });
    }

    private void handleAdminToggleSustained(Player player) {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        boolean now = plugin.getPlaybackEngine().toggleSustained();
        sendAdminAck(player, true, "Sustained notes " + (now ? "ON" : "OFF"));
        sendAdminSettings(player);
    }

    private void handleAdminSetRadius(Player player, DataInputStream in) throws java.io.IOException {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        int requested = in.readInt();
        int max = plugin.getConfig().getInt("max-broadcast-radius", 64);
        if (requested <= 0) { sendAdminAck(player, false, "Radius must be greater than 0."); return; }
        int radius = Math.min(requested, max);
        plugin.getPlaybackEngine().setBroadcastRadius(radius);
        sendAdminAck(player, true, "Broadcast radius set to " + radius + " blocks"
            + (requested > max ? " (the maximum)" : ""));
        sendAdminSettings(player);
    }

    private void handleAdminGetSettings(Player player) {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        sendAdminSettings(player);
    }

    private void sendAdminSettings(Player player) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
            out.writeByte(ModProtocol.S_ADMIN_SETTINGS);
            out.writeBoolean(plugin.getPlaybackEngine().isSustainedMode());
            out.writeInt((int) plugin.getPlaybackEngine().getBroadcastRadius());
            out.writeInt(plugin.getConfig().getInt("max-broadcast-radius", 64));
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (java.io.IOException ignored) {}
    }

    private void sendAdminAck(Player player, boolean success, String message) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
            out.writeByte(ModProtocol.S_ADMIN_ACK);
            out.writeBoolean(success);
            writeUtf(out, message);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (java.io.IOException ignored) {}
    }

    private void handleLikeSong(Player player, DataInputStream in) throws java.io.IOException {
        UUID songId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!player.hasPermission("midicraft.like") && !player.hasPermission("midicraft.admin")) {
                sendError(player, "You don't have permission to like songs."); return;
            }
            boolean liked = plugin.getDatabase().toggleLike(player.getUniqueId(), songId, player.getName());
            player.sendMessage(net.kyori.adventure.text.Component.text(
                liked ? "❤ Liked!" : "♡ Unliked!",
                liked ? net.kyori.adventure.text.format.NamedTextColor.RED
                      : net.kyori.adventure.text.format.NamedTextColor.GRAY));
        });
    }

    // ── Playlist detail & edit handlers ──────────────────────────────────────

    private void handleRequestPlaylistDetail(Player player, DataInputStream in) throws java.io.IOException {
        UUID plId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Playlist pl = plugin.getDatabase().loadPlaylist(plId);
            if (pl == null) { sendError(player, "Playlist not found."); return; }
            // Load song metadata for each ID
            java.util.List<com.midicraft.data.Song> songs = new java.util.ArrayList<>();
            for (UUID sid : pl.getSongIds()) {
                com.midicraft.data.Song s = plugin.getDatabase().loadSongMeta(sid);
                if (s != null) songs.add(s);
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> sendPlaylistDetail(player, pl, songs));
        });
    }

    private void sendPlaylistDetail(Player player, com.midicraft.data.Playlist pl,
                                    java.util.List<com.midicraft.data.Song> songs) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
            out.writeByte(ModProtocol.S_PLAYLIST_DETAIL);
            out.writeLong(pl.getId().getMostSignificantBits());
            out.writeLong(pl.getId().getLeastSignificantBits());
            writeUtf(out, pl.getName());
            out.writeLong(pl.getAuthorUuid().getMostSignificantBits());
            out.writeLong(pl.getAuthorUuid().getLeastSignificantBits());
            out.writeBoolean(pl.isSystem()); // is Liked Songs or other system playlist
            out.writeInt(songs.size());
            for (com.midicraft.data.Song s : songs) {
                out.writeLong(s.getId().getMostSignificantBits());
                out.writeLong(s.getId().getLeastSignificantBits());
                writeUtf(out, s.getName());
                writeUtf(out, s.getAuthorName());
                writeUtf(out, s.getBlock());       // item icon
                out.writeInt(s.getLikes());
                out.writeInt(s.getPlayCount());
            }
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (java.io.IOException ignored) {}
    }

    private void handlePlaylistRename(Player player, DataInputStream in) throws java.io.IOException {
        UUID plId    = new UUID(in.readLong(), in.readLong());
        String newName = readUtf(in);
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Playlist pl = plugin.getDatabase().loadPlaylist(plId);
            if (pl == null) { sendPlaylistAck(player, false, "Playlist not found."); return; }
            if (!pl.getAuthorUuid().equals(player.getUniqueId()) && !player.hasPermission("midicraft.admin")) {
                sendPlaylistAck(player, false, "You don't own this playlist."); return;
            }
            if (!player.hasPermission("midicraft.playlist.edit") && !player.hasPermission("midicraft.admin")) {
                sendPlaylistAck(player, false, "You don't have permission to edit playlists."); return;
            }
            plugin.getDatabase().renamePlaylist(plId, newName);
            sendPlaylistAck(player, true, "Renamed to '" + newName + "'.");
        });
    }

    private void handlePlaylistAddSong(Player player, DataInputStream in) throws java.io.IOException {
        UUID plId   = new UUID(in.readLong(), in.readLong());
        UUID songId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Playlist pl = plugin.getDatabase().loadPlaylist(plId);
            if (pl == null) { sendPlaylistAck(player, false, "Playlist not found."); return; }
            if (!pl.getAuthorUuid().equals(player.getUniqueId()) && !player.hasPermission("midicraft.admin")) {
                sendPlaylistAck(player, false, "You don't own this playlist."); return;
            }
            if (!player.hasPermission("midicraft.playlist.edit") && !player.hasPermission("midicraft.admin")) {
                sendPlaylistAck(player, false, "You don't have permission to edit playlists."); return;
            }
            plugin.getDatabase().addSongToPlaylist(plId, songId);
            com.midicraft.data.Song s = plugin.getDatabase().loadSongMeta(songId);
            sendPlaylistAck(player, true, "Added " + (s != null ? s.getName() : songId) + ".");
        });
    }

    private void handlePlaylistRemoveSong(Player player, DataInputStream in) throws java.io.IOException {
        UUID plId   = new UUID(in.readLong(), in.readLong());
        UUID songId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Playlist pl = plugin.getDatabase().loadPlaylist(plId);
            if (pl == null) { sendPlaylistAck(player, false, "Playlist not found."); return; }
            if (!pl.getAuthorUuid().equals(player.getUniqueId()) && !player.hasPermission("midicraft.admin")) {
                sendPlaylistAck(player, false, "You don't own this playlist."); return;
            }
            if (!player.hasPermission("midicraft.playlist.edit") && !player.hasPermission("midicraft.admin")) {
                sendPlaylistAck(player, false, "You don't have permission to edit playlists."); return;
            }
            // If this is the Liked Songs system playlist, use toggleLike so likes stay in sync
            if (pl.isSystem() && pl.getName().equals("Liked Songs")) {
                plugin.getDatabase().toggleLike(player.getUniqueId(), songId, player.getName());
                sendPlaylistAck(player, true, "Song unliked and removed from Liked Songs.");
            } else {
                plugin.getDatabase().removeSongFromPlaylist(plId, songId);
                sendPlaylistAck(player, true, "Song removed.");
            }
        });
    }

    private void handlePlaylistDelete(Player player, DataInputStream in) throws java.io.IOException {
        UUID plId = new UUID(in.readLong(), in.readLong());
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            com.midicraft.data.Playlist pl = plugin.getDatabase().loadPlaylist(plId);
            if (pl == null) { sendPlaylistAck(player, false, "Playlist not found."); return; }
            if (!pl.getAuthorUuid().equals(player.getUniqueId()) && !player.hasPermission("midicraft.admin")) {
                sendPlaylistAck(player, false, "You don't own this playlist."); return;
            }
            if (!player.hasPermission("midicraft.admin")) {
                sendPlaylistAck(player, false, "Only admins can delete playlists."); return;
            }
            plugin.getDatabase().deletePlaylist(plId);
            sendPlaylistAck(player, true, "Playlist deleted.");
        });
    }

    private void sendPlaylistAck(Player player, boolean success, String message) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
            out.writeByte(ModProtocol.S_PLAYLIST_ACK);
            out.writeBoolean(success);
            writeUtf(out, message);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (java.io.IOException ignored) {}
    }

    private void processSubmission(Player player, String name, String author, byte[] data) {
        if (data.length < 4 || data[0] != 0x4D || data[1] != 0x54
                || data[2] != 0x68 || data[3] != 0x64) {
            sendSubmitAck(player, false, "Not a valid MIDI file."); return;
        }
        if (name.isBlank() || name.length() > 48) {
            sendSubmitAck(player, false, "Invalid song name."); return;
        }

        final byte[] finalData = data;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                String limitMsg = plugin.songLimitMessage(player);
                if (limitMsg != null) {
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                        sendSubmitAck(player, false, limitMsg));
                    return;
                }
                if (plugin.getDatabase().hasPendingSubmission(player.getUniqueId(), name)) {
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                        sendSubmitAck(player, false,
                            "You already have a pending submission named \"" + name + "\".")); return;
                }
                java.io.File tmpDir = new java.io.File(plugin.getDataFolder(), "submissions");
                tmpDir.mkdirs();
                java.io.File dest = new java.io.File(tmpDir, java.util.UUID.randomUUID() + ".mid");
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(dest)) { fos.write(finalData); }

                try {
                    com.midicraft.midi.MidiImporter.importMidi(dest, name, player.getUniqueId(), player.getName());
                } catch (Exception e) {
                    dest.delete();
                    plugin.getLogger().warning("Submission parse failed: " + e.getMessage());
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                        sendSubmitAck(player, false, "Invalid MIDI: " + e.getMessage())); return;
                }

                com.midicraft.data.Submission sub = new com.midicraft.data.Submission(
                    player.getUniqueId(), player.getName(), name, author, "mod-upload", dest.getAbsolutePath());
                boolean saved = plugin.getDatabase().saveSubmission(sub);
                plugin.getLogger().fine("Submission saved: " + saved + " name=" + name);

                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    sendSubmitAck(player, true, "Submitted \"" + name + "\" — an admin will review it soon.");
                    int pending = plugin.getDatabase().getPendingSubmissionCount();
                    plugin.getServer().getOnlinePlayers().stream()
                        .filter(op -> op.hasPermission("midicraft.admin"))
                        .forEach(op -> op.sendMessage(net.kyori.adventure.text.Component.text(
                            "📥 §e" + player.getName() + "§7 submitted §e" + name
                            + "§7 via the mod — §f" + pending + "§7 pending. /midi admin review",
                            net.kyori.adventure.text.format.NamedTextColor.GOLD)));
                });
            } catch (Exception e) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "Submission failed", e);
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    sendSubmitAck(player, false, "Server error: " + e.getMessage()));
            }
        });
    }

    private void handleRequestMyPlaylists(Player player) {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            java.util.List<com.midicraft.data.Playlist> playlists =
                plugin.getDatabase().getPlaylistsByPlayer(player.getUniqueId(), true);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendMyPlaylistList(player, playlists));
        });
    }

    public void sendMyPlaylistList(Player player, java.util.List<com.midicraft.data.Playlist> playlists) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
            out.writeByte(ModProtocol.S_MY_PLAYLIST_LIST);
            out.writeInt(playlists.size());
            for (com.midicraft.data.Playlist p : playlists) {
                out.writeLong(p.getId().getMostSignificantBits());
                out.writeLong(p.getId().getLeastSignificantBits());
                writeUtf(out, p.getName());
                writeUtf(out, p.getAuthorName());
                out.writeLong(p.getAuthorUuid().getMostSignificantBits());
                out.writeLong(p.getAuthorUuid().getLeastSignificantBits());
                out.writeInt(p.getSongCount());
                out.writeInt(p.getLikes());
                writeUtf(out, p.getBlock() == null ? "" : p.getBlock());
            }
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (java.io.IOException ignored) {}
    }

    private void handleRequestPlaylistList(Player player) {
        if (!player.hasPermission("midicraft.browse") && !player.hasPermission("midicraft.admin")) {
            sendError(player, "You don't have permission to browse playlists.");
            return;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            java.util.List<com.midicraft.data.Playlist> playlists =
                plugin.getDatabase().getPopularPlaylists(100, 0);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                sendPlaylistList(player, playlists));
        });
    }

    private void handlePlayPlaylist(Player player, DataInputStream in) throws java.io.IOException {
        java.util.UUID playlistId = new java.util.UUID(in.readLong(), in.readLong());
        if (!player.hasPermission("midicraft.playlist.play") && !player.hasPermission("midicraft.admin")) {
            sendError(player, "You don't have permission to play playlists.");
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            com.midicraft.data.Playlist pl = plugin.getDatabase().loadPlaylist(playlistId);
            if (pl == null) { sendError(player, "Playlist not found."); return; }
            plugin.getPlaybackEngine().playPlaylist(player, pl);
        });
    }

    public void sendPlaylistList(Player player, java.util.List<com.midicraft.data.Playlist> playlists) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
            out.writeByte(ModProtocol.S_PLAYLIST_LIST);
            out.writeInt(playlists.size());
            for (com.midicraft.data.Playlist p : playlists) {
                out.writeLong(p.getId().getMostSignificantBits());
                out.writeLong(p.getId().getLeastSignificantBits());
                writeUtf(out, p.getName());
                writeUtf(out, p.getAuthorName());
                out.writeLong(p.getAuthorUuid().getMostSignificantBits());
                out.writeLong(p.getAuthorUuid().getLeastSignificantBits());
                out.writeInt(p.getSongCount());
                out.writeInt(p.getLikes());
                writeUtf(out, p.getBlock() == null ? "" : p.getBlock());
            }
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (java.io.IOException ignored) {}
    }

    // ── Raw .mid fetching ─────────────────────────────────────────────────────

    private byte[] loadMidiBytes(UUID songId) throws Exception {
        // Try stored file first
        String path = plugin.getDatabase().getSongFilePath(songId);
        if (path != null) {
            File f = new File(path);
            if (f.exists()) return java.nio.file.Files.readAllBytes(f.toPath());
        }

        // Fall back to exporting from decomposed data
        Song song = plugin.getDatabase().loadSong(songId);
        if (song == null) return null;

        byte[] data = MidiExporter.export(song);

        // Save for next time
        File songDir = new File(plugin.getDataFolder(), "songs");
        songDir.mkdirs();
        File dest = new File(songDir, songId + ".mid");
        try (FileOutputStream fos = new FileOutputStream(dest)) { fos.write(data); }
        plugin.getDatabase().setSongFilePath(songId, dest.getAbsolutePath());

        return data;
    }

    // ── Outgoing packets ──────────────────────────────────────────────────────

    public void sendHandshakeAck(Player player, boolean canCompose, boolean canAdmin) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeByte(ModProtocol.S_HANDSHAKE_ACK);
            out.writeByte(ModProtocol.PROTOCOL_VERSION);
            out.writeBoolean(canCompose);
            out.writeBoolean(canAdmin);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendSongData(Player player, UUID songId, byte[] midiData) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeByte(ModProtocol.S_SONG_DATA);
            out.writeLong(songId.getMostSignificantBits());
            out.writeLong(songId.getLeastSignificantBits());
            out.writeInt(midiData.length);
            out.write(midiData);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendNowPlaying(Player player, Song song, long startEpochMs,
                                boolean isRadio, boolean isBroadcast) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeByte(ModProtocol.S_NOW_PLAYING);
            out.writeLong(song.getId().getMostSignificantBits());
            out.writeLong(song.getId().getLeastSignificantBits());
            writeUtf(out, song.getName());
            writeUtf(out, song.getAuthorName());
            out.writeLong(startEpochMs);
            out.writeBoolean(isRadio);
            out.writeBoolean(isBroadcast);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendPlaybackStop(Player player) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            new DataOutputStream(baos).writeByte(ModProtocol.S_PLAYBACK_STOP);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    // ── Shared soundfonts ─────────────────────────────────────────────────────

    private java.io.File soundfontDir() {
        java.io.File dir = new java.io.File(plugin.getDataFolder(), "soundfonts");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private java.io.File pendingSoundfontDir() {
        java.io.File dir = new java.io.File(soundfontDir(), "pending");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String sanitizeSfName(String name) {
        String n = name.replaceAll("[\\\\/]", "_").replaceAll("\\.\\.", "_").trim();
        return n.isEmpty() ? "unnamed" : n;
    }

    private void handleSfUploadStart(Player player, DataInputStream in) throws IOException {
        UUID    session  = new UUID(in.readLong(), in.readLong());
        String  filename = sanitizeSfName(readUtf(in));
        boolean isOgg    = in.readBoolean();
        int     total    = in.readInt();
        int     chunks   = in.readInt();
        if (total <= 0 || total > SF_MAX_BYTES || chunks <= 0 || chunks > 60000) {
            player.sendMessage(net.kyori.adventure.text.Component.text(
                "That soundfont couldn't be shared (unexpected size).",
                net.kyori.adventure.text.format.NamedTextColor.RED));
            return;
        }
        sfUploads.put(session, new SfUpload(filename, isOgg, total, chunks));
    }

    private void handleSfUploadChunk(Player player, DataInputStream in) throws IOException {
        UUID session = new UUID(in.readLong(), in.readLong());
        int  idx     = in.readInt();
        int  len     = in.readInt();
        byte[] data  = new byte[len];
        in.readFully(data);
        SfUpload up = sfUploads.get(session);
        if (up == null || idx < 0 || idx >= up.totalChunks) return;
        if (up.chunks[idx] == null) { up.chunks[idx] = data; up.received++; }
        if (up.received >= up.totalChunks) {
            sfUploads.remove(session);
            saveSoundfont(up, player);
        }
    }

    private void saveSoundfont(SfUpload up, Player uploader) {
        try {
            // Save into the pending queue (NOT distributed until an admin approves it).
            java.io.File f = new java.io.File(pendingSoundfontDir(), up.filename);
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
                for (byte[] c : up.chunks) if (c != null) fos.write(c);
            }
            // Sidecar records who uploaded it, so we can notify them on approve/reject.
            java.io.File meta = new java.io.File(pendingSoundfontDir(), up.filename + ".meta");
            try (java.io.FileWriter w = new java.io.FileWriter(meta)) {
                w.write(uploader.getName() + "\n" + uploader.getUniqueId());
            }
            plugin.getLogger().info("Soundfont '" + up.filename + "' from " + uploader.getName()
                + " is pending approval.");
            uploader.sendMessage(net.kyori.adventure.text.Component.text(
                "'" + up.filename + "' was submitted and is waiting for an admin to approve it.",
                net.kyori.adventure.text.format.NamedTextColor.GREEN));
            // Let online admins know something is waiting.
            for (UUID id : modPlayers) {
                Player p = plugin.getServer().getPlayer(id);
                if (p != null && p.hasPermission("midicraft.admin")) {
                    p.sendMessage(net.kyori.adventure.text.Component.text(
                        "\u266A New soundfont '" + up.filename + "' pending approval (/midi admin).",
                        net.kyori.adventure.text.format.NamedTextColor.AQUA));
                }
            }
        } catch (Exception e) {
            plugin.getLogger().warning("saveSoundfont failed: " + e.getMessage());
        }
    }

    private void handleRequestSoundfonts(Player player) {
        java.io.File[] files = soundfontDir().listFiles();
        if (files == null) return;
        for (java.io.File f : files) {
            if (f.isDirectory()) continue;                 // skip the "pending" subdir
            String lower = f.getName().toLowerCase();
            if (lower.endsWith(".sf2")) sendSoundfontFile(player, f, false);
            else if (lower.endsWith(".ogg")) sendSoundfontFile(player, f, true);
        }
    }

    // ── Soundfont approval (admin) ────────────────────────────────────────────

    private void handleAdminGetPendingSf(Player player) {
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        sendPendingSoundfontList(player);
    }

    /** Send an admin the list of soundfonts awaiting approval (for the mod's admin panel). */
    public void sendPendingSoundfontList(Player player) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(baos);
            out.writeByte(ModProtocol.S_ADMIN_PENDING_SF);
            java.util.List<java.io.File> sfs = pendingSoundfontFiles();
            out.writeInt(sfs.size());
            for (java.io.File f : sfs) {
                writeUtf(out, f.getName());
                writeUtf(out, pendingUploaderName(f.getName()));
                out.writeBoolean(f.getName().toLowerCase().endsWith(".ogg"));
            }
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (java.io.IOException ignored) {}
    }

    /** Soundfont files currently in the pending queue (excludes .meta sidecars). */
    public java.util.List<java.io.File> pendingSoundfontFiles() {
        java.util.List<java.io.File> sfs = new java.util.ArrayList<>();
        java.io.File[] files = pendingSoundfontDir().listFiles();
        if (files != null) for (java.io.File f : files) {
            String lower = f.getName().toLowerCase();
            if (lower.endsWith(".sf2") || lower.endsWith(".ogg")) sfs.add(f);
        }
        return sfs;
    }

    private void handleAdminApproveSf(Player player, DataInputStream in) throws java.io.IOException {
        String filename = sanitizeSfName(readUtf(in));
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        if (approveSoundfont(filename, player)) sendAdminAck(player, true, "Approved '" + filename + "'.");
    }

    private void handleAdminRejectSf(Player player, DataInputStream in) throws java.io.IOException {
        String filename = sanitizeSfName(readUtf(in));
        try { requireAdmin(player); } catch (SecurityException e) { sendError(player, e.getMessage()); return; }
        if (rejectSoundfont(filename, player)) sendAdminAck(player, true, "Rejected '" + filename + "'.");
    }

    /** Approve a pending soundfont: move it live and push it to everyone. Returns false on failure. */
    public boolean approveSoundfont(String filename, Player actor) {
        filename = sanitizeSfName(filename);
        java.io.File src = new java.io.File(pendingSoundfontDir(), filename);
        if (!src.exists()) { if (actor != null) sendError(actor, "That soundfont is no longer pending."); return false; }
        boolean isOgg = filename.toLowerCase().endsWith(".ogg");
        java.io.File dst = new java.io.File(soundfontDir(), filename);
        try {
            java.nio.file.Files.move(src.toPath(), dst.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) { if (actor != null) sendError(actor, "Couldn't approve that soundfont."); return false; }
        notifyUploaderAndClearMeta(filename,
            "Your soundfont '" + filename + "' was approved \u2014 everyone has it now.", false);
        for (UUID id : modPlayers) {
            Player p = plugin.getServer().getPlayer(id);
            if (p != null) sendSoundfontFile(p, dst, isOgg);
        }
        return true;
    }

    /** Reject a pending soundfont: tell the uploader (and their client), then delete it. */
    public boolean rejectSoundfont(String filename, Player actor) {
        filename = sanitizeSfName(filename);
        java.io.File src = new java.io.File(pendingSoundfontDir(), filename);
        if (!src.exists()) { if (actor != null) sendError(actor, "That soundfont is no longer pending."); return false; }
        notifyUploaderAndClearMeta(filename, "Your soundfont '" + filename + "' wasn't approved.", true);
        try { src.delete(); } catch (Exception ignored) {}
        return true;
    }

    public String pendingUploaderName(String filename) {
        try {
            java.io.File meta = new java.io.File(pendingSoundfontDir(), filename + ".meta");
            if (meta.exists()) {
                java.util.List<String> lines = java.nio.file.Files.readAllLines(meta.toPath());
                if (!lines.isEmpty()) return lines.get(0);
            }
        } catch (Exception ignored) {}
        return "unknown";
    }

    private void notifyUploaderAndClearMeta(String filename, String message, boolean sendRejectSignal) {
        java.io.File meta = new java.io.File(pendingSoundfontDir(), filename + ".meta");
        try {
            if (meta.exists()) {
                java.util.List<String> lines = java.nio.file.Files.readAllLines(meta.toPath());
                if (lines.size() >= 2) {
                    UUID uploader = UUID.fromString(lines.get(1).trim());
                    Player p = plugin.getServer().getPlayer(uploader);
                    if (p != null) {
                        p.sendMessage(net.kyori.adventure.text.Component.text(
                            message, net.kyori.adventure.text.format.NamedTextColor.YELLOW));
                        if (sendRejectSignal) sendSoundfontRejected(p, filename);
                    } else {
                        plugin.getDatabase().queueNotification(uploader, message);
                    }
                }
                meta.delete();
            }
        } catch (Exception ignored) {}
    }

    /** Tell a player's client that their pending soundfont was rejected, so it clears the "Pending" mark. */
    private void sendSoundfontRejected(Player p, String filename) {
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream o = new java.io.DataOutputStream(baos);
            o.writeByte(ModProtocol.S_SF_REJECTED);
            writeUtf(o, filename);
            p.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (java.io.IOException ignored) {}
    }

    private void sendSoundfontFile(Player player, java.io.File file, boolean isOgg) {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                byte[] data = java.nio.file.Files.readAllBytes(file.toPath());
                int totalChunks = Math.max(1, (int) Math.ceil(data.length / (double) SF_CHUNK));
                UUID session = UUID.randomUUID();

                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                DataOutputStream o = new DataOutputStream(baos);
                o.writeByte(ModProtocol.S_SF_START);
                o.writeLong(session.getMostSignificantBits());
                o.writeLong(session.getLeastSignificantBits());
                writeUtf(o, file.getName());
                o.writeBoolean(isOgg);
                o.writeInt(data.length);
                o.writeInt(totalChunks);
                final byte[] startPkt = baos.toByteArray();
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) player.sendPluginMessage(plugin, ModProtocol.CHANNEL, startPkt);
                });
                Thread.sleep(20);

                for (int i = 0; i < totalChunks; i++) {
                    int start = i * SF_CHUNK, end = Math.min(start + SF_CHUNK, data.length);
                    byte[] chunk = java.util.Arrays.copyOfRange(data, start, end);
                    ByteArrayOutputStream cb = new ByteArrayOutputStream();
                    DataOutputStream co = new DataOutputStream(cb);
                    co.writeByte(ModProtocol.S_SF_CHUNK);
                    co.writeLong(session.getMostSignificantBits());
                    co.writeLong(session.getLeastSignificantBits());
                    co.writeInt(i);
                    co.writeInt(chunk.length);
                    co.write(chunk);
                    final byte[] pkt = cb.toByteArray();
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) player.sendPluginMessage(plugin, ModProtocol.CHANNEL, pkt);
                    });
                    Thread.sleep(5);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("sendSoundfontFile failed: " + e.getMessage());
            }
        });
    }

    public void sendSubmitAck(Player player, boolean success, String message) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeByte(ModProtocol.S_SUBMIT_ACK);
            out.writeBoolean(success);
            writeUtf(out, message);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendError(Player player, String message) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeByte(ModProtocol.S_ERROR);
            writeUtf(out, message);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendSongList(Player player, List<Song> songs) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeByte(ModProtocol.S_SONG_LIST);
            out.writeInt(songs.size());
            for (Song s : songs) {
                out.writeLong(s.getId().getMostSignificantBits());
                out.writeLong(s.getId().getLeastSignificantBits());
                writeUtf(out, s.getName());
                writeUtf(out, s.getAuthorName());
                out.writeLong(s.getDurationTicks() * 50L); // MC ticks → ms
                out.writeInt(s.getLikes());
                out.writeInt(s.getPlayCount());
                writeUtf(out, s.getBlock());
            }
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    // ── IO helpers ────────────────────────────────────────────────────────────

    // ── Live MIDI performance ─────────────────────────────────────────────────

    /** A player performed a live note; play it for nearby players (mod = full sound, vanilla = note block). */
    private void handleLiveNote(Player performer, DataInputStream in) throws IOException {
        int    midiNote   = in.readInt();
        int    velocity   = in.readByte() & 0xFF;
        int    distance   = in.readInt();
        String instrument = readUtf(in);
        distance = Math.max(1, Math.min(96, distance));

        org.bukkit.Location src = performer.getLocation();
        if (src.getWorld() == null) return;
        double r2  = (double) distance * distance;
        float  vol = Math.max(0.05f, Math.min(1.0f, velocity / 127.0f));

        for (Player p : src.getWorld().getPlayers()) {
            if (p.getUniqueId().equals(performer.getUniqueId())) continue; // performer hears it locally
            if (p.getLocation().distanceSquared(src) > r2) continue;
            if (hasMod(p.getUniqueId())) {
                sendLiveNote(p, midiNote, velocity, instrument);
            } else {
                // A note-block sound at volume 1.0 only carries ~16 blocks; scale up so it
                // reaches the chosen distance (Minecraft range grows with the volume value).
                float rangeVol = Math.min(4.0f, vol * Math.max(1.0f, distance / 16.0f));
                playLiveNoteBlock(p, src, midiNote, instrument, rangeVol);
            }
        }
    }

    private void sendLiveNote(Player p, int midiNote, int velocity, String instrument) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream o = new DataOutputStream(baos);
            o.writeByte(ModProtocol.S_LIVE_NOTE);
            o.writeInt(midiNote);
            o.writeByte(velocity & 0xFF);
            writeUtf(o, instrument);
            p.sendPluginMessage(plugin, ModProtocol.CHANNEL, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    /** Vanilla listener: play a note-block sound at the performer's location, folded into range. */
    private void playLiveNoteBlock(Player p, org.bukkit.Location src, int midiNote, String instrument, float vol) {
        int nb = midiNote - 54;          // F#3 (MIDI 54) -> note-block pitch 0
        while (nb < 0)  nb += 12;
        while (nb > 24) nb -= 12;
        float pitchMult = (float) Math.pow(2.0, (nb - 12) / 12.0);
        p.playSound(src, liveNoteBlockSound(instrument), org.bukkit.SoundCategory.RECORDS, vol, pitchMult);
    }

    private org.bukkit.Sound liveNoteBlockSound(String instrument) {
        if (!instrument.startsWith("sf2:") && !instrument.startsWith("ogg:")) {
            try { return com.midicraft.data.McInstrument.valueOf(instrument).getSound(); }
            catch (Exception ignored) {}
        }
        return com.midicraft.data.McInstrument.HARP.getSound();
    }

    private void handlePlaylistCreate(Player player, DataInputStream in) throws java.io.IOException {
        String name  = readUtf(in);
        String block = readUtf(in);
        if (!player.hasPermission("midicraft.playlist.create") && !player.hasPermission("midicraft.admin")) {
            sendPlaylistAck(player, false, "You don't have permission to create playlists."); return;
        }
        if (name == null || name.isBlank()) { sendPlaylistAck(player, false, "Enter a playlist name."); return; }
        if (name.length() > 48) { sendPlaylistAck(player, false, "Playlist name too long (max 48)."); return; }
        org.bukkit.Material mat = org.bukkit.Material.matchMaterial(block == null ? "" : block);
        String blockName = mat != null ? mat.name() : "JUKEBOX";
        if (plugin.getDatabase().playlistNameExists(player.getUniqueId(), name)) {
            sendPlaylistAck(player, false, "You already have a playlist named \"" + name + "\"."); return;
        }
        com.midicraft.data.Playlist pl = new com.midicraft.data.Playlist(
            name, player.getUniqueId(), player.getName(), blockName);
        if (plugin.getDatabase().savePlaylist(pl)) {
            sendPlaylistAck(player, true, "Created playlist \"" + name + "\".");
            sendMyPlaylistList(player, plugin.getDatabase().getPlaylistsByPlayer(player.getUniqueId(), true));
        } else {
            sendPlaylistAck(player, false, "Failed to create playlist.");
        }
    }

    private void handleSetPlaylistBlock(Player player, DataInputStream in) throws java.io.IOException {
        java.util.UUID plId = new java.util.UUID(in.readLong(), in.readLong());
        String raw = readUtf(in);
        org.bukkit.Material mat = org.bukkit.Material.matchMaterial(raw);
        if (mat == null) { sendPlaylistAck(player, false, "That's not a valid block."); return; }
        com.midicraft.data.Playlist pl = plugin.getDatabase().loadPlaylist(plId);
        if (pl == null) { sendPlaylistAck(player, false, "Playlist not found."); return; }
        if (pl.isSystem()) {
            sendPlaylistAck(player, false, "The Liked Songs playlist's icon can't be changed."); return;
        }
        if (!pl.getAuthorUuid().equals(player.getUniqueId()) && !player.hasPermission("midicraft.admin")) {
            sendPlaylistAck(player, false, "You can only change icons on your own playlists."); return;
        }
        pl.setBlock(mat.name());
        plugin.getDatabase().savePlaylist(pl);
        sendPlaylistAck(player, true, "Playlist icon updated to " + mat.name());
    }

    private static void writeUtf(DataOutputStream out, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static String readUtf(DataInputStream in) throws IOException {
        int len = in.readShort() & 0xFFFF;
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
