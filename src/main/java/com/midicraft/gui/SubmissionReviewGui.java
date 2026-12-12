package com.midicraft.gui;

import com.midicraft.MidiCraft;
import com.midicraft.data.Song;
import com.midicraft.data.Submission;
import com.midicraft.midi.MidiImporter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Admin GUI for reviewing pending song submissions.
 *
 * <pre>
 * Slots 0-44: one submission card per slot
 *   Left-click  → preview (plays just to the admin, never saved)
 *   Shift-click → approve (imports to public DB, notifies submitter)
 *   Right-click → reject  (deletes file, notifies submitter)
 *
 * Control row (45-53):
 *   45: prev   49: info/count   52: next   53: close
 * </pre>
 */
public class SubmissionReviewGui {

    private static final int PAGE_SIZE = 45;
    private static final SimpleDateFormat DATE_FMT =
            new SimpleDateFormat("dd MMM yyyy HH:mm");

    private final MidiCraft      plugin;
    private final Player         admin;
    private List<Submission>     submissions = new ArrayList<>();
    private int                  page        = 0;
    private Inventory            inventory;

    public SubmissionReviewGui(MidiCraft plugin, Player admin) {
        this.plugin = plugin;
        this.admin  = admin;
    }

    public void open() {
        inventory = Bukkit.createInventory(null, 54,
            Component.text("📥 Song Submissions", NamedTextColor.GOLD)
                     .decorate(TextDecoration.BOLD));
        loadSubmissions();
        render();
        admin.openInventory(inventory);
    }

    public Inventory getInventory() { return inventory; }

    /** @param shift true if shift was held (approve); right-click = reject; bare left = preview */
    public void handleClick(Player clicker, int slot, boolean rightClick, boolean shift) {
        if (slot < 45) {
            int idx = page * PAGE_SIZE + slot;
            if (idx >= submissions.size()) return;
            Submission sub = submissions.get(idx);

            if (shift) {
                approveSubmission(clicker, sub);
            } else if (rightClick) {
                rejectSubmission(clicker, sub);
            } else {
                previewSubmission(clicker, sub);
            }
            return;
        }

        switch (slot) {
            case 45 -> { if (page > 0) { page--; render(); } }
            case 52 -> { if ((page + 1) * PAGE_SIZE < submissions.size()) { page++; render(); } }
            case 53 -> clicker.closeInventory();
        }
    }

    // ── actions ───────────────────────────────────────────────────────────────

    private void previewSubmission(Player clicker, Submission sub) {
        File f = new File(sub.getFilePath());
        if (!f.exists()) {
            clicker.sendMessage(Component.text("File missing: " + sub.getFilePath(),
                    NamedTextColor.RED));
            return;
        }
        clicker.sendMessage(Component.text("⟳ Loading preview…", NamedTextColor.GRAY));
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                // Import into a temporary Song (never saved to DB)
                Song song = MidiImporter.importMidi(f, sub.getSuggestedName(),
                        sub.getSubmitterUuid(), sub.getSuggestedAuthor());
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    // Use playSelf explicitly — we never want previews to broadcast
                    plugin.getPlaybackEngine().playSelf(clicker, song);
                    clicker.sendMessage(Component.text("▶ Previewing §e" + sub.getSuggestedName()
                        + " §7(by §f" + sub.getSubmitterName() + "§7) — shift-click to approve, right-click to reject",
                        NamedTextColor.GREEN));
                });
            } catch (Exception e) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    clicker.sendMessage(Component.text("Preview failed: " + e.getMessage(),
                            NamedTextColor.RED)));
            }
        });
    }

    private void approveSubmission(Player clicker, Submission sub) {
        File f = new File(sub.getFilePath());
        if (!f.exists()) {
            clicker.sendMessage(Component.text("File missing — cannot approve.", NamedTextColor.RED));
            return;
        }
        clicker.sendMessage(Component.text("⟳ Approving §e" + sub.getSuggestedName() + "§7…",
                NamedTextColor.GRAY));
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Song song = MidiImporter.importMidi(f, sub.getSuggestedName(),
                        sub.getSubmitterUuid(), sub.getSuggestedAuthor());
                song.setPublic(true);
                song.setBlock(com.midicraft.MidiCraft.nextDisc());
                plugin.getDatabase().saveSong(song);

                sub.setStatus(Submission.Status.APPROVED);
                sub.setReviewedBy(clicker.getUniqueId());
                plugin.getDatabase().saveSubmission(sub);

                // Move to songs folder (don't delete — client mod needs it)
                try {
                    java.io.File songDir = new java.io.File(plugin.getDataFolder(), "songs");
                    songDir.mkdirs();
                    java.io.File dest = new java.io.File(songDir, song.getId() + ".mid");
                    java.nio.file.Files.move(f.toPath(), dest.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    plugin.getDatabase().setSongFilePath(song.getId(), dest.getAbsolutePath());
                } catch (Exception e2) {
                    // Non-fatal — server playback still works, client will get exported version
                    plugin.getLogger().warning("Could not move submission file: " + e2.getMessage());
                }

                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    clicker.sendMessage(Component.text("✔ Approved §e" + sub.getSuggestedName()
                        + "§a — now public, credited to §e" + sub.getSuggestedAuthor(),
                        NamedTextColor.GREEN));
                    plugin.notifyOrQueue(sub.getSubmitterUuid(),
                        "§a🎵 Your submission §e" + sub.getSuggestedName()
                        + "§a has been approved and is now public!");
                    loadSubmissions();
                    render();
                });
            } catch (Exception e) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    clicker.sendMessage(Component.text("Approval failed: " + e.getMessage(),
                            NamedTextColor.RED)));
            }
        });
    }

    private void rejectSubmission(Player clicker, Submission sub) {
        sub.setStatus(Submission.Status.REJECTED);
        sub.setReviewedBy(clicker.getUniqueId());
        plugin.getDatabase().saveSubmission(sub);

        File f = new File(sub.getFilePath());
        if (f.exists()) f.delete();

        clicker.sendMessage(Component.text("✖ Rejected §e" + sub.getSuggestedName(),
                NamedTextColor.RED));

        plugin.notifyOrQueue(sub.getSubmitterUuid(),
            "§cYour submission §e" + sub.getSuggestedName()
            + "§c was reviewed but not approved.");

        loadSubmissions();
        render();
    }

    // ── rendering ─────────────────────────────────────────────────────────────

    private void loadSubmissions() {
        submissions = plugin.getDatabase().getPendingSubmissions();
    }

    private void render() {
        if (inventory == null) return;
        inventory.clear();

        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int idx = start + i;
            if (idx >= submissions.size()) break;
            inventory.setItem(i, makeCard(submissions.get(idx)));
        }

        boolean canPrev = page > 0;
        boolean canNext = (page + 1) * PAGE_SIZE < submissions.size();

        inventory.setItem(45, makeItem(canPrev ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canPrev ? "§6‹ Previous" : "§8‹ Previous"));

        inventory.setItem(49, makeItem(Material.PAPER,
            "§e" + submissions.size() + " pending submission"
                + (submissions.size() == 1 ? "" : "s"),
            "§aLeft-click:  §7Preview",
            "§2Shift-click: §7Approve",
            "§cRight-click: §7Reject"));

        inventory.setItem(52, makeItem(canNext ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canNext ? "§6Next ›" : "§8Next ›"));

        inventory.setItem(53, makeItem(Material.BARRIER, "§cClose"));
    }

    private static ItemStack makeCard(Submission sub) {
        return makeItem(Material.MUSIC_DISC_OTHERSIDE,
            "§e" + sub.getSuggestedName(),
            "§7Submitted by: §f" + sub.getSubmitterName(),
            "§7Credit as:    §f" + sub.getSuggestedAuthor(),
            "§7Date:         §f" + DATE_FMT.format(new Date(sub.getSubmittedAt())),
            "§7URL: §8" + truncate(sub.getSourceUrl(), 42),
            "",
            "§aLeft-click:  §7Preview",
            "§2Shift-click: §7Approve",
            "§cRight-click: §7Reject");
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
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
