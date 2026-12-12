package com.midicraft.commands;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses a Bukkit args array respecting double-quoted strings.
 *
 * Examples:
 *   import "my file.mid" "My Song Name"  →  ["import", "my file.mid", "My Song Name"]
 *   play Bach Cello Suite                →  ["play", "Bach", "Cello", "Suite"]
 *   play "Bach Cello Suite"              →  ["play", "Bach Cello Suite"]
 */
public final class ArgParser {

    private ArgParser() {}

    /**
     * Re-join raw Bukkit args (which are already split on spaces) and re-parse
     * them respecting quoted segments. Returns the token list starting at
     * {@code startIndex} (so you can skip the subcommand word at index 0).
     */
    public static List<String> parse(String[] args, int startIndex) {
        // Re-join from startIndex
        StringBuilder sb = new StringBuilder();
        for (int i = startIndex; i < args.length; i++) {
            if (i > startIndex) sb.append(' ');
            sb.append(args[i]);
        }
        return tokenise(sb.toString());
    }

    /** Parse the full args array (including index 0). */
    public static List<String> parse(String[] args) {
        return parse(args, 0);
    }

    /**
     * Convenience: join everything from {@code startIndex} onward into one
     * string, respecting quotes. Returns the single resulting string, or null
     * if there are no tokens.
     */
    public static String joined(String[] args, int startIndex) {
        List<String> tokens = parse(args, startIndex);
        if (tokens.isEmpty()) return null;
        return String.join(" ", tokens);
    }

    // ── internal ─────────────────────────────────────────────────────────────

    private static List<String> tokenise(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
                // Don't include the quote character itself
            } else if (c == ' ' && !inQuotes) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) tokens.add(current.toString());
        return tokens;
    }
}
