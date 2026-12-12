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
 * Player GUI showing their own submissions.
 *
 * <pre>
 * Slots 0-44: one card per submission
 *   Left-click  → preview (plays just to the player, never saved)
 *   Right-click → withdraw/cancel (only works on PENDING submissions)
 *
 * Control row (45-53):
 *   45: prev   49: info   52: next   53: close
 * </pre>
 */
public class MySubmissionsGui {

    private static final int PAGE_SIZE = 45;
    private static final SimpleDateFormat DATE_FMT =
            new SimpleDateFormat("dd MMM yyyy HH:mm");

    private final MidiCraft      plugin;
    private final Player         player;
    private List<Submission>     submissions = new ArrayList<>();
    private int                  page        = 0;
    private Inventory            inventory;

    public MySubmissionsGui(MidiCraft plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
    }

    public void open() {
        inventory = Bukkit.createInventory(null, 54,
            Component.text("📋 My Submissions", NamedTextColor.YELLOW)
                     .decorate(TextDecoration.BOLD));
        loadSubmissions();
        render();
        player.openInventory(inventory);
    }

    public Inventory getInventory() { return inventory; }

    public void handleClick(Player clicker, int slot, boolean rightClick) {
        if (slot < 45) {
            int idx = page * PAGE_SIZE + slot;
            if (idx >= submissions.size()) return;
            Submission sub = submissions.get(idx);

            if (rightClick) {
                withdrawSubmission(clicker, sub);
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
        if (sub.getStatus() != Submission.Status.PENDING) {
            clicker.sendMessage(Component.text(
                "§e" + sub.getSuggestedName() + "§c has already been "
                + (sub.getStatus() == Submission.Status.APPROVED ? "§aapproved" : "§crejected")
                + "§c — no file to preview.", NamedTextColor.RED));
            return;
        }
        File f = new File(sub.getFilePath());
        if (!f.exists()) {
            clicker.sendMessage(Component.text("File no longer available for preview.",
                    NamedTextColor.RED));
            return;
        }
        clicker.sendMessage(Component.text("⟳ Loading preview…", NamedTextColor.GRAY));
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Song song = MidiImporter.importMidi(f, sub.getSuggestedName(),
                        sub.getSubmitterUuid(), sub.getSuggestedAuthor());
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    plugin.getPlaybackEngine().playSelf(clicker, song);
                    clicker.sendMessage(Component.text("▶ Previewing §e" + sub.getSuggestedName()
                        + "§7 — right-click to withdraw it", NamedTextColor.GREEN));
                });
            } catch (Exception e) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                    clicker.sendMessage(Component.text("Preview failed: " + e.getMessage(),
                            NamedTextColor.RED)));
            }
        });
    }

    private void withdrawSubmission(Player clicker, Submission sub) {
        if (sub.getStatus() != Submission.Status.PENDING) {
            clicker.sendMessage(Component.text(
                "§e" + sub.getSuggestedName() + "§c has already been reviewed — it cannot be withdrawn.",
                NamedTextColor.RED));
            return;
        }

        // Delete file from disk
        if (sub.getFilePath() != null) {
            File f = new File(sub.getFilePath());
            if (f.exists()) f.delete();
        }

        if (plugin.getDatabase().cancelSubmission(sub.getId(), clicker.getUniqueId())) {
            clicker.sendMessage(Component.text("✖ Withdrawn: §e" + sub.getSuggestedName(),
                    NamedTextColor.RED));
            loadSubmissions();
            render();
        } else {
            clicker.sendMessage(Component.text("Failed to withdraw submission.",
                    NamedTextColor.RED));
        }
    }

    // ── rendering ─────────────────────────────────────────────────────────────

    private void loadSubmissions() {
        submissions = plugin.getDatabase().getSubmissionsByPlayer(player.getUniqueId());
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

        long pending = submissions.stream().filter(s -> s.getStatus() == Submission.Status.PENDING).count();
        inventory.setItem(49, makeItem(Material.PAPER,
            "§e" + submissions.size() + " submission" + (submissions.size() == 1 ? "" : "s"),
            "§7Pending: §e" + pending,
            "",
            "§aLeft-click:  §7Preview",
            "§cRight-click: §7Withdraw (pending only)"));

        inventory.setItem(52, makeItem(canNext ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
            canNext ? "§6Next ›" : "§8Next ›"));

        inventory.setItem(53, makeItem(Material.BARRIER, "§cClose"));
    }

    private static ItemStack makeCard(Submission sub) {
        Material mat = switch (sub.getStatus()) {
            case PENDING  -> Material.MUSIC_DISC_OTHERSIDE;
            case APPROVED -> Material.MUSIC_DISC_CAT;
            case REJECTED -> Material.BARRIER;
        };
        String statusLine = switch (sub.getStatus()) {
            case PENDING  -> "§e⏳ Pending review";
            case APPROVED -> "§a✔ Approved — now public!";
            case REJECTED -> "§c✖ Not approved";
        };

        List<String> lore = new ArrayList<>();
        lore.add(statusLine);
        lore.add("§7Credit: §f" + sub.getSuggestedAuthor());
        lore.add("§7Submitted: §f" + DATE_FMT.format(new Date(sub.getSubmittedAt())));
        lore.add("");
        if (sub.getStatus() == Submission.Status.PENDING) {
            lore.add("§aLeft-click:  §7Preview");
            lore.add("§cRight-click: §7Withdraw");
        } else {
            lore.add("§7(Already reviewed — cannot be withdrawn)");
        }

        return makeItem(mat, "§e" + sub.getSuggestedName(), lore.toArray(new String[0]));
    }

    private static ItemStack makeItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta  meta = item.getItemMeta();
        meta.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
        List<Component> loreList = new ArrayList<>();
        for (String l : lore)
            loreList.add(Component.text(l).decoration(TextDecoration.ITALIC, false));
        if (!loreList.isEmpty()) meta.lore(loreList);
        item.setItemMeta(meta);
        return item;
    }
}
