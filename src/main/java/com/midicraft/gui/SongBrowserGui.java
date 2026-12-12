package com.midicraft.gui;

import com.midicraft.MidiCraft;
import com.midicraft.data.Playlist;
import com.midicraft.data.Song;
import com.midicraft.engine.SongPlayer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Main browser GUI — two tabs: Songs and Playlists.
 *
 * Can run in "pick mode" (pickForPlaylist != null) — clicking a song
 * adds it to that playlist instead of playing it.
 *
 * Control row (slots 45–53):
 *   45 prev   46 Songs tab   47 Playlists tab   48 My Playlists
 *   49 Now Playing   50 Play/Pause   51 Stop   52 next   53 close
 */
public class SongBrowserGui {

    public enum Tab { SONGS, PLAYLISTS }

    private static final int PAGE_SIZE = 45;
    private static final SimpleDateFormat DATE_FMT = new SimpleDateFormat("dd MMM yyyy");

    private final MidiCraft plugin;
    private final Player    viewer;

    // pick mode — if set, clicking songs adds them to this playlist
    private UUID pickForPlaylist = null;
    private String pickPlaylistName = "";

    private Tab    tab   = Tab.SONGS;
    private String query = "";
    private int    page  = 0;

    private List<Song>     displayedSongs     = new ArrayList<>();
    private List<Playlist> displayedPlaylists = new ArrayList<>();
    private Inventory      inventory;

    // progress updater task
    private BukkitTask progressTask;

    public SongBrowserGui(MidiCraft plugin, Player viewer) {
        this.plugin = plugin;
        this.viewer = viewer;
    }

    /** Pick-mode constructor — clicking a song adds it to the playlist. */
    public SongBrowserGui(MidiCraft plugin, Player viewer, UUID playlistId, String playlistName) {
        this.plugin           = plugin;
        this.viewer           = viewer;
        this.pickForPlaylist  = playlistId;
        this.pickPlaylistName = playlistName;
    }

    public void open() {
        String title = pickForPlaylist != null
                ? "Add to: " + pickPlaylistName
                : "♫ Song Browser";
        inventory = Bukkit.createInventory(null, 54,
            Component.text(title, NamedTextColor.DARK_PURPLE).decorate(TextDecoration.BOLD));
        loadPage();
        render();
        viewer.openInventory(inventory);

        // Start progress updater (every 20 ticks = 1 second)
        progressTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (inventory.getViewers().isEmpty()) { cancelProgressTask(); return; }
            updateProgressSlot();
        }, 20L, 20L);
    }

    public Inventory getInventory() { return inventory; }

    public void cancelProgressTask() {
        if (progressTask != null) { progressTask.cancel(); progressTask = null; }
    }

    public boolean isPickMode() { return pickForPlaylist != null; }

    public void setQuery(String query) {
        this.query = query; this.page = 0; loadPage(); render();
    }

    public void setTab(Tab tab) {
        this.tab = tab; this.page = 0; this.query = ""; loadPage(); render();
    }

    // ── click handler ─────────────────────────────────────────────────────────

    public void handleClick(Player clicker, int slot, boolean rightClick) {
        if (slot < 45) {
            handleCardClick(clicker, slot, rightClick);
            return;
        }
        switch (slot) {
            case 45 -> { if (page > 0) { page--; render(); } }
            case 46 -> { tab = Tab.SONGS;     page = 0; query = ""; loadPage(); render(); }
            case 47 -> { tab = Tab.PLAYLISTS; page = 0; query = ""; loadPage(); render(); }
            case 48 -> {
                if (pickForPlaylist != null) {
                    // "Done" in pick mode — go back
                    clicker.closeInventory();
                } else {
                    // Open My Playlists
                    cancelProgressTask();
                    clicker.closeInventory();
                    PlaylistGui gui = new PlaylistGui(plugin, clicker);
                    plugin.getGuiManager().openPlaylistGui(clicker, gui);
                }
            }
            case 50 -> { // Play / Pause toggle
                if (plugin.getPlaybackEngine().isPlaying(clicker.getUniqueId())) {
                    if (plugin.getPlaybackEngine().isPaused(clicker.getUniqueId())) {
                        plugin.getPlaybackEngine().resume(clicker.getUniqueId());
                        clicker.sendMessage(Component.text("▶ Resumed.", NamedTextColor.GREEN));
                    } else {
                        plugin.getPlaybackEngine().pause(clicker.getUniqueId());
                        clicker.sendMessage(Component.text("⏸ Paused.", NamedTextColor.YELLOW));
                    }
                    updateProgressSlot();
                    render();
                }
            }
            case 51 -> { // Stop
                plugin.getPlaybackEngine().stop(clicker.getUniqueId());
                clicker.sendMessage(Component.text("⏹ Stopped.", NamedTextColor.YELLOW));
                updateProgressSlot();
                render();
            }
            case 52 -> {
                int total = tab == Tab.SONGS ? displayedSongs.size() : displayedPlaylists.size();
                if ((page + 1) * PAGE_SIZE < total) { page++; render(); }
            }
            case 53 -> clicker.closeInventory();
        }
    }

    private void handleCardClick(Player clicker, int slot, boolean rightClick) {
        int idx = page * PAGE_SIZE + slot;

        if (tab == Tab.SONGS) {
            if (idx >= displayedSongs.size()) return;
            Song song = displayedSongs.get(idx);

            if (pickForPlaylist != null) {
                // Pick mode: add/remove from playlist
                boolean already = plugin.getDatabase().isSongInPlaylist(pickForPlaylist, song.getId());
                // Check if this is the Liked Songs system playlist so we can sync likes
                boolean isLikedPlaylist = pickPlaylistName.equals("Liked Songs");
                if (already) {
                    plugin.getDatabase().removeSongFromPlaylist(pickForPlaylist, song.getId());
                    if (isLikedPlaylist && plugin.getDatabase().hasLiked(clicker.getUniqueId(), song.getId())) {
                        plugin.getDatabase().toggleLike(clicker.getUniqueId(), song.getId(), clicker.getName());
                    }
                    clicker.sendMessage(Component.text("✖ Removed: §e" + song.getName(), NamedTextColor.RED));
                } else {
                    plugin.getDatabase().addSongToPlaylist(pickForPlaylist, song.getId());
                    if (isLikedPlaylist && !plugin.getDatabase().hasLiked(clicker.getUniqueId(), song.getId())) {
                        plugin.getDatabase().toggleLike(clicker.getUniqueId(), song.getId(), clicker.getName());
                    }
                    clicker.sendMessage(Component.text("✔ Added: §e" + song.getName(), NamedTextColor.GREEN));
                }
                render();
                return;
            }

            if (rightClick) {
                boolean liked = plugin.getDatabase().toggleLike(clicker.getUniqueId(), song.getId(), clicker.getName());
                clicker.sendMessage(Component.text(liked ? "❤ Liked: " : "♡ Unliked: ",
                        liked ? NamedTextColor.RED : NamedTextColor.GRAY)
                    .append(Component.text(song.getName(), NamedTextColor.YELLOW)));
                loadPage(); render();
            } else {
                Song full = plugin.getDatabase().loadSong(song.getId());
                if (full == null) { clicker.sendMessage(Component.text("Failed to load song.", NamedTextColor.RED)); return; }
                plugin.getPlaybackEngine().playSelf(clicker, full);
                clicker.sendMessage(Component.text("▶ Playing §e" + full.getName(), NamedTextColor.GREEN));
                updateProgressSlot(); render();
            }

        } else { // PLAYLISTS tab
            if (idx >= displayedPlaylists.size()) return;
            Playlist pl = displayedPlaylists.get(idx);

            if (rightClick) {
                boolean liked = plugin.getDatabase().togglePlaylistLike(clicker.getUniqueId(), pl.getId());
                clicker.sendMessage(Component.text(liked ? "❤ Liked: " : "♡ Unliked: ",
                        liked ? NamedTextColor.RED : NamedTextColor.GRAY)
                    .append(Component.text(pl.getName(), NamedTextColor.YELLOW)));
                loadPage(); render();
            } else {
                // Shuffle play the playlist
                Playlist full = plugin.getDatabase().loadPlaylist(pl.getId());
                if (full == null || full.getSongIds().isEmpty()) {
                    clicker.sendMessage(Component.text("This playlist is empty.", NamedTextColor.RED)); return;
                }
                plugin.getPlaybackEngine().playPlaylist(clicker, full);
                clicker.sendMessage(Component.text("🔀 Shuffling §e" + full.getName()
                    + " §7(" + full.getSongIds().size() + " songs)", NamedTextColor.GREEN));
                updateProgressSlot(); render();
            }
        }
    }

    // ── data loading ──────────────────────────────────────────────────────────

    private void loadPage() {
        if (tab == Tab.SONGS) {
            displayedSongs = query.isEmpty()
                    ? plugin.getDatabase().getPopularSongs(200, 0)
                    : plugin.getDatabase().searchSongs(query, 200, 0);
        } else {
            displayedPlaylists = query.isEmpty()
                    ? plugin.getDatabase().getPopularPlaylists(200, 0)
                    : plugin.getDatabase().searchPlaylists(query, 200, 0);
        }
    }

    // ── rendering ─────────────────────────────────────────────────────────────

    private void render() {
        if (inventory == null) return;
        inventory.clear();

        int start = page * PAGE_SIZE;

        if (tab == Tab.SONGS) {
            for (int i = 0; i < PAGE_SIZE; i++) {
                int idx = start + i;
                if (idx >= displayedSongs.size()) break;
                Song s = displayedSongs.get(idx);
                boolean liked = plugin.getDatabase().hasLiked(viewer.getUniqueId(), s.getId());
                boolean inPl  = pickForPlaylist != null &&
                                plugin.getDatabase().isSongInPlaylist(pickForPlaylist, s.getId());
                inventory.setItem(i, makeSongCard(s, liked, inPl));
            }
        } else {
            for (int i = 0; i < PAGE_SIZE; i++) {
                int idx = start + i;
                if (idx >= displayedPlaylists.size()) break;
                Playlist pl = displayedPlaylists.get(idx);
                boolean liked = plugin.getDatabase().hasLikedPlaylist(viewer.getUniqueId(), pl.getId());
                inventory.setItem(i, makePlaylistCard(pl, liked));
            }
        }

        // ── Control row ───────────────────────────────────────────────────────
        int total = tab == Tab.SONGS ? displayedSongs.size() : displayedPlaylists.size();
        boolean canPrev = page > 0;
        boolean canNext = (page + 1) * PAGE_SIZE < total;

        inventory.setItem(45, makeItem(canPrev ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canPrev ? "§6‹ Previous page" : "§8‹ Previous page"));

        inventory.setItem(46, makeTabItem(Material.MUSIC_DISC_CAT, "§bSongs",     tab == Tab.SONGS));
        inventory.setItem(47, makeTabItem(Material.BOOKSHELF,      "§dPlaylists", tab == Tab.PLAYLISTS, "§7Browse public playlists"));

        if (pickForPlaylist != null) {
            inventory.setItem(48, makeItem(Material.EMERALD, "§a✔ Done", "§7Close and return to playlist"));
        } else {
            inventory.setItem(48, makeItem(Material.CHEST, "§eMy Playlists", "§7Click to manage your playlists"));
        }

        // Now-playing slot (49) is handled by updateProgressSlot
        updateProgressSlot();

        // Play/Pause (50)
        boolean playing = plugin.getPlaybackEngine().isPlaying(viewer.getUniqueId());
        boolean paused  = plugin.getPlaybackEngine().isPaused(viewer.getUniqueId());
        if (playing) {
            inventory.setItem(50, makeItem(paused ? Material.LIME_CONCRETE : Material.YELLOW_CONCRETE,
                paused ? "§a▶ Resume" : "§e⏸ Pause"));
        } else {
            inventory.setItem(50, makeItem(Material.GRAY_CONCRETE, "§8▶ Play / Pause", "§7Play a song first"));
        }

        // Stop (51)
        inventory.setItem(51, makeItem(playing ? Material.RED_CONCRETE : Material.GRAY_CONCRETE,
            playing ? "§c⏹ Stop" : "§8⏹ Stop"));

        inventory.setItem(52, makeItem(canNext ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canNext ? "§6Next page ›" : "§8Next page ›"));

        inventory.setItem(53, makeItem(Material.BARRIER, "§cClose"));
    }

    private void updateProgressSlot() {
        if (inventory == null) return;
        SongPlayer sp = plugin.getPlaybackEngine().getActiveSongPlayer(viewer.getUniqueId());
        if (sp == null || sp.isStopped()) {
            inventory.setItem(49, makeItem(Material.GRAY_STAINED_GLASS_PANE, "§8Nothing playing"));
            return;
        }

        Song song        = sp.getSong();
        long elapsedMs   = sp.getElapsedMs();
        long durationMs  = sp.getDurationMs();
        boolean paused   = sp.isPaused();

        String elapsedStr  = formatTime(elapsedMs);
        String durationStr = formatTime(durationMs);

        // 10-char progress bar
        int filled = durationMs > 0 ? (int)(elapsedMs * 10 / durationMs) : 0;
        filled = Math.max(0, Math.min(10, filled));
        String bar = "§a" + "▓".repeat(filled) + "§8" + "░".repeat(10 - filled);

        String status = paused ? "§e⏸ Paused" : "§a▶ Playing";

        inventory.setItem(49, makeItem(Material.JUKEBOX,
            status + " §f" + song.getName(),
            bar + " §f" + elapsedStr + " §7/ §f" + durationStr,
            "§7" + song.getAuthorName()));
    }

    // ── item builders ─────────────────────────────────────────────────────────

    private ItemStack makeSongCard(Song s, boolean liked, boolean inPlaylist) {
        Material mat;
        if (inPlaylist) {
            mat = Material.EMERALD;
        } else {
            try { mat = Material.valueOf(s.getBlock()); } catch (IllegalArgumentException e) { mat = Material.MUSIC_DISC_CAT; }
        }
        String likeStr = (liked ? "§c❤ " : "§7♡ ") + s.getLikes();
        String header = inPlaylist ? "§a✔ §e" + s.getName() : "§e" + s.getName();

        List<String> lore = new ArrayList<>();
        lore.add("§7Author: §f" + s.getAuthorName());
        lore.add("§7Plays:  §f" + s.getPlayCount());
        lore.add("§7Likes:  " + likeStr);
        if (!s.getDescription().isEmpty()) lore.add("§7" + s.getDescription());
        lore.add("");
        if (pickForPlaylist != null) {
            lore.add(inPlaylist ? "§cClick to remove from playlist" : "§aClick to add to playlist");
        } else {
            lore.add("§aLeft-click:  §7Play");
            lore.add("§cRight-click: §7Toggle like");
        }
        return makeItem(mat, header, lore.toArray(new String[0]));
    }

    private ItemStack makePlaylistCard(Playlist pl, boolean liked) {
        Material mat = pl.getMaterial();
        String likeStr = (liked ? "§c❤ " : "§7♡ ") + pl.getLikes();
        return makeItem(mat,
            "§d" + pl.getName(),
            "§7Author: §f" + pl.getAuthorName(),
            "§7Songs:  §f" + pl.getSongCount(),
            "§7Plays:  §f" + pl.getPlayCount(),
            "§7Likes:  " + likeStr,
            pl.getDescription().isEmpty() ? "" : "§7" + pl.getDescription(),
            "",
            "§aLeft-click:  §7Shuffle play",
            "§cRight-click: §7Toggle like");
    }

    private static ItemStack makeTabItem(Material mat, String label, boolean active) {
        return makeTabItem(mat, label, active, null);
    }

    private static ItemStack makeTabItem(Material mat, String label, boolean active, String extraDesc) {
        List<String> lore = new ArrayList<>();
        lore.add(active ? "§7Currently selected" : "§7Click to switch");
        if (extraDesc != null) lore.add(extraDesc);
        return makeItem(mat, (active ? "§n" : "") + label, lore.toArray(new String[0]));
    }

    private static ItemStack makeItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta  meta = item.getItemMeta();
        meta.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
        List<Component> loreList = new ArrayList<>();
        for (String l : lore)
            if (!l.isEmpty())
                loreList.add(Component.text(l).decoration(TextDecoration.ITALIC, false));
        if (!loreList.isEmpty()) meta.lore(loreList);
        item.setItemMeta(meta);
        return item;
    }

    private static String formatTime(long ms) {
        long totalSec = ms / 1000;
        long min = totalSec / 60;
        long sec = totalSec % 60;
        return min + ":" + String.format("%02d", sec);
    }
}
