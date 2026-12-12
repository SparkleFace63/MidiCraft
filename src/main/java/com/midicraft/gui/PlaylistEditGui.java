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

import java.util.ArrayList;
import java.util.List;

/**
 * Shows the songs inside a specific playlist.
 *
 * Left-click a song  → play it
 * Right-click a song → remove it from the playlist
 *
 * Control row:
 *   45: ‹ prev     46: Add Songs (opens pick browser)
 *   47: Shuffle play    49: info label
 *   52: › next     53: Done (save + back to PlaylistGui)
 */
public class PlaylistEditGui {

    private static final int PAGE_SIZE = 45;

    private final MidiCraft plugin;
    private final Player    player;
    private final Playlist  playlist;

    private List<Song> songs    = new ArrayList<>();
    private int        page     = 0;
    private Inventory  inventory;

    public PlaylistEditGui(MidiCraft plugin, Player player, Playlist playlist) {
        this.plugin    = plugin;
        this.player    = player;
        this.playlist  = playlist;
    }

    public void open() {
        inventory = Bukkit.createInventory(null, 54,
            Component.text("✎ " + playlist.getName(), NamedTextColor.DARK_PURPLE)
                     .decorate(TextDecoration.BOLD));
        loadSongs();
        render();
        player.openInventory(inventory);
    }

    public Inventory getInventory() { return inventory; }
    public Playlist  getPlaylist()  { return playlist; }

    public void handleClick(Player clicker, int slot, boolean rightClick) {
        if (slot < 45) {
            int idx = page * PAGE_SIZE + slot;
            if (idx >= songs.size()) return;
            Song song = songs.get(idx);

            if (rightClick) {
                // Remove from playlist
                plugin.getDatabase().removeSongFromPlaylist(playlist.getId(), song.getId());
                // Sync likes if this is the Liked Songs system playlist
                if (playlist.isSystem() && plugin.getDatabase().hasLiked(clicker.getUniqueId(), song.getId())) {
                    plugin.getDatabase().toggleLike(clicker.getUniqueId(), song.getId(), clicker.getName());
                }
                clicker.sendMessage(Component.text("✖ Removed §e" + song.getName()
                    + " §cfrom §e" + playlist.getName(), NamedTextColor.RED));
                loadSongs();
                render();
            } else {
                // Play song
                Song full = plugin.getDatabase().loadSong(song.getId());
                if (full == null) return;
                plugin.getPlaybackEngine().playSelf(clicker, full);
                clicker.sendMessage(Component.text("▶ Playing §e" + full.getName(), NamedTextColor.GREEN));
            }
            return;
        }

        switch (slot) {
            case 45 -> { if (page > 0) { page--; render(); } }
            case 46 -> {
                // Open browser in pick mode
                clicker.closeInventory();
                SongBrowserGui browser = new SongBrowserGui(plugin, clicker,
                        playlist.getId(), playlist.getName());
                plugin.getGuiManager().openBrowser(clicker, browser);
            }
            case 47 -> {
                // Shuffle play
                Playlist fresh = plugin.getDatabase().loadPlaylist(playlist.getId());
                if (fresh == null || fresh.getSongIds().isEmpty()) {
                    clicker.sendMessage(Component.text("No songs in this playlist yet.", NamedTextColor.RED)); return;
                }
                plugin.getPlaybackEngine().playPlaylist(clicker, fresh);
                clicker.sendMessage(Component.text("🔀 Shuffling §e" + playlist.getName(), NamedTextColor.GREEN));
                clicker.closeInventory();
            }
            case 52 -> { if ((page + 1) * PAGE_SIZE < songs.size()) { page++; render(); } }
            case 53 -> {
                // Done — back to playlist GUI
                clicker.closeInventory();
                PlaylistGui gui = new PlaylistGui(plugin, clicker);
                plugin.getGuiManager().openPlaylistGui(clicker, gui);
            }
        }
    }

    private void loadSongs() {
        songs = plugin.getDatabase().getPlaylistSongs(playlist.getId());
        playlist.setSongCount(songs.size());
    }

    private void render() {
        if (inventory == null) return;
        inventory.clear();

        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int idx = start + i;
            if (idx >= songs.size()) break;
            Song s = songs.get(idx);
            org.bukkit.Material songMat;
            try { songMat = org.bukkit.Material.valueOf(s.getBlock()); }
            catch (IllegalArgumentException e) { songMat = org.bukkit.Material.MUSIC_DISC_CAT; }
            inventory.setItem(i, makeItem(songMat,
                "§e" + s.getName(),
                "§7by §f" + s.getAuthorName(),
                "§7♪ " + s.getPlayCount() + "  ❤ " + s.getLikes(),
                "",
                "§aLeft-click:  §7Play",
                "§cRight-click: §7Remove from playlist"));
        }

        boolean canPrev = page > 0;
        boolean canNext = (page + 1) * PAGE_SIZE < songs.size();

        inventory.setItem(45, makeItem(canPrev ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canPrev ? "§6‹ Previous" : "§8‹ Previous"));

        inventory.setItem(46, makeItem(Material.LIME_CONCRETE,
            "§a+ Add Songs",
            "§7Opens the browser to add songs"));

        inventory.setItem(47, makeItem(Material.EMERALD,
            "§d🔀 Shuffle Play",
            "§7Play all songs in random order"));

        inventory.setItem(49, makeItem(Material.BOOKSHELF,
            "§e" + playlist.getName(),
            "§7Songs: §f" + songs.size(),
            "§7Plays: §f" + playlist.getPlayCount(),
            "§7Likes: §e❤ " + playlist.getLikes()));

        inventory.setItem(52, makeItem(canNext ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canNext ? "§6Next ›" : "§8Next ›"));

        inventory.setItem(53, makeItem(Material.DARK_OAK_DOOR, "§7← Back to My Playlists"));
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
}
