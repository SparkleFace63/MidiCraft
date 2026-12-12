package com.midicraft.commands;

import com.midicraft.MidiCraft;
import com.midicraft.data.*;
import com.midicraft.engine.SongPlayer;
import com.midicraft.gui.*;
import com.midicraft.midi.MidiImporter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Handles /midi (aliases: /music, /mc), /song, and /like.
 *
 * Permission model:
 *   midicraft.browse / search / play / broadcast / radio / stop / like /
 *   list / info / suggest / playlist.create / playlist.edit / playlist.play /
 *   delete.own / tracks.own
 *   midicraft.admin  — all admin functions
 */
public class MidiCommand implements TabExecutor {

    private final MidiCraft plugin;

    public MidiCommand(MidiCraft plugin) { this.plugin = plugin; }

    // ── Command dispatch ──────────────────────────────────────────────────────

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Only players can use this command."); return true;
        }

        // Standalone shortcuts
        if (cmd.getName().equalsIgnoreCase("song")) { cmdNowPlaying(p); return true; }
        if (cmd.getName().equalsIgnoreCase("like")) { cmdLikeCurrent(p); return true; }

        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "" , "help"  -> cmdHelp(p);
            case "browse"     -> { if (need(p,"midicraft.browse"))   cmdBrowse(p); }
            case "search"     -> { if (need(p,"midicraft.search"))   cmdSearch(p,args); }
            case "play"       -> cmdPlay(p, args);
            case "broadcast"  -> { if (need(p,"midicraft.broadcast")) cmdBroadcast(p); }
            case "stop"       -> { if (need(p,"midicraft.stop"))     cmdStop(p); }
            case "song"       -> cmdNowPlaying(p);
            case "like"       -> cmdLikeCurrent(p);
            case "list"       -> { if (need(p,"midicraft.list"))     cmdList(p,args); }
            case "info"       -> { if (need(p,"midicraft.info"))     cmdInfo(p,args); }
            case "suggest"    -> { if (need(p,"midicraft.suggest"))  cmdSuggest(p,args); }
            case "suggested"  -> { if (need(p,"midicraft.suggest"))  cmdSuggested(p,args); }
            case "delete"     -> cmdDelete(p, args);
            case "tracks"     -> cmdTracks(p, args);
            case "admin"      -> { if (need(p,"midicraft.admin"))    cmdAdmin(p,args); }

            case "playlist","pl" -> cmdPlaylist(p, args);
            default -> err(p, "Unknown command. Type §f/midi §cfor help.");
        }
        return true;
    }

    // ── /midi (help) ─────────────────────────────────────────────────────────

    private void cmdHelp(Player p) {
        boolean admin = p.hasPermission("midicraft.admin");
        p.sendMessage(Component.text("─── §dMidiCraft §8────────────────────────────", NamedTextColor.DARK_GRAY));
        p.sendMessage(Component.text("§8Names with spaces must be wrapped in §f\"quotes\""));

        // Only show sections the player actually has access to
        List<String> lines = new ArrayList<>();

        if (p.hasPermission("midicraft.browse"))
            lines.add("§f/midi browse §8— open the song browser");
        if (p.hasPermission("midicraft.search"))
            lines.add("§f/midi search §7<words> §8— search songs by name or author");
        if (p.hasPermission("midicraft.play")) {
            lines.add("§f/midi play §7<song name> §8— play a song (only you hear it)");
            lines.add("  §8Example: §f/midi play §7\"Bach Cello Suite\"");
        }
        if (p.hasPermission("midicraft.radio"))
            lines.add("§f/midi play random §8— endless shuffle of public songs");
        if (p.hasPermission("midicraft.broadcast"))
            lines.add("§f/midi broadcast §8— toggle whether nearby players hear you");
        if (p.hasPermission("midicraft.stop"))
            lines.add("§f/midi stop §8— stop playback");
        if (p.hasPermission("midicraft.list")) {
            lines.add("§f/midi list §8— list your songs");
            lines.add("§f/midi list §72 §8— page 2");
        }
        if (p.hasPermission("midicraft.info"))
            lines.add("§f/midi info §7<song name> §8— details about a song");
        if (p.hasPermission("midicraft.delete.own"))
            lines.add("§f/midi delete §7<song name> §8— delete one of your songs");
        if (p.hasPermission("midicraft.tracks.own"))
            lines.add("§f/midi tracks §7<song name> §8— edit track volumes, instruments, and transpose");
        if (p.hasPermission("midicraft.suggest")) {
            lines.add("§f/midi suggest §7<url> §7<song name> §8— submit a .mid file for admin approval");
            lines.add("§f/midi suggest §7<url> §7<song name> §7<author> §8— with custom author credit");
            lines.add("§f/midi suggested §8— view and manage your submitted songs");
            lines.add("  §8Example: §f/midi suggest §7https://... \"Moonlight Sonata\" \"Beethoven\"");
        }
        if (!lines.isEmpty()) lines.add("");

        if (admin) {
            lines.add("§8── Admin ─────────────────────────────────────────");
            lines.add("§f/midi admin §8— show all admin commands");
        }

        // Playlist hint
        if (p.hasPermission("midicraft.playlist.create") || p.hasPermission("midicraft.playlist.play")
                || p.hasPermission("midicraft.playlist.edit") || admin) {
            if (!lines.isEmpty()) lines.add("");
            lines.add("§f/midi playlist §8— show playlist commands");
        }

        for (String l : lines) p.sendMessage(Component.text(l));
    }

    // ── /midi browse & search ─────────────────────────────────────────────────

    private void cmdBrowse(Player p) {
        plugin.getGuiManager().openBrowser(p, new SongBrowserGui(plugin, p));
    }

    private void cmdSearch(Player p, String[] args) {
        if (args.length < 2) { usage(p, "/midi search <words>"); return; }
        String query = ArgParser.joined(args, 1);
        SongBrowserGui gui = new SongBrowserGui(plugin, p);
        plugin.getGuiManager().openBrowser(p, gui);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> gui.setQuery(query), 1L);
    }

    // ── /midi play ────────────────────────────────────────────────────────────

    private void cmdPlay(Player p, String[] args) {
        if (args.length < 2) {
            if (need(p, "midicraft.play")) usage(p, "/midi play <song name>");
            return;
        }
        String name = ArgParser.joined(args, 1);

        // Radio
        if (name.equalsIgnoreCase("random")) {
            if (!p.hasPermission("midicraft.radio") && !p.hasPermission("midicraft.admin")) {
                err(p, "You don't have permission to use radio mode."); return;
            }
            plugin.getPlaybackEngine().playRadio(p);
            p.sendMessage(Component.text("📻 Radio started — playing random songs.", NamedTextColor.GREEN));
            return;
        }

        if (!p.hasPermission("midicraft.play") && !p.hasPermission("midicraft.admin")) {
            err(p, "You don't have permission to play songs."); return;
        }

        Song song = findSong(p, name);
        if (song == null) return;
        Song full = plugin.getDatabase().loadSong(song.getId());
        if (full == null) { err(p, "Failed to load song data."); return; }

        plugin.getPlaybackEngine().playSelf(p, full);
        p.sendMessage(Component.text("▶ Playing §e" + full.getName(), NamedTextColor.GREEN));
    }

    // ── /midi broadcast ───────────────────────────────────────────────────────

    private void cmdBroadcast(Player p) {
        if (!plugin.getPlaybackEngine().isPlaying(p.getUniqueId())) {
            err(p, "Nothing is playing. Play a song first, then use /midi broadcast.");
            return;
        }
        String result = plugin.getPlaybackEngine().toggleBroadcast(p);
        p.sendMessage(Component.text("📢 Broadcast: §e" + result, NamedTextColor.GREEN));
    }

    // ── /midi stop ────────────────────────────────────────────────────────────

    private void cmdStop(Player p) {
        if (!plugin.getPlaybackEngine().isPlaying(p.getUniqueId())) {
            p.sendMessage(Component.text("Nothing is playing.", NamedTextColor.GRAY)); return;
        }
        plugin.getPlaybackEngine().stop(p.getUniqueId());
        p.sendMessage(Component.text("⏹ Stopped.", NamedTextColor.YELLOW));
    }

    // ── /song ─────────────────────────────────────────────────────────────────

    private void cmdNowPlaying(Player p) {
        // Check both server-side and client-side (mod) playback
        com.midicraft.mod.ModProtocolHandler modHandler = plugin.getModHandler();
        Song clientSong = (modHandler != null)
            ? modHandler.getClientActiveSong(p.getUniqueId()) : null;
        SongPlayer sp = plugin.getPlaybackEngine().getActiveSongPlayer(p.getUniqueId());

        if (clientSong == null && (sp == null || sp.isStopped())) {
            p.sendMessage(Component.text("Nothing is currently playing.", NamedTextColor.GRAY)); return;
        }

        Song song;
        long elapsedMs, durationMs;
        boolean isClientSide = clientSong != null;

        if (isClientSide) {
            song        = clientSong;
            long startMs = modHandler.getClientStartTime(p.getUniqueId());
            elapsedMs   = System.currentTimeMillis() - startMs;
            durationMs  = song.getDurationTicks() * 50L;
        } else {
            song        = sp.getSong();
            elapsedMs   = sp.getElapsedMs();
            durationMs  = sp.getDurationMs();
        }
        int filled = durationMs > 0 ? (int)(elapsedMs * 20 / durationMs) : 0;
        filled = Math.max(0, Math.min(20, filled));
        String bar = "§a" + "▓".repeat(filled) + "§8" + "░".repeat(20 - filled);

        p.sendMessage(Component.text("─── §e" + song.getName() + " §8──────────────────", NamedTextColor.DARK_GRAY));
        p.sendMessage(Component.text("  §7by §f" + song.getAuthorName()
            + (isClientSide ? " §8[Client]" : (plugin.getPlaybackEngine().isRadio(p.getUniqueId()) ? " §8[Radio]" : ""))
            + (!isClientSide && sp.isSustained() ? " §8[Sustained]" : "")));
        p.sendMessage(Component.text("  " + bar + "  §f" + fmt(elapsedMs) + " §7/ §f" + fmt(durationMs)));
        p.sendMessage(Component.text("  §7Plays: §f" + song.getPlayCount()
            + "  §7Likes: §f" + song.getLikes()
            + (!isClientSide && sp.isPaused() ? "  §e[Paused]" : "")
            + (!isClientSide && plugin.getPlaybackEngine().isBroadcasting(p.getUniqueId()) ? "  §b[Broadcasting]" : "")));
        boolean alreadyLiked = plugin.getDatabase().hasLiked(p.getUniqueId(), song.getId());
        p.sendMessage(Component.text("  §8Type §a/like §8to " + (alreadyLiked ? "§cunlike" : "§alike") + " this song"));
    }

    // ── /like ─────────────────────────────────────────────────────────────────

    private void cmdLikeCurrent(Player p) {
        if (!p.hasPermission("midicraft.like") && !p.hasPermission("midicraft.admin")) {
            err(p, "You don't have permission to like songs."); return;
        }
        // Check both server-side and client-side (mod) playback
        com.midicraft.mod.ModProtocolHandler modHandler2 = plugin.getModHandler();
        Song song = (modHandler2 != null) ? modHandler2.getEffectiveSong(p) : null;
        if (song == null) {
            SongPlayer sp2 = plugin.getPlaybackEngine().getActiveSongPlayer(p.getUniqueId());
            if (sp2 != null && !sp2.isStopped()) song = sp2.getSong();
        }
        if (song == null) {
            err(p, "Nothing is currently playing."); return;
        }
        boolean liked = plugin.getDatabase().toggleLike(p.getUniqueId(), song.getId(), p.getName());
        p.sendMessage(Component.text(liked ? "❤ Liked: " : "♡ Unliked: ",
                liked ? NamedTextColor.RED : NamedTextColor.GRAY)
            .append(Component.text(song.getName(), NamedTextColor.YELLOW)));
    }

    // ── /midi list / info / delete / tracks / rename ──────────────────────────

    private void cmdList(Player p, String[] args) {
        int page = 1;
        if (args.length >= 2) { try { page = Math.max(1,Integer.parseInt(args[1])); } catch (NumberFormatException ignored) {} }
        int sz = 10;
        List<Song> songs = plugin.getDatabase().getSongsByPlayer(p.getUniqueId(), true);
        if (songs.isEmpty()) { p.sendMessage(Component.text("You have no songs.", NamedTextColor.GRAY)); return; }
        int pages = Math.max(1,(int)Math.ceil(songs.size()/(double)sz));
        page = Math.min(page,pages);
        int start=(page-1)*sz, end=Math.min(start+sz,songs.size());
        p.sendMessage(Component.text("─── §eSongs §8(" + page + "/" + pages + ") ──────────────", NamedTextColor.DARK_GRAY));
        for (int i=start;i<end;i++) {
            Song s = songs.get(i);
            p.sendMessage(Component.text("  §e" + s.getName()
                + "  §8by §7" + s.getAuthorName()
                + "  §8♪" + s.getPlayCount() + " ❤" + s.getLikes()
                + (s.isPublic() ? "" : " §8[private]")));
        }
        if (page < pages) p.sendMessage(Component.text("§7Next: §f/midi list " + (page+1), NamedTextColor.GRAY));
    }

    private void cmdInfo(Player p, String[] args) {
        if (args.length < 2) { usage(p,"/midi info <song name>"); return; }
        Song song = findSong(p, ArgParser.joined(args,1));
        if (song == null) return;
        Song full = plugin.getDatabase().loadSong(song.getId());
        if (full == null) { err(p,"Failed to load song data."); return; }
        p.sendMessage(Component.text("─── §e" + full.getName() + " §8──────────────────", NamedTextColor.DARK_GRAY));
        p.sendMessage(Component.text("  §7Author: §f" + full.getAuthorName()));
        p.sendMessage(Component.text("  §7Tracks: §f" + full.getTracks().size() + "  §7Notes: §f" + full.totalNoteCount()));
        p.sendMessage(Component.text("  §7Plays:  §f" + full.getPlayCount() + "  §7Likes: §f" + full.getLikes()));
        p.sendMessage(Component.text("  §7Public: §f" + (full.isPublic() ? "Yes" : "No")));
    }

    private void cmdDelete(Player p, String[] args) {
        if (args.length < 2) { usage(p,"/midi delete <song name>"); return; }
        String name = ArgParser.joined(args, 1);
        Song song = findSong(p, name);
        if (song == null) return;

        boolean isOwn = song.getAuthorUuid().equals(p.getUniqueId());
        if (!isOwn && !p.hasPermission("midicraft.admin")) {
            err(p, "You can only delete your own songs."); return;
        }
        if (isOwn && !p.hasPermission("midicraft.delete.own") && !p.hasPermission("midicraft.admin")) {
            err(p, "You don't have permission to delete songs."); return;
        }

        if (plugin.getDatabase().deleteSong(song.getId()))
            p.sendMessage(Component.text("✔ Deleted §e" + song.getName(), NamedTextColor.GREEN));
        else err(p, "Failed to delete the song.");
    }

    private void cmdTracks(Player p, String[] args) {
        if (args.length < 2) { usage(p,"/midi tracks <song name>"); return; }
        String name = ArgParser.joined(args, 1);
        Song song = findSong(p, name);
        if (song == null) return;

        boolean isOwn = song.getAuthorUuid().equals(p.getUniqueId());
        if (!isOwn && !p.hasPermission("midicraft.admin")) {
            err(p, "You can only edit your own songs."); return;
        }
        if (isOwn && !p.hasPermission("midicraft.tracks.own") && !p.hasPermission("midicraft.admin")) {
            err(p, "You don't have permission to edit tracks."); return;
        }

        Song full = plugin.getDatabase().loadSong(song.getId());
        if (full == null) { err(p,"Failed to load song data."); return; }
        if (full.getTracks().isEmpty()) { err(p,"This song has no tracks."); return; }
        plugin.getGuiManager().openTrackEditor(p, new TrackEditorGui(plugin, p, full));
    }

    private void cmdRename(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args, 2);
        if (tokens.size() < 2) { usage(p, "/midi admin rename <old name> <new name>"); return; }
        String newName = tokens.get(tokens.size() - 1);
        String oldName = String.join(" ", tokens.subList(0, tokens.size() - 1));

        Song song = findSongAdmin(p, oldName);
        if (song == null) return;
        if (newName.length() > 48) { err(p, "Name too long (max 48 characters)."); return; }

        if (!plugin.getDatabase().setSongName(song.getId(), newName)) { err(p, "Failed to rename song."); return; }
        p.sendMessage(Component.text("✔ Renamed to §e" + newName, NamedTextColor.GREEN));
    }

    // ── Admin: setauthor, setblock, sustained, import, review, admin ──────────

    private void cmdSetAuthor(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args, 2);
        if (tokens.size() < 2) { usage(p, "/midi admin setauthor <song name> <display name>"); return; }
        String newAuthor = tokens.get(tokens.size() - 1);
        String songName  = String.join(" ", tokens.subList(0, tokens.size() - 1));
        Song song = findSongAdmin(p, songName);
        if (song == null) return;
        if (plugin.getDatabase().setSongAuthor(song.getId(), newAuthor))
            p.sendMessage(Component.text("✔ §e\"" + song.getName() + "\"§a credited to §e" + newAuthor, NamedTextColor.GREEN));
        else err(p, "Failed to update author.");
    }

    private void cmdSetBlock(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args, 2);
        if (tokens.size() < 2) { usage(p, "/midi admin setblock <song name> <material>"); return; }

        String matName  = tokens.get(tokens.size() - 1).toUpperCase(Locale.ROOT);
        String songName = String.join(" ", tokens.subList(0, tokens.size() - 1));

        // Validate material exists (any item/block in vanilla, not just blocks)
        Material mat;
        try { mat = Material.valueOf(matName); }
        catch (IllegalArgumentException e) {
            err(p, "§f" + matName + "§c is not a valid material name."); return;
        }

        Song song = findSong(p, songName);
        if (song == null) return;

        boolean isOwn = song.getAuthorUuid().equals(p.getUniqueId());
        if (!isOwn && !p.hasPermission("midicraft.admin")) {
            err(p, "You can only change icons on your own songs."); return;
        }
        if (isOwn && !p.hasPermission("midicraft.admin")) {
            err(p, "Changing song icons requires §fmidicraft.admin§c permission."); return;
        }

        if (plugin.getDatabase().setSongBlock(song.getId(), mat.name()))
            p.sendMessage(Component.text("✔ Icon for §e\"" + song.getName() + "\"§a set to §f" + mat.name(), NamedTextColor.GREEN));
        else err(p, "Failed to update song icon.");
    }

    private void cmdSustained(Player p) {
        boolean now = plugin.getPlaybackEngine().toggleSustained();
        p.sendMessage(Component.text("🎵 Sustained notes: " + (now ? "§aON" : "§cOFF")
            + " §8(applies to all currently playing songs)", NamedTextColor.YELLOW));
    }

    private void cmdImport(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args, 2);
        if (tokens.size() < 2) { usage(p, "/midi admin import <filename.mid> <song name>"); return; }

        String filename = tokens.get(0);
        String songName = String.join(" ", tokens.subList(1, tokens.size()));
        if (!filename.toLowerCase(Locale.ROOT).endsWith(".mid")) {
            err(p, "Only .mid files are supported."); return;
        }
        if (songName.length() > 48) { err(p,"Song name too long (max 48 characters)."); return; }
        if (plugin.getDatabase().songNameExists(p.getUniqueId(), songName)) {
            err(p, "You already have a song named §f\"" + songName + "\"§c. Delete it first or choose a different name."); return;
        }

        // Apply config limits to importer
        MidiImporter.MAX_TRACKS         = plugin.getConfig().getInt("midi-max-tracks", 32);
        MidiImporter.MAX_NOTES          = plugin.getConfig().getInt("midi-max-notes", 100000);
        MidiImporter.MAX_DURATION_TICKS = plugin.getConfig().getLong("midi-max-duration-ticks", 36000);

        String midiDir = plugin.getConfig().getString("midi-import-dir", "midi");
        File midiFile  = new File(plugin.getDataFolder(), midiDir + File.separator + filename);
        if (!midiFile.exists()) {
            err(p, "File not found: §f" + midiDir + "/" + filename); return;
        }

        p.sendMessage(Component.text("⟳ Importing §e" + filename + "§7…", NamedTextColor.GRAY));
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Song song = MidiImporter.importMidi(midiFile, songName, p.getUniqueId(), p.getName());
                song.setBlock(com.midicraft.MidiCraft.nextDisc());
                plugin.getDatabase().saveSong(song);
                // Copy raw .mid to songs folder for client mod access
                try {
                    java.io.File songDir = new java.io.File(plugin.getDataFolder(), "songs");
                    songDir.mkdirs();
                    java.io.File dest = new java.io.File(songDir, song.getId() + ".mid");
                    java.nio.file.Files.copy(midiFile.toPath(), dest.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    plugin.getDatabase().setSongFilePath(song.getId(), dest.getAbsolutePath());
                } catch (Exception ignored) {}
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    p.sendMessage(Component.text("✔ Imported §e" + songName
                        + "§a — §e" + song.getTracks().size() + " §atracks, §e"
                        + song.totalNoteCount() + " §anotes", NamedTextColor.GREEN)));
            } catch (Exception ex) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    err(p, "Import failed: §f" + ex.getMessage()));
            }
        });
    }

    private void cmdReview(Player p) {
        int pending = plugin.getDatabase().getPendingSubmissionCount();
        if (pending == 0) {
            p.sendMessage(Component.text("No pending submissions.", NamedTextColor.GREEN)); return;
        }
        plugin.getGuiManager().openSubmissionGui(p, new SubmissionReviewGui(plugin, p));
    }

    private void cmdAdmin(Player p, String[] args) {
        if (args.length < 2) {
            p.sendMessage(Component.text("─── §cAdmin Commands §8──────────────────────", NamedTextColor.DARK_GRAY));
            p.sendMessage(Component.text("§f/midi admin import §7<filename.mid> §7<song name>"));
            p.sendMessage(Component.text("§f/midi admin rename §7<old name> §7<new name>"));
            p.sendMessage(Component.text("§f/midi admin setauthor §7<song name> §7<display name>"));
            p.sendMessage(Component.text("§f/midi admin setblock §7<song name> §7<material>"));
            p.sendMessage(Component.text("§f/midi admin delete §7<song name> §8— delete any song"));
            p.sendMessage(Component.text("§f/midi admin sustained §8— toggle sustained notes (server-wide)"));
            p.sendMessage(Component.text("§f/midi admin review §8— review player song submissions"));
            p.sendMessage(Component.text("§f/midi admin soundfonts §8— list/approve/reject shared soundfonts"));
            p.sendMessage(Component.text("§f/midi admin stop §7<selector> §8— stop playback for players"));
            p.sendMessage(Component.text("§f/midi admin play §7<selector> §7<song name>"));
            p.sendMessage(Component.text("  §8Selectors: §f@a §8all, §f@p §8nearest, §f@r §8random, §fPlayerName, §f@a[tag=x]"));
            p.sendMessage(Component.text("§f/midi admin setradius §7<blocks>"));
            p.sendMessage(Component.text("§f/midi admin reimport §7<song name|all> §8— rebuild songs from their"
                + " original .mid (better drums and track names; resets track edits)"));
            return;
        }
        switch (args[1].toLowerCase()) {
            case "import"    -> cmdImport(p, args);
            case "rename"    -> cmdRename(p, args);
            case "setauthor" -> cmdSetAuthor(p, args);
            case "setblock"  -> cmdSetBlock(p, args);
            case "delete"    -> cmdAdminDelete(p, args);
            case "sustained" -> cmdSustained(p);
            case "review"    -> cmdReview(p);
            case "soundfonts", "sf" -> cmdAdminSoundfonts(p, args);
            case "stop"      -> cmdAdminStop(p, args);
            case "play"      -> cmdAdminPlay(p, args);
            case "setradius" -> cmdSetRadius(p, args);
            case "reimport"  -> cmdReimport(p, args);
            default -> err(p, "Unknown admin subcommand. Type §f/midi admin §cfor help.");
        }
    }

    /**
     * Rebuilds songs from their stored original .mid with the current importer. Keeps each song's id,
     * name, credit, icon, likes, plays and playlists; replaces its tracks (track edits are reset).
     */
    private void cmdReimport(Player p, String[] args) {
        String target = ArgParser.joined(args, 2).trim();
        if (target.isEmpty()) { usage(p, "/midi admin reimport <song name|all>"); return; }
        List<UUID> ids;
        if (target.equalsIgnoreCase("all")) {
            ids = plugin.getDatabase().getAllSongIds();
        } else {
            Song song = findSongAdmin(p, target);
            if (song == null) return;
            ids = List.of(song.getId());
        }
        MidiImporter.MAX_TRACKS         = plugin.getConfig().getInt("midi-max-tracks", 32);
        MidiImporter.MAX_NOTES          = plugin.getConfig().getInt("midi-max-notes", 100000);
        MidiImporter.MAX_DURATION_TICKS = plugin.getConfig().getLong("midi-max-duration-ticks", 36000);
        p.sendMessage(Component.text("Re-importing " + ids.size() + " song(s)…", NamedTextColor.GRAY));

        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            int ok = 0, noFile = 0, failed = 0;
            for (UUID id : ids) {
                try {
                    String path = plugin.getDatabase().getSongFilePath(id);
                    java.io.File file = path == null ? null : new java.io.File(path);
                    Song meta = plugin.getDatabase().loadSongMeta(id);
                    if (meta == null) { failed++; continue; }
                    // No original, or only a rebuilt copy: re-importing would lose detail, so leave it
                    if (file == null || !file.exists()
                            || com.midicraft.midi.MidiExporter.looksExported(file)) { noFile++; continue; }
                    Song fresh = MidiImporter.importMidi(file, meta.getName(), meta.getAuthorUuid(), meta.getAuthorName());
                    for (com.midicraft.data.Track t : fresh.getTracks()) meta.addTrack(t);
                    if (plugin.getDatabase().saveSong(meta)) ok++; else failed++;
                } catch (Exception e) {
                    failed++;
                    plugin.getLogger().warning("Re-import failed for song " + id + ": " + e.getMessage());
                }
            }
            final int fOk = ok, fNo = noFile, fFail = failed;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                p.sendMessage(Component.text("✔ Re-imported " + fOk + " song(s).", NamedTextColor.GREEN));
                if (fNo > 0) p.sendMessage(Component.text(fNo + " skipped: no original .mid stored.", NamedTextColor.YELLOW));
                if (fFail > 0) p.sendMessage(Component.text(fFail + " failed (see server log).", NamedTextColor.RED));
            });
        });
    }

    private void cmdAdminSoundfonts(Player p, String[] args) {
        if (!p.hasPermission("midicraft.admin")) { err(p, "You don't have permission to do that."); return; }
        com.midicraft.mod.ModProtocolHandler mod = plugin.getModHandler();
        if (mod == null) { err(p, "Soundfont sharing is unavailable on this server."); return; }

        // approve / reject a specific file
        if (args.length >= 4 && (args[2].equalsIgnoreCase("approve") || args[2].equalsIgnoreCase("reject"))) {
            boolean approve = args[2].equalsIgnoreCase("approve");
            String filename = ArgParser.joined(args, 3);
            boolean ok = approve ? mod.approveSoundfont(filename, p) : mod.rejectSoundfont(filename, p);
            if (ok) p.sendMessage(Component.text((approve ? "✔ Approved §e" : "✖ Rejected §e") + filename,
                    approve ? NamedTextColor.GREEN : NamedTextColor.RED));
            return;  // approve/reject already message the actor on failure
        }

        // otherwise: list what's pending
        java.util.List<java.io.File> pending = mod.pendingSoundfontFiles();
        if (pending.isEmpty()) {
            p.sendMessage(Component.text("No soundfonts are waiting for approval.", NamedTextColor.GRAY));
            return;
        }
        p.sendMessage(Component.text("─── §dPending Soundfonts §8(" + pending.size() + ") ───────", NamedTextColor.DARK_GRAY));
        for (java.io.File f : pending) {
            String name = f.getName();
            p.sendMessage(Component.text("§f" + name + " §8— by §7" + mod.pendingUploaderName(name)));
        }
        p.sendMessage(Component.text("§7Approve: §f/midi admin soundfonts approve §7<file>"));
        p.sendMessage(Component.text("§7Reject:  §f/midi admin soundfonts reject §7<file>"));
    }

    private void cmdAdminDelete(Player p, String[] args) {
        // /midi admin delete <song name> — can delete anyone's song
        if (args.length < 3) { usage(p, "/midi admin delete <song name>"); return; }
        String name = ArgParser.joined(args, 2);
        Song song = findSongAdmin(p, name);
        if (song == null) return;
        if (plugin.getDatabase().deleteSong(song.getId()))
            p.sendMessage(Component.text("✔ Deleted §e" + song.getName(), NamedTextColor.GREEN));
        else err(p, "Failed to delete the song.");
    }

    private void cmdAdminPlay(Player p, String[] args) {
        // /midi admin play <selector> <song name>
        if (args.length < 4) {
            usage(p, "/midi admin play <selector> <song name>");
            p.sendMessage(Component.text("§8Selectors: §f@a §8(all), §f@p §8(nearest), §f@r §8(random), §fPlayerName, §f@a[tag=bob]", NamedTextColor.DARK_GRAY));
            return;
        }
        String selector = args[2];
        String songName = ArgParser.joined(args, 3);

        // Resolve selector
        List<Player> targets;
        try {
            targets = Bukkit.selectEntities(p, selector).stream()
                    .filter(e -> e instanceof Player)
                    .map(e -> (Player) e)
                    .collect(Collectors.toList());
        } catch (IllegalArgumentException e) {
            // Not a selector — try as a plain player name
            Player target = Bukkit.getPlayerExact(selector);
            if (target == null) {
                err(p, "Player §f" + selector + "§c not found or is offline."); return;
            }
            targets = List.of(target);
        }

        if (targets.isEmpty()) {
            err(p, "No players matched §f" + selector + "§c."); return;
        }

        Song song = findSongAdmin(p, songName);
        if (song == null) return;

        plugin.getPlaybackEngine().playForPlayers(targets, song);
        p.sendMessage(Component.text("▶ Playing §e" + song.getName()
            + "§a for §e" + targets.size() + "§a player(s): §7"
            + targets.stream().map(Player::getName).collect(Collectors.joining(", ")),
            NamedTextColor.GREEN));
    }

    private void cmdAdminStop(Player p, String[] args) {
        // /midi admin stop <selector>
        if (args.length < 3) {
            usage(p, "/midi admin stop <selector>");
            p.sendMessage(Component.text("§8Selectors: §f@a §8(all), §f@p §8(nearest), §fPlayerName", NamedTextColor.DARK_GRAY));
            return;
        }
        String selector = args[2];
        List<Player> targets;
        try {
            targets = Bukkit.selectEntities(p, selector).stream()
                    .filter(e -> e instanceof Player)
                    .map(e -> (Player) e)
                    .collect(Collectors.toList());
        } catch (IllegalArgumentException e) {
            Player target = Bukkit.getPlayerExact(selector);
            if (target == null) { err(p, "Player §f" + selector + "§c not found or is offline."); return; }
            targets = List.of(target);
        }
        if (targets.isEmpty()) { err(p, "No players matched §f" + selector + "§c."); return; }
        targets.forEach(t -> plugin.getPlaybackEngine().stop(t.getUniqueId()));
        p.sendMessage(Component.text("⏹ Stopped playback for §e" + targets.size()
            + "§a player(s): §7" + targets.stream().map(Player::getName).collect(Collectors.joining(", ")),
            NamedTextColor.GREEN));
    }

        private void cmdSetRadius(Player p, String[] args) {
        if (args.length < 3) { usage(p, "/midi admin setradius <blocks>"); return; }
        try {
            double radius = Double.parseDouble(args[2]);
            double max    = plugin.getConfig().getDouble("max-broadcast-radius", 64);
            if (radius <= 0) { err(p,"Radius must be greater than 0."); return; }
            radius = Math.min(radius, max);
            plugin.getPlaybackEngine().setBroadcastRadius(radius);
            p.sendMessage(Component.text("✔ Broadcast radius set to §e" + (int)radius + " §ablocks.", NamedTextColor.GREEN));
        } catch (NumberFormatException e) {
            err(p, "§f" + args[2] + "§c is not a valid number.");
        }
    }

    // ── /midi suggest ─────────────────────────────────────────────────────────

    private void cmdSuggested(Player p, String[] args) {
        List<Submission> subs = plugin.getDatabase().getSubmissionsByPlayer(p.getUniqueId());
        if (subs.isEmpty()) {
            p.sendMessage(Component.text("You haven't submitted any songs yet. Use §f/midi suggest §7to submit one.", NamedTextColor.GRAY));
            return;
        }
        plugin.getGuiManager().openMySubmissionsGui(p, new MySubmissionsGui(plugin, p));
    }


    private void cmdSuggest(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args, 1);
        if (tokens.size() < 2) {
            usage(p, "/midi suggest <url> <song name> [author]");
            p.sendMessage(Component.text("The link must download the .mid file directly (not a web page"
                + " showing it). Google Drive share links work. Put names with spaces in \"quotes\".",
                NamedTextColor.GRAY));
            p.sendMessage(Component.text("Need help? Ask SparkleFace63, or search \"google drive how to get"
                + " download link\" and use that link.", NamedTextColor.DARK_GRAY));
            return;
        }

        String url           = tokens.get(0);
        String songName      = tokens.get(1);
        String displayAuthor = tokens.size() >= 3
                ? String.join(" ", tokens.subList(2, tokens.size()))
                : p.getName();

        if (songName.length() > 48)  { err(p,"Song name too long (max 48 characters)."); return; }
        if (!url.startsWith("http")) { err(p,"URL must start with http:// or https://"); return; }
        if (plugin.getDatabase().hasPendingSubmission(p.getUniqueId(), songName)) {
            err(p,"You already have a pending submission named §f\"" + songName + "\"§c."); return;
        }
        String limitMsg = plugin.songLimitMessage(p);
        if (limitMsg != null) { err(p, limitMsg); return; }

        // Apply config limits before download
        MidiImporter.MAX_TRACKS         = plugin.getConfig().getInt("midi-max-tracks", 32);
        MidiImporter.MAX_NOTES          = plugin.getConfig().getInt("midi-max-notes", 100000);
        MidiImporter.MAX_DURATION_TICKS = plugin.getConfig().getLong("midi-max-duration-ticks", 36000);

        p.sendMessage(Component.text("⟳ Downloading and validating…", NamedTextColor.GRAY));
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                // Normalise Google Drive share links
                String normalizedUrl = url;
                if (url.contains("drive.google.com/file/d/")) {
                    String fileId = url.replaceAll(".*drive\\.google\\.com/file/d/([^/]+).*", "$1");
                    normalizedUrl = "https://drive.google.com/uc?export=download&id=" + fileId;
                }

                java.net.HttpURLConnection conn = com.midicraft.util.SafeDownload.open(normalizedUrl);

                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    final int c = code;
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                        err(p, "Server returned HTTP " + c + " — check the URL."));
                    return;
                }

                String contentType = Optional.ofNullable(conn.getContentType()).orElse("").toLowerCase();
                boolean html = contentType.contains("text/html") || contentType.contains("application/json");
                if (html) {
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                        err(p, "URL returned a web page instead of a file. Make sure it's a direct download link."));
                    return;
                }

                int maxMb    = plugin.getConfig().getInt("max-submission-size-mb", 5);
                int maxBytes = maxMb * 1024 * 1024;
                if (conn.getContentLength() > maxBytes) {
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                        err(p, "File is too large (max " + maxMb + " MB)."));
                    return;
                }

                File subDir = new File(plugin.getDataFolder(), "submissions");
                subDir.mkdirs();
                File dest = new File(subDir, java.util.UUID.randomUUID() + ".mid");

                // Download into memory first (up to maxBytes) so we can check
                // the magic bytes before writing anything to disk.
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = conn.getInputStream()) {
                    byte[] buf = new byte[8192];
                    int read; long total = 0;
                    while ((read = in.read(buf)) != -1) {
                        total += read;
                        if (total > maxBytes) {
                            plugin.getServer().getScheduler().runTask(plugin, () ->
                                err(p, "File exceeded " + maxMb + " MB during download."));
                            return;
                        }
                        baos.write(buf, 0, read);
                    }
                }

                byte[] fileBytes = baos.toByteArray();

                // Check MIDI magic bytes: all valid MIDI files start with "MThd" (0x4D546864)
                if (fileBytes.length < 4
                        || fileBytes[0] != 0x4D || fileBytes[1] != 0x54
                        || fileBytes[2] != 0x68 || fileBytes[3] != 0x64) {
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                        err(p, "The downloaded file is not a MIDI file. Only .mid files are accepted."));
                    return;
                }

                // Write to disk now that we know it's a MIDI
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
                    out.write(fileBytes);
                }

                // Parse validation
                try {
                    MidiImporter.importMidi(dest, songName, p.getUniqueId(), p.getName());
                } catch (Exception parseEx) {
                    dest.delete();
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                        err(p, "File downloaded but is not a valid MIDI: §f" + parseEx.getMessage()));
                    return;
                }

                Submission sub = new Submission(p.getUniqueId(), p.getName(),
                        songName, displayAuthor, url, dest.getAbsolutePath());
                plugin.getDatabase().saveSubmission(sub);

                final String fa = displayAuthor;
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    p.sendMessage(Component.text("✔ Submitted §e" + songName
                        + "§a (credited to §e" + fa + "§a). An admin will review it soon.", NamedTextColor.GREEN));
                    int pending = plugin.getDatabase().getPendingSubmissionCount();
                    Bukkit.getOnlinePlayers().stream()
                        .filter(op -> op.hasPermission("midicraft.admin"))
                        .forEach(op -> op.sendMessage(Component.text(
                            "📥 §e" + p.getName() + "§7 submitted §e" + songName
                            + "§7 — §f" + pending + "§7 pending. Use §f/midi admin review§7 to review.",
                            NamedTextColor.GOLD)));
                });
            } catch (Exception e) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    err(p, "Download failed: §f" + e.getMessage()));
            }
        });
    }

    // ── /midi playlist ────────────────────────────────────────────────────────

    private void cmdPlaylist(Player p, String[] args) {
        String sub = args.length < 2 ? "" : args[1].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "", "help" -> cmdPlaylistHelp(p);
            case "create"   -> { if (need(p,"midicraft.playlist.create")) plCreate(p,args); }
            case "delete"   -> plDelete(p,args);
            case "add"      -> { if (need(p,"midicraft.playlist.edit"))   plAdd(p,args); }
            case "remove"   -> { if (need(p,"midicraft.playlist.edit"))   plRemove(p,args); }
            case "play"     -> { if (need(p,"midicraft.playlist.play"))   plPlay(p,args); }
            case "list"     -> { if (need(p,"midicraft.list"))            plList(p,args); }
            case "info"     -> { if (need(p,"midicraft.info"))            plInfo(p,args); }
            case "like"     -> { if (need(p,"midicraft.like"))            plLike(p,args); }
            case "browse"   -> { if (need(p,"midicraft.browse"))          plBrowse(p); }
            case "search"   -> { if (need(p,"midicraft.search"))          plSearch(p,args); }
            case "setblock" -> { if (need(p,"midicraft.admin"))           plSetBlock(p,args); }
            default -> err(p,"Unknown playlist command. Type §f/midi playlist §cfor help.");
        }
    }

    private void cmdPlaylistHelp(Player p) {
        boolean admin = p.hasPermission("midicraft.admin");
        p.sendMessage(Component.text("─── §dPlaylist Commands §8────────────────────", NamedTextColor.DARK_GRAY));
        List<String> lines = new ArrayList<>();

        if (p.hasPermission("midicraft.playlist.create")) {
            lines.add("§f/midi playlist create §7<name> §8— create a new playlist");
            lines.add("§f/midi playlist create §7<name> §7<material> §8— with a custom icon");
            lines.add("  §8Example: §f/midi playlist create \"Chill Vibes\" GOLD_BLOCK");
        }
        if (p.hasPermission("midicraft.playlist.edit")) {
            lines.add("§f/midi playlist add §7<playlist name> §7<song name> §8— add a song");
            lines.add("§f/midi playlist remove §7<playlist name> §7<song name> §8— remove a song");
        }
        if (p.hasPermission("midicraft.playlist.play"))
            lines.add("§f/midi playlist play §7<playlist name> §8— shuffle play a playlist");
        if (p.hasPermission("midicraft.list")) {
            lines.add("§f/midi playlist list §8— list your playlists");
            lines.add("§f/midi playlist info §7<playlist name> §8— details about a playlist");
        }
        if (p.hasPermission("midicraft.like"))
            lines.add("§f/midi playlist like §7<playlist name> §8— like or unlike a playlist");
        if (p.hasPermission("midicraft.browse"))
            lines.add("§f/midi playlist browse §8— browse public playlists");
        if (p.hasPermission("midicraft.search"))
            lines.add("§f/midi playlist search §7<words> §8— search public playlists");
        if (admin) {
            lines.add("§f/midi playlist delete §7<playlist name> §8— delete a playlist");
            lines.add("§f/midi playlist setblock §7<playlist name> §7<material> §8— change icon");
        }
        if (lines.isEmpty()) {
            err(p, "You don't have permission to use playlists."); return;
        }
        for (String l : lines) p.sendMessage(Component.text(l));
    }

    private void plCreate(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args, 2);
        if (tokens.isEmpty()) { usage(p, "/midi playlist create <name>"); return; }
        String name  = tokens.get(0);
        String block = tokens.size() >= 2 ? tokens.get(1).toUpperCase(Locale.ROOT) : "JUKEBOX";
        try { Material.valueOf(block); } catch (IllegalArgumentException e) {
            err(p, "§f" + block + "§c is not a valid material name."); return;
        }
        if (name.length() > 48) { err(p,"Playlist name too long (max 48 characters)."); return; }
        if (plugin.getDatabase().playlistNameExists(p.getUniqueId(), name)) {
            err(p, "You already have a playlist named §f\"" + name + "\"§c."); return;
        }
        Playlist pl = new Playlist(name, p.getUniqueId(), p.getName(), block);
        if (plugin.getDatabase().savePlaylist(pl))
            p.sendMessage(Component.text("✔ Created playlist §e" + name, NamedTextColor.GREEN));
        else err(p, "Failed to create playlist.");
    }

    private void plDelete(Player p, String[] args) {
        if (args.length < 3) { usage(p,"/midi playlist delete <name>"); return; }
        Playlist pl = findPlaylist(p, ArgParser.joined(args,2));
        if (pl == null) return;
        if (pl.isSystem()) { err(p,"The §eLiked Songs§c playlist cannot be deleted."); return; }
        if (!pl.getAuthorUuid().equals(p.getUniqueId()) && !p.hasPermission("midicraft.admin")) {
            err(p,"You can only delete your own playlists."); return;
        }
        if (!p.hasPermission("midicraft.admin") && pl.getAuthorUuid().equals(p.getUniqueId())) {
            err(p,"Deleting playlists requires §fmidicraft.admin§c permission."); return;
        }
        if (plugin.getDatabase().deletePlaylist(pl.getId()))
            p.sendMessage(Component.text("✔ Deleted playlist §e" + pl.getName(), NamedTextColor.GREEN));
        else err(p,"Failed to delete playlist.");
    }

    private void plAdd(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args, 2);
        if (tokens.size() < 2) { usage(p,"/midi playlist add <playlist name> <song name>"); return; }
        Playlist pl = findPlaylist(p, tokens.get(0));
        if (pl == null) return;
        if (!pl.getAuthorUuid().equals(p.getUniqueId()) && !p.hasPermission("midicraft.admin")) {
            err(p,"You can only edit your own playlists."); return;
        }
        String songName = String.join(" ", tokens.subList(1, tokens.size()));
        Song song = findSong(p, songName);
        if (song == null) return;
        if (plugin.getDatabase().isSongInPlaylist(pl.getId(), song.getId())) {
            err(p,"§e\"" + song.getName() + "\"§c is already in §e\"" + pl.getName() + "\""); return;
        }
        if (plugin.getDatabase().addSongToPlaylist(pl.getId(), song.getId())) {
            if (pl.isSystem() && !plugin.getDatabase().hasLiked(p.getUniqueId(), song.getId())) {
                plugin.getDatabase().toggleLike(p.getUniqueId(), song.getId(), p.getName());
                p.sendMessage(Component.text("❤ Liked §e" + song.getName(), NamedTextColor.RED));
            } else {
                p.sendMessage(Component.text("✔ Added §e\"" + song.getName() + "\"§a to §e\"" + pl.getName() + "\"", NamedTextColor.GREEN));
            }
        } else err(p,"Failed to add song.");
    }

    private void plRemove(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args, 2);
        if (tokens.size() < 2) { usage(p,"/midi playlist remove <playlist name> <song name>"); return; }
        Playlist pl = findPlaylist(p, tokens.get(0));
        if (pl == null) return;
        if (!pl.getAuthorUuid().equals(p.getUniqueId()) && !p.hasPermission("midicraft.admin")) {
            err(p,"You can only edit your own playlists."); return;
        }
        String songName = String.join(" ", tokens.subList(1, tokens.size()));
        Song song = findSong(p, songName);
        if (song == null) return;
        if (plugin.getDatabase().removeSongFromPlaylist(pl.getId(), song.getId())) {
            if (pl.isSystem() && plugin.getDatabase().hasLiked(p.getUniqueId(), song.getId())) {
                plugin.getDatabase().toggleLike(p.getUniqueId(), song.getId(), p.getName());
                p.sendMessage(Component.text("♡ Unliked §e" + song.getName(), NamedTextColor.GRAY));
            } else {
                p.sendMessage(Component.text("✔ Removed §e\"" + song.getName() + "\"§c from §e\"" + pl.getName() + "\"", NamedTextColor.GREEN));
            }
        } else err(p,"Song not found in that playlist.");
    }

    private void plPlay(Player p, String[] args) {
        if (args.length < 3) { usage(p,"/midi playlist play <name>"); return; }
        Playlist pl = findPlaylist(p, ArgParser.joined(args,2));
        if (pl == null) return;
        Playlist full = plugin.getDatabase().loadPlaylist(pl.getId());
        if (full == null || full.getSongIds().isEmpty()) { err(p,"This playlist is empty."); return; }
        plugin.getPlaybackEngine().playPlaylist(p, full);
        p.sendMessage(Component.text("🔀 Shuffling §e\"" + full.getName() + "\"§a — " + full.getSongIds().size() + " songs", NamedTextColor.GREEN));
    }

    private void plList(Player p, String[] args) {
        int page=1;
        if (args.length>=3) { try { page=Math.max(1,Integer.parseInt(args[2])); } catch (NumberFormatException ignored) {} }
        int sz=10;
        List<Playlist> pls = plugin.getDatabase().getPlaylistsByPlayer(p.getUniqueId(),true);
        if (pls.isEmpty()) { p.sendMessage(Component.text("You have no playlists.",NamedTextColor.GRAY)); return; }
        int pages=Math.max(1,(int)Math.ceil(pls.size()/(double)sz)); page=Math.min(page,pages);
        int start=(page-1)*sz, end=Math.min(start+sz,pls.size());
        p.sendMessage(Component.text("─── §dPlaylists §8(" + page + "/" + pages + ") ─────────────", NamedTextColor.DARK_GRAY));
        for (int i=start;i<end;i++) {
            Playlist pl=pls.get(i);
            p.sendMessage(Component.text("  " + (pl.isSystem()?"§6⭐ ":"§d") + pl.getName()
                + "  §8" + pl.getSongCount() + " songs  ♪" + pl.getPlayCount() + " ❤" + pl.getLikes()
                + (pl.isPublic()?"":" §8[private]")));
        }
        if (page<pages) p.sendMessage(Component.text("§7Next: §f/midi playlist list " + (page+1), NamedTextColor.GRAY));
    }

    private void plInfo(Player p, String[] args) {
        if (args.length<3) { usage(p,"/midi playlist info <name>"); return; }
        Playlist pl = findPlaylist(p, ArgParser.joined(args,2));
        if (pl==null) return;
        Playlist full = plugin.getDatabase().loadPlaylist(pl.getId());
        if (full==null) { err(p,"Failed to load playlist."); return; }
        p.sendMessage(Component.text("─── §d" + full.getName() + " §8──────────────────", NamedTextColor.DARK_GRAY));
        p.sendMessage(Component.text("  §7Author: §f" + full.getAuthorName() + (full.isSystem()?" §8[System]":"")));
        p.sendMessage(Component.text("  §7Songs:  §f" + full.getSongIds().size() + "  §7Plays: §f" + full.getPlayCount() + "  §7Likes: §f" + full.getLikes()));
    }

    private void plLike(Player p, String[] args) {
        if (args.length<3) { usage(p,"/midi playlist like <name>"); return; }
        Playlist pl = findPlaylist(p, ArgParser.joined(args,2));
        if (pl==null) return;
        boolean liked = plugin.getDatabase().togglePlaylistLike(p.getUniqueId(), pl.getId());
        p.sendMessage(Component.text(liked?"❤ Liked playlist: ":"♡ Unliked playlist: ",
                liked?NamedTextColor.RED:NamedTextColor.GRAY)
            .append(Component.text(pl.getName(),NamedTextColor.YELLOW)));
    }

    private void plBrowse(Player p) {
        SongBrowserGui gui = new SongBrowserGui(plugin, p);
        plugin.getGuiManager().openBrowser(p, gui);
        plugin.getServer().getScheduler().runTaskLater(plugin, () ->
            gui.setTab(SongBrowserGui.Tab.PLAYLISTS), 1L);
    }

    private void plSearch(Player p, String[] args) {
        if (args.length<3) { usage(p,"/midi playlist search <words>"); return; }
        String query = ArgParser.joined(args,2);
        SongBrowserGui gui = new SongBrowserGui(plugin, p);
        plugin.getGuiManager().openBrowser(p, gui);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            gui.setTab(SongBrowserGui.Tab.PLAYLISTS); gui.setQuery(query);
        }, 1L);
    }

    private void plSetBlock(Player p, String[] args) {
        List<String> tokens = ArgParser.parse(args,2);
        if (tokens.size()<2) { usage(p,"/midi playlist setblock <name> <material>"); return; }
        String block = tokens.get(tokens.size()-1).toUpperCase(Locale.ROOT);
        String plName = String.join(" ", tokens.subList(0,tokens.size()-1));
        try { Material.valueOf(block); } catch (IllegalArgumentException e) {
            err(p,"§f" + block + "§c is not a valid material name."); return;
        }
        Playlist pl = findPlaylist(p, plName);
        if (pl==null) return;
        if (pl.isSystem()) { err(p,"Cannot change the icon of the §eLiked Songs§c playlist."); return; }
        if (!pl.getAuthorUuid().equals(p.getUniqueId()) && !p.hasPermission("midicraft.admin")) {
            err(p,"You can only edit your own playlists."); return;
        }
        Playlist full = plugin.getDatabase().loadPlaylist(pl.getId());
        if (full==null) { err(p,"Failed to load playlist."); return; }
        full.setBlock(block);
        plugin.getDatabase().savePlaylist(full);
        p.sendMessage(Component.text("✔ Icon updated to §f" + block, NamedTextColor.GREEN));
    }

    // ── Tab completion ────────────────────────────────────────────────────────

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return Collections.emptyList();

        // /song and /like have no arguments
        if (cmd.getName().equalsIgnoreCase("song") || cmd.getName().equalsIgnoreCase("like"))
            return Collections.emptyList();

        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            // Only suggest what the player can use
            if (p.hasPermission("midicraft.browse"))         options.add("browse");
            if (p.hasPermission("midicraft.search"))         options.add("search");
            if (p.hasPermission("midicraft.play")
                || p.hasPermission("midicraft.radio"))       options.add("play");
            if (p.hasPermission("midicraft.broadcast"))      options.add("broadcast");
            if (p.hasPermission("midicraft.stop"))           options.add("stop");
            if (p.hasPermission("midicraft.list"))           options.add("list");
            if (p.hasPermission("midicraft.info"))           options.add("info");
            if (p.hasPermission("midicraft.delete.own")
                || p.hasPermission("midicraft.admin"))       options.add("delete");
            if (p.hasPermission("midicraft.tracks.own")
                || p.hasPermission("midicraft.admin"))       options.add("tracks");
            if (p.hasPermission("midicraft.suggest"))        { options.add("suggest"); options.add("suggested"); }
            if (p.hasPermission("midicraft.admin"))          options.add("admin");
            if (p.hasPermission("midicraft.playlist.create") || p.hasPermission("midicraft.playlist.play")
                || p.hasPermission("midicraft.playlist.edit") || p.hasPermission("midicraft.admin"))
                options.add("playlist");
            return filter(args[0], options.toArray(new String[0]));
        }

        if (args.length == 2) {
            switch (args[0].toLowerCase()) {
                case "playlist","pl" -> {
                    List<String> opts = new ArrayList<>();
                    if (p.hasPermission("midicraft.playlist.create")) opts.add("create");
                    if (p.hasPermission("midicraft.playlist.edit"))   opts.addAll(List.of("add","remove"));
                    if (p.hasPermission("midicraft.playlist.play"))   opts.add("play");
                    if (p.hasPermission("midicraft.list"))            opts.addAll(List.of("list","info"));
                    if (p.hasPermission("midicraft.like"))            opts.add("like");
                    if (p.hasPermission("midicraft.browse"))          opts.add("browse");
                    if (p.hasPermission("midicraft.search"))          opts.add("search");
                    if (p.hasPermission("midicraft.admin"))           opts.addAll(List.of("delete","setblock"));
                    return filter(args[1], opts.toArray(new String[0]));
                }
                case "play" -> {
                    List<String> opts = new ArrayList<>();
                    if (p.hasPermission("midicraft.radio")) opts.add("random");
                    opts.addAll(allSongNames(args[1]));
                    return filter(args[1], opts.toArray(new String[0]));
                }
                case "admin"   -> { return filter(args[1], "import","rename","setauthor","setblock","delete","sustained","review","soundfonts","play","stop","setradius","reimport"); }
                case "suggest"   -> { return List.of("<url>"); }
                case "suggested" -> { return filter(args[1], "cancel"); }
                case "search"  -> { return List.of("<search words>"); }
                case "delete","tracks" -> { return ownSongNames(p, args[1]); }
                case "info" -> { return allSongNames(args[1]); }
            }
        }

        if (args.length == 3) {
            switch (args[0].toLowerCase()) {
                case "suggest"   -> { return List.of("<song name>"); }

                case "admin" -> {
                    return switch (args[1].toLowerCase()) {
                        case "play","stop"        -> {
                            List<String> sel = new ArrayList<>(List.of("@a","@p","@r","@s"));
                            sel.addAll(onlinePlayerNames(args[2]));
                            yield sel;
                        }
                        case "setradius"          -> List.of("16","32","64");
                        case "import"             -> midiFileNames(args[2]);
                        case "rename","setauthor","setblock","delete" -> allSongNames(args[2]);
                        case "reimport"           -> {
                            List<String> r = new ArrayList<>(List.of("all"));
                            r.addAll(allSongNames(args[2]));
                            yield r;
                        }
                        case "sustained","review" -> Collections.emptyList();
                        case "soundfonts","sf"    -> filter(args[2], "approve","reject");
                        default -> Collections.emptyList();
                    };
                }
                case "playlist","pl" -> {
                    return switch (args[1].toLowerCase()) {
                        case "delete","play","info","like","setblock" -> playlistNames(p, args[2]);
                        case "add","remove" -> playlistNames(p, args[2]);
                        case "create" -> List.of("<playlist name>");
                        default -> Collections.emptyList();
                    };
                }
            }
        }

        // ── Depth 4+ — handles multi-word quoted arguments ──────────────────────
        // All cases below use args.length >= 4 so they work regardless of whether
        // the preceding argument had spaces (which Bukkit splits into multiple raw args).
        if (args.length >= 4) {
            String sub0 = args[0].toLowerCase();
            String sub1 = args[1].toLowerCase();

            if (sub0.equals("admin")) {
                switch (sub1) {
                    // /midi admin play <selector> <song...>  — always suggest songs for last word
                    case "play" -> { return allSongNames(args[args.length - 1]); }
                    case "stop" -> { return onlinePlayerNames(args[args.length - 1]); }
                    // /midi admin setblock <song...> <material> — suggest materials for last word
                    case "setblock" -> { return materialNames(args[args.length - 1]); }
                    // /midi admin rename <old...> <new> — hint for last word
                    case "rename" -> { return List.of("<new name>"); }
                    // /midi admin setauthor <song...> <author> — hint for last word
                    case "setauthor" -> { return List.of("<display author name>"); }
                    // /midi admin import <file...> <name> — hint for last word
                    case "import" -> { return List.of("<song name>"); }
                }
            }

            if (sub0.equals("playlist") || sub0.equals("pl")) {
                switch (sub1) {
                    // /midi playlist add <playlist...> <song> — suggest songs for last word
                    case "add","remove" -> { return allSongNames(args[args.length - 1]); }
                    // /midi playlist setblock <playlist...> <material> — suggest materials
                    case "setblock" -> { return materialNames(args[args.length - 1]); }
                    // /midi playlist create <name...> <material> — suggest materials
                    case "create" -> { return materialNames(args[args.length - 1]); }
                }
            }

            // /midi suggest <url> <name...> <author> — author hint at depth 4+
            if (sub0.equals("suggest")) {
                return List.of("<display author name (optional)>");
            }
        }

        return Collections.emptyList();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Returns true if player has the permission; sends an error if not. */
    private boolean need(Player p, String node) {
        if (p.hasPermission(node) || p.hasPermission("midicraft.admin")) return true;
        err(p, "You don't have permission to do that.");
        return false;
    }

    private Song findSong(Player p, String name) {
        if (name == null || name.isBlank()) return null;
        List<Song> own = plugin.getDatabase().getSongsByPlayer(p.getUniqueId(), true)
                .stream().filter(s -> s.getName().equalsIgnoreCase(name)).toList();
        if (!own.isEmpty()) return own.get(0);
        List<Song> pub = plugin.getDatabase().searchSongs(name, 20, 0)
                .stream().filter(s -> s.getName().equalsIgnoreCase(name)).toList();
        if (!pub.isEmpty()) return pub.get(0);
        err(p, "No song found named §f\"" + name + "\"§c. Use §f/midi list §cto see your songs.");
        return null;
    }

    private Song findSongAdmin(Player p, String name) {
        if (name == null || name.isBlank()) return null;
        List<Song> pub = plugin.getDatabase().searchSongs(name, 20, 0)
                .stream().filter(s -> s.getName().equalsIgnoreCase(name)).toList();
        if (!pub.isEmpty()) return pub.get(0);
        List<Song> own = plugin.getDatabase().getSongsByPlayer(p.getUniqueId(), true)
                .stream().filter(s -> s.getName().equalsIgnoreCase(name)).toList();
        if (!own.isEmpty()) return own.get(0);
        err(p, "No song found named §f\"" + name + "\"§c.");
        return null;
    }

    private Playlist findPlaylist(Player p, String name) {
        if (name == null || name.isBlank()) return null;
        List<Playlist> own = plugin.getDatabase().getPlaylistsByPlayer(p.getUniqueId(), true)
                .stream().filter(pl -> pl.getName().equalsIgnoreCase(name)).toList();
        if (!own.isEmpty()) return own.get(0);
        List<Playlist> pub = plugin.getDatabase().searchPlaylists(name, 20, 0)
                .stream().filter(pl -> pl.getName().equalsIgnoreCase(name)).toList();
        if (!pub.isEmpty()) return pub.get(0);
        err(p, "No playlist found named §f\"" + name + "\"§c. Use §f/midi playlist list §cto see your playlists.");
        return null;
    }

    /** Online player names — for selector tab complete. */
    private static List<String> onlinePlayerNames(String partial) {
        String low = partial.toLowerCase();
        return Bukkit.getOnlinePlayers().stream()
                .map(Player::getName)
                .filter(n -> n.toLowerCase().startsWith(low))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    /** All public songs — used for play, info, and admin commands. */
    private List<String> allSongNames(String partial) {
        String low = partial.replace("\"","").toLowerCase();
        return plugin.getDatabase().getPopularSongs(500, 0).stream()
                .map(s -> s.getName().contains(" ") ? "\""+s.getName()+"\"" : s.getName())
                .filter(n -> n.replace("\"","").toLowerCase().startsWith(low))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    /** Player's own songs only — used for delete and tracks. */
    private List<String> ownSongNames(Player p, String partial) {
        String low = partial.replace("\"","").toLowerCase();
        return plugin.getDatabase().getSongsByPlayer(p.getUniqueId(), true).stream()
                .map(s -> s.getName().contains(" ") ? "\""+s.getName()+"\"" : s.getName())
                .filter(n -> n.replace("\"","").toLowerCase().startsWith(low))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private List<String> playlistNames(Player p, String partial) {
        String low = partial.replace("\"","").toLowerCase();
        return plugin.getDatabase().getPlaylistsByPlayer(p.getUniqueId(), true).stream()
                .map(pl -> pl.getName().contains(" ") ? "\""+pl.getName()+"\"" : pl.getName())
                .filter(n -> n.replace("\"","").toLowerCase().startsWith(low))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private List<String> midiFileNames(String partial) {
        String midiDir = plugin.getConfig().getString("midi-import-dir", "midi");
        File dir = new File(plugin.getDataFolder(), midiDir);
        if (!dir.exists()) return Collections.emptyList();
        String low = partial.replace("\"","").toLowerCase();
        List<String> results = new ArrayList<>();
        File[] files = dir.listFiles(f -> f.getName().toLowerCase().endsWith(".mid"));
        if (files == null) return Collections.emptyList();
        for (File f : files) {
            String n = f.getName();
            String display = n.contains(" ") ? "\""+n+"\"" : n;
            if (n.toLowerCase().startsWith(low) || display.toLowerCase().startsWith(low))
                results.add(display);
        }
        return results;
    }

    private static List<String> materialNames(String partial) {
        String up = partial.toUpperCase(Locale.ROOT);
        List<String> results = new ArrayList<>();
        for (Material m : Material.values()) {
            if (m.name().startsWith(up)) results.add(m.name());
            if (results.size() >= 50) break;
        }
        return results;
    }

    private static List<String> filter(String partial, String... options) {
        String low = partial.toLowerCase();
        return Arrays.stream(options).filter(o -> o.toLowerCase().startsWith(low)).toList();
    }

    private static String fmt(long ms) {
        long s = ms/1000; return s/60 + ":" + String.format("%02d", s%60);
    }

    private static void err(Player p, String msg)   { p.sendMessage(Component.text("✖ §c" + msg, NamedTextColor.RED)); }
    private static void usage(Player p, String use) { p.sendMessage(Component.text("Usage: §f" + use, NamedTextColor.YELLOW)); }
}
