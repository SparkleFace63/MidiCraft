package com.midicraft.gui;

import com.midicraft.MidiCraft;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.Inventory;

import java.util.HashMap;
import java.util.Map;

public class GuiManager implements Listener {

    private final MidiCraft plugin;
    private final Map<Inventory, SongBrowserGui>      browsers    = new HashMap<>();
    private final Map<Inventory, TrackEditorGui>      editors     = new HashMap<>();
    private final Map<Inventory, PlaylistGui>         playlists   = new HashMap<>();
    private final Map<Inventory, PlaylistEditGui>     plEditors   = new HashMap<>();
    private final Map<Inventory, SubmissionReviewGui> submissions   = new HashMap<>();
    private final Map<Inventory, MySubmissionsGui>    mySubmissions = new HashMap<>();

    public GuiManager(MidiCraft plugin) { this.plugin = plugin; }

    public void openBrowser(Player p, SongBrowserGui gui)           { gui.open(); browsers.put(gui.getInventory(), gui); }
    public void openTrackEditor(Player p, TrackEditorGui gui)       { gui.open(); editors.put(gui.getInventory(), gui); }
    public void openPlaylistGui(Player p, PlaylistGui gui)          { gui.open(); playlists.put(gui.getInventory(), gui); }
    public void openPlaylistEditGui(Player p, PlaylistEditGui gui)  { gui.open(); plEditors.put(gui.getInventory(), gui); }
    public void openSubmissionGui(Player p, SubmissionReviewGui gui){ gui.open(); submissions.put(gui.getInventory(), gui); }
    public void openMySubmissionsGui(Player p, MySubmissionsGui gui)   { gui.open(); mySubmissions.put(gui.getInventory(), gui); }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory inv = event.getInventory();

        if (browsers.containsKey(inv)) {
            event.setCancelled(true);
            if (event.getClickedInventory() == inv)
                browsers.get(inv).handleClick(player, event.getSlot(), event.getClick().isRightClick());

        } else if (editors.containsKey(inv)) {
            event.setCancelled(true);
            if (event.getClickedInventory() == inv)
                editors.get(inv).handleClick(event.getSlot(), event.getClick().isRightClick());

        } else if (playlists.containsKey(inv)) {
            event.setCancelled(true);
            if (event.getClickedInventory() == inv)
                playlists.get(inv).handleClick(player, event.getSlot(), event.getClick().isRightClick());

        } else if (plEditors.containsKey(inv)) {
            event.setCancelled(true);
            if (event.getClickedInventory() == inv)
                plEditors.get(inv).handleClick(player, event.getSlot(), event.getClick().isRightClick());

        } else if (submissions.containsKey(inv)) {
            event.setCancelled(true);
            if (event.getClickedInventory() == inv)
                submissions.get(inv).handleClick(player, event.getSlot(),
                    event.getClick().isRightClick(), event.getClick().isShiftClick());
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        Inventory inv = event.getInventory();
        SongBrowserGui browser = browsers.remove(inv);
        if (browser != null) browser.cancelProgressTask();
        TrackEditorGui editor = editors.remove(inv);
        if (editor != null) plugin.getDatabase().saveSong(editor.getSong());
        playlists.remove(inv);
        plEditors.remove(inv);
        submissions.remove(inv);
        mySubmissions.remove(inv);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        Inventory inv = event.getInventory();
        if (browsers.containsKey(inv) || editors.containsKey(inv)
                || playlists.containsKey(inv) || plEditors.containsKey(inv)
                || submissions.containsKey(inv)
               || mySubmissions.containsKey(inv))
            event.setCancelled(true);
    }
}
