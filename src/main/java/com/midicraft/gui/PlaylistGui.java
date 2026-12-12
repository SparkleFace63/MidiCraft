package com.midicraft.gui;

import com.midicraft.MidiCraft;
import com.midicraft.data.Playlist;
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
 * Shows a player's own playlists.
 *
 * Layout:
 *   Slots 0-44:  playlist cards (one per slot)
 *   Slot 45:     ‹ prev page
 *   Slot 49:     Create New Playlist
 *   Slot 52:     › next page
 *   Slot 53:     Back to browser
 *
 * Left-click a playlist  → shuffle play
 * Right-click a playlist → open PlaylistEditGui
 */
public class PlaylistGui {

    private static final int PAGE_SIZE = 45;

    private final MidiCraft    plugin;
    private final Player       player;
    private List<Playlist>     playlists = new ArrayList<>();
    private int                page      = 0;
    private Inventory          inventory;

    public PlaylistGui(MidiCraft plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
    }

    public void open() {
        inventory = Bukkit.createInventory(null, 54,
            Component.text("♫ My Playlists", NamedTextColor.DARK_PURPLE).decorate(TextDecoration.BOLD));
        loadPlaylists();
        render();
        player.openInventory(inventory);
    }

    public Inventory getInventory() { return inventory; }

    public void handleClick(Player clicker, int slot, boolean rightClick) {
        if (slot < 45) {
            int idx = page * PAGE_SIZE + slot;
            if (idx >= playlists.size()) return;
            Playlist pl = playlists.get(idx);

            if (rightClick) {
                // Open edit GUI
                Playlist full = plugin.getDatabase().loadPlaylist(pl.getId());
                if (full == null) { clicker.sendMessage(Component.text("Failed to load playlist.", NamedTextColor.RED)); return; }
                clicker.closeInventory();
                PlaylistEditGui editGui = new PlaylistEditGui(plugin, clicker, full);
                plugin.getGuiManager().openPlaylistEditGui(clicker, editGui);
            } else {
                // Shuffle play
                Playlist full = plugin.getDatabase().loadPlaylist(pl.getId());
                if (full == null || full.getSongIds().isEmpty()) {
                    clicker.sendMessage(Component.text("This playlist is empty.", NamedTextColor.RED)); return;
                }
                plugin.getPlaybackEngine().playPlaylist(clicker, full);
                clicker.sendMessage(Component.text("🔀 Shuffling §e" + full.getName()
                    + " §7(" + full.getSongIds().size() + " songs)", NamedTextColor.GREEN));
                clicker.closeInventory();
            }
            return;
        }

        switch (slot) {
            case 45 -> { if (page > 0) { page--; render(); } }
            case 49 -> {
                // Create new playlist — prompt via chat
                clicker.closeInventory();
                clicker.sendMessage(Component.text("─── §dCreate Playlist §8──────────────────", NamedTextColor.DARK_GRAY));
                clicker.sendMessage(Component.text("§7Type: §f/midi playlist create §7<name> §8[block]"));
                clicker.sendMessage(Component.text("§8Block is optional — any Minecraft material name, e.g. §fJUKEBOX§8, §fGOLD_BLOCK§8, §fDIAMOND_BLOCK"));
            }
            case 52 -> { if ((page + 1) * PAGE_SIZE < playlists.size()) { page++; render(); } }
            case 53 -> {
                // Back to browser
                clicker.closeInventory();
                SongBrowserGui browser = new SongBrowserGui(plugin, clicker);
                plugin.getGuiManager().openBrowser(clicker, browser);
            }
        }
    }

    private void loadPlaylists() {
        playlists = plugin.getDatabase().getPlaylistsByPlayer(player.getUniqueId(), true);
    }

    private void render() {
        if (inventory == null) return;
        inventory.clear();

        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int idx = start + i;
            if (idx >= playlists.size()) break;
            Playlist pl = playlists.get(idx);
            inventory.setItem(i, makePlaylistItem(pl));
        }

        boolean canPrev = page > 0;
        boolean canNext = (page + 1) * PAGE_SIZE < playlists.size();

        inventory.setItem(45, makeItem(canPrev ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canPrev ? "§6‹ Previous" : "§8‹ Previous"));

        inventory.setItem(49, makeItem(Material.LIME_CONCRETE, "§a+ Create New Playlist",
            "§7Or type §f/midi playlist create §7<name>"));

        inventory.setItem(52, makeItem(canNext ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canNext ? "§6Next ›" : "§8Next ›"));

        inventory.setItem(53, makeItem(Material.DARK_OAK_DOOR, "§7← Back to Browser"));
    }

    private static ItemStack makePlaylistItem(Playlist pl) {
        return makeItem(pl.getMaterial(),
            "§d" + pl.getName(),
            "§7Songs:  §f" + pl.getSongCount(),
            "§7Plays:  §f" + pl.getPlayCount(),
            "§7Likes:  §e❤ " + pl.getLikes(),
            pl.getDescription().isEmpty() ? "" : "§7" + pl.getDescription(),
            "",
            "§aLeft-click:  §7Shuffle play",
            "§eRight-click: §7Edit / add songs");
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
