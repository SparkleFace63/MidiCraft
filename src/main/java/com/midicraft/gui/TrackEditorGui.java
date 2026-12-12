package com.midicraft.gui;

import com.midicraft.MidiCraft;
import com.midicraft.data.*;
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
 * Simple per-track editor: one row per track showing instrument, volume, mute.
 *
 * Layout (9 columns):
 *   Col 0: track label (music disc)
 *   Col 1: instrument (click to cycle forward, right-click backward)
 *   Col 2: volume down (−10%)
 *   Col 3: volume display
 *   Col 4: volume up (+10%)
 *   Col 5: mute toggle
 *   Col 6: (empty)
 *   Col 7: (empty)
 *   Col 8: (empty)
 *
 * Bottom row (row 5): save & close at slot 53.
 *
 * Supports up to 5 tracks (rows 0-4). If there are more tracks the player
 * can scroll with prev/next buttons at slots 45/46.
 */
public class TrackEditorGui {

    private static final McInstrument[] INSTRUMENTS = McInstrument.values();
    private static final int ROWS_VISIBLE = 5;

    private final MidiCraft plugin;
    private final Player    player;
    private final Song      song;
    private int             scroll = 0; // first visible track index

    private Inventory inventory;

    public TrackEditorGui(MidiCraft plugin, Player player, Song song) {
        this.plugin = plugin;
        this.player = player;
        this.song   = song;
    }

    public void open() {
        inventory = Bukkit.createInventory(null, 54,
            Component.text("✎ Tracks: " + song.getName(), NamedTextColor.DARK_PURPLE)
                     .decorate(TextDecoration.BOLD));
        refresh();
        player.openInventory(inventory);
    }

    public Inventory getInventory() { return inventory; }
    public Song      getSong()      { return song; }

    public void refresh() {
        if (inventory == null) return;
        inventory.clear();

        List<Track> tracks = song.getTracks();

        for (int row = 0; row < ROWS_VISIBLE; row++) {
            int ti = scroll + row;
            if (ti >= tracks.size()) break;
            Track t = tracks.get(ti);
            int base = row * 9;

            // Col 0: track label
            inventory.setItem(base, makeItem(Material.MUSIC_DISC_CAT,
                "§e" + t.getName(),
                "§7Track " + (ti + 1) + " of " + tracks.size()));

            // Col 1: instrument
            inventory.setItem(base + 1, makeItem(Material.NOTE_BLOCK,
                "§bInstrument: §f" + t.getInstrument().getDisplayName(),
                "§7Left-click:  next instrument",
                "§7Right-click: previous instrument"));

            // Col 2: volume down
            inventory.setItem(base + 2, makeItem(Material.RED_DYE,
                "§c▼ Volume", "§7−10% per click"));

            // Col 3: volume display
            int volPct = Math.round(t.getVolume() * 100);
            inventory.setItem(base + 3, makeItem(volumeMaterial(volPct),
                "§aVolume: §f" + volPct + "%",
                "§7Affects this track only"));

            // Col 4: volume up
            inventory.setItem(base + 4, makeItem(Material.LIME_DYE,
                "§a▲ Volume", "§7+10% per click"));

            // Col 5: mute toggle
            inventory.setItem(base + 5, makeItem(
                t.isMuted() ? Material.BARRIER : Material.GREEN_CONCRETE,
                t.isMuted() ? "§cMuted §7(click to unmute)" : "§aActive §7(click to mute)"));

            // Col 6: transpose down
            inventory.setItem(base + 6, makeItem(Material.ORANGE_DYE,
                "§6▼ Transpose", "§7Click: −1 semitone", "§7Right-click: −1 octave"));

            // Col 7: transpose display
            int trans = t.getTransposeOffset();
            inventory.setItem(base + 7, makeItem(Material.COMPARATOR,
                "§bTranspose: §f" + (trans >= 0 ? "+" : "") + trans + " st",
                "§7Shifts this track up or down",
                "§7Range: §f−3 §7to §f+3 §7octaves"));

            // Col 8: transpose up
            inventory.setItem(base + 8, makeItem(Material.CYAN_DYE,
                "§b▲ Transpose", "§7Click: +1 semitone", "§7Right-click: +1 octave"));
        }

        // Controls row (row 5, slots 45-53)
        boolean canUp   = scroll > 0;
        boolean canDown = scroll + ROWS_VISIBLE < tracks.size();

        inventory.setItem(45, makeItem(
            canUp ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canUp ? "§6▲ Scroll up" : "§8▲ Scroll up"));

        inventory.setItem(46, makeItem(
            canDown ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canDown ? "§6▼ Scroll down" : "§8▼ Scroll down"));

        inventory.setItem(53, makeItem(Material.EMERALD,
            "§a✔ Save & Close"));
    }

    public void handleClick(int slot, boolean rightClick) {
        List<Track> tracks = song.getTracks();

        if (slot < 45) {
            int row = slot / 9;
            int col = slot % 9;
            int ti  = scroll + row;
            if (ti >= tracks.size()) return;
            Track t = tracks.get(ti);

            switch (col) {
                case 1 -> { // cycle instrument
                    int ord = t.getInstrument().ordinal();
                    if (rightClick) ord = (ord - 1 + INSTRUMENTS.length) % INSTRUMENTS.length;
                    else            ord = (ord + 1) % INSTRUMENTS.length;
                    t.setInstrument(INSTRUMENTS[ord]);
                    refresh();
                }
                case 2 -> { // volume down
                    t.setVolume(Math.max(0f, t.getVolume() - 0.1f));
                    refresh();
                }
                case 4 -> { // volume up
                    t.setVolume(Math.min(1f, t.getVolume() + 0.1f));
                    refresh();
                }
                case 5 -> { // mute toggle
                    t.setMuted(!t.isMuted());
                    refresh();
                }
                case 6 -> { // transpose down (right-click: an octave)
                    t.setTransposeOffset(t.getTransposeOffset() - (rightClick ? 12 : 1));
                    refresh();
                }
                case 8 -> { // transpose up (right-click: an octave)
                    t.setTransposeOffset(t.getTransposeOffset() + (rightClick ? 12 : 1));
                    refresh();
                }
            }
            return;
        }

        switch (slot) {
            case 45 -> { if (scroll > 0) { scroll--; refresh(); } }
            case 46 -> { if (scroll + ROWS_VISIBLE < tracks.size()) { scroll++; refresh(); } }
            case 53 -> {
                plugin.getDatabase().saveSong(song);
                player.sendMessage(Component.text("✔ Saved: ", NamedTextColor.GREEN)
                    .append(Component.text(song.getName(), NamedTextColor.YELLOW)));
                player.closeInventory();
            }
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static Material volumeMaterial(int pct) {
        if (pct == 0)   return Material.GRAY_DYE;
        if (pct <= 30)  return Material.YELLOW_DYE;
        if (pct <= 70)  return Material.LIME_DYE;
        return Material.GREEN_DYE;
    }

    private static ItemStack makeItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta  meta = item.getItemMeta();
        meta.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
        if (lore.length > 0) {
            List<Component> loreList = new ArrayList<>();
            for (String l : lore)
                loreList.add(Component.text(l).decoration(TextDecoration.ITALIC, false));
            meta.lore(loreList);
        }
        item.setItemMeta(meta);
        return item;
    }
}
