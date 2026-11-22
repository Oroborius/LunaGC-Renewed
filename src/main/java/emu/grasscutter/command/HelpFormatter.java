package emu.grasscutter.command;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Pure text helpers for command help/usage output. Has no dependency on the running server
 * (no Grasscutter/Language access) so it can be unit-tested offline.
 */
public final class HelpFormatter {
    /** Content width for console lines (the logger adds ~18 columns of "HH:mm:ss <INFO:x> "). */
    public static final int CONSOLE_WIDTH = 80;

    /** Entries per page for in-game "help [page]". */
    public static final int INGAME_PAGE_SIZE = 15;

    /** Unity rich-text tags. Only known tags: usage placeholders like {@code <itemId>} must survive. */
    private static final Pattern RICH_TEXT =
            Pattern.compile(
                    "</?(?:color|b|i|u|s|size|material|quad|sprite|mark|sub|sup)(?:=[^>]*)?>",
                    Pattern.CASE_INSENSITIVE);

    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[A-Za-z]");

    public static final String CAT_ADMIN = "Account / admin / server";
    public static final String CAT_PLAYER = "Player / items / characters";
    public static final String CAT_WORLD = "World / scene / entities";
    public static final String CAT_CLIENT = "Client-side Lua payloads";
    public static final String CAT_OTHER = "Other";

    public static final List<String> CATEGORY_ORDER =
            List.of(CAT_ADMIN, CAT_PLAYER, CAT_WORLD, CAT_CLIENT, CAT_OTHER);

    /** Label (lower case) -> category, following the grouping in COMMANDS.md. */
    private static final Map<String, String> CATEGORIES = new HashMap<>();

    static {
        for (String l :
                List.of(
                        "account", "permission", "ban", "unban", "kick", "list", "stop", "reload",
                        "banner", "announce", "sendmessage", "sendmail", "language", "help", "info",
                        "debug")) CATEGORIES.put(l, CAT_ADMIN);
        for (String l :
                List.of(
                        "give", "clear", "team", "talent", "setconst", "resetconst", "setfetterlevel",
                        "setstats", "setprop", "heal", "er", "killcharacter", "switchelement",
                        "namecard", "achievement", "quest", "dailytask", "unlockall", "teapot",
                        "trialavataractivity", "resetshoplimit")) CATEGORIES.put(l, CAT_PLAYER);
        for (String l :
                List.of(
                        "teleport", "sceneteleporter", "enter_dungeon", "teleportall", "coop",
                        "position", "spawn", "spawnfish", "entity", "killall", "weather",
                        "setscenetag", "group", "barrier", "cutscene", "sound", "sgv"))
            CATEGORIES.put(l, CAT_WORLD);
        for (String l :
                List.of("gamespeed", "hideui", "nofog", "removecensorship", "fps", "windy", "uid"))
            CATEGORIES.put(l, CAT_CLIENT);
    }

    public static String categoryOf(String label) {
        return CATEGORIES.getOrDefault(label.toLowerCase(Locale.ROOT), CAT_OTHER);
    }

    private HelpFormatter() {}

    /** Labels used in the output; in-game/console callers fill these from translations. */
    public record Labels(
            String aliases,
            String permission,
            String none,
            String usage,
            String target,
            String targetedPermissionFormat,
            String noDescription) {
        public static final Labels ENGLISH =
                new Labels(
                        "Aliases:",
                        "Permission:",
                        "None",
                        "Usage:",
                        "Target:",
                        "(%s is also required to use on other players)",
                        "(no description)");
    }

    /** Everything help needs to know about one command. */
    public record Entry(
            String label,
            List<String> aliases,
            String description,
            Command annotation,
            String category) {}

    /* ------------------------------------------------------------------ */
    /* Console sanitizing                                                  */
    /* ------------------------------------------------------------------ */

    /** Removes Unity rich-text tags and ANSI escape sequences. */
    public static String stripFormatting(String s) {
        if (s == null) return "";
        return ANSI.matcher(RICH_TEXT.matcher(s).replaceAll("")).replaceAll("");
    }

    /**
     * Splits a (possibly multi-line) message into clean console lines: formatting stripped, tabs
     * expanded, trailing whitespace removed. Never returns an empty list.
     */
    public static List<String> consoleLines(String message) {
        String clean = stripFormatting(message);
        List<String> out = new ArrayList<>();
        for (String line : clean.split("\\r?\\n|\\r", -1)) {
            out.add(expandTabs(line).stripTrailing());
        }
        // Drop trailing blank lines (e.g. a message ending in "\n").
        while (out.size() > 1 && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1);
        return out;
    }

    private static String expandTabs(String line) {
        if (line.indexOf('\t') < 0) return line;
        StringBuilder sb = new StringBuilder();
        for (char c : line.toCharArray()) {
            if (c == '\t') {
                sb.append(" ".repeat(4 - (sb.length() % 4)));
            } else sb.append(c);
        }
        return sb.toString();
    }

    /* ------------------------------------------------------------------ */
    /* Usage lines                                                         */
    /* ------------------------------------------------------------------ */

    private static String targetText(Command.TargetRequirement req, boolean console) {
        return switch (req) {
            case NONE -> "";
            case OFFLINE -> "@<UID> ";
            case ONLINE, PLAYER -> console ? "@<UID> " : "[@<UID>] ";
        };
    }

    /**
     * Builds the usage lines for a command (without the "Usage: " prefix). Uses the label (not an
     * alias), splits embedded newlines, removes repeated command names ("weather weather ...",
     * "/br ...") and stray "description:" prose, and de-duplicates.
     */
    public static List<String> usageLines(Command annotation, boolean console) {
        String label = annotation.label();
        Set<String> names = new HashSet<>();
        names.add(label.toLowerCase(Locale.ROOT));
        for (String a : annotation.aliases()) names.add(a.toLowerCase(Locale.ROOT));

        String head = (console ? "" : "/") + label;
        String target = targetText(annotation.targetRequirement(), console);

        LinkedHashSet<String> lines = new LinkedHashSet<>();
        for (String usage : annotation.usage()) {
            boolean any = false;
            for (String piece : usage.split("\\r?\\n")) {
                String args = stripCommandNames(piece.trim(), names);
                if (args.isEmpty()) continue;
                if (args.toLowerCase(Locale.ROOT).startsWith("description:")) continue;
                lines.add((head + " " + target + args).trim());
                any = true;
            }
            if (!any) lines.add((head + " " + target).trim());
        }
        if (lines.isEmpty()) lines.add((head + " " + target).trim());
        return new ArrayList<>(lines);
    }

    private static String stripCommandNames(String s, Set<String> names) {
        while (!s.isEmpty()) {
            int sp = s.indexOf(' ');
            String tok = sp < 0 ? s : s.substring(0, sp);
            String bare = tok.startsWith("/") ? tok.substring(1) : tok;
            if (!names.contains(bare.toLowerCase(Locale.ROOT))) break;
            s = sp < 0 ? "" : s.substring(sp + 1).trim();
        }
        return s;
    }

    /* ------------------------------------------------------------------ */
    /* Descriptions                                                        */
    /* ------------------------------------------------------------------ */

    /** First sentence of the first line of a description, for the compact list. */
    public static String shortDescription(String description) {
        String d = stripFormatting(description == null ? "" : description).strip();
        int nl = d.indexOf('\n');
        if (nl >= 0) d = d.substring(0, nl).strip();
        int dot = d.indexOf(". ");
        if (dot > 0) d = d.substring(0, dot);
        if (d.endsWith(".")) d = d.substring(0, d.length() - 1);
        return d;
    }

    /* ------------------------------------------------------------------ */
    /* Wrapping                                                            */
    /* ------------------------------------------------------------------ */

    /** Word-wraps text: first line starts with firstPrefix, continuation lines with nextPrefix. */
    public static List<String> wrap(String text, String firstPrefix, String nextPrefix, int width) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder(firstPrefix);
        boolean empty = true;
        for (String word : text.strip().split("\\s+")) {
            if (word.isEmpty()) continue;
            if (!empty && line.length() + 1 + word.length() > width) {
                out.add(line.toString());
                line = new StringBuilder(nextPrefix);
                empty = true;
            }
            if (!empty) line.append(' ');
            line.append(word);
            empty = false;
        }
        if (!empty || out.isEmpty()) out.add(line.toString().stripTrailing());
        return out;
    }

    /** Cuts text to max chars at a word boundary, adding "..." (full text is in help <command>). */
    public static String truncate(String text, int max) {
        if (text.length() <= max) return text;
        int cut = text.lastIndexOf(' ', max - 3);
        if (cut < max / 2) cut = max - 3;
        return text.substring(0, cut).replaceAll("[\\s,;:]+$", "") + "...";
    }

    private static String nameWithAliases(Entry e) {
        if (e.aliases().isEmpty()) return e.label();
        return e.label() + " (" + String.join(", ", e.aliases()) + ")";
    }

    /* ------------------------------------------------------------------ */
    /* "help" list                                                         */
    /* ------------------------------------------------------------------ */

    /**
     * Renders the compact command list.
     *
     * @param entries Visible commands.
     * @param categoryOrder Category display order (unknown categories go last, alphabetically).
     * @param console Console (aligned, wrapped, everything) vs in-game (short lines, paginated).
     * @param page 1-based page (in-game only).
     */
    public static List<String> renderList(
            List<Entry> entries, List<String> categoryOrder, boolean console, int page) {
        Comparator<Entry> byCategory =
                Comparator.comparingInt(
                        (Entry e) -> {
                            int i = categoryOrder.indexOf(e.category());
                            return i < 0 ? categoryOrder.size() : i;
                        });
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(
                byCategory
                        .thenComparing(Entry::category)
                        .thenComparing(e -> e.label().toLowerCase(Locale.ROOT)));

        List<String> out = new ArrayList<>();
        if (console) {
            int col = 0;
            for (Entry e : sorted) col = Math.max(col, Math.min(nameWithAliases(e).length(), 30));
            col += 4; // 2 indent + 2 gap
            String indent = " ".repeat(col);

            out.add("Commands (" + sorted.size() + "):");
            String current = null;
            for (Entry e : sorted) {
                if (!e.category().equals(current)) {
                    current = e.category();
                    out.add("");
                    out.add(current);
                }
                String name = "  " + nameWithAliases(e);
                String desc = shortDescription(e.description());
                if (name.length() + 2 > col) {
                    // Name too long for the column: name on its own line, description below.
                    out.add(name);
                    if (!desc.isEmpty()) out.add(indent + truncate(desc, CONSOLE_WIDTH - col));
                } else {
                    out.add(
                            (name + " ".repeat(col - name.length()) + truncate(desc, CONSOLE_WIDTH - col))
                                    .stripTrailing());
                }
            }
            out.add("");
            out.add("Type 'help <command>' for usage, aliases and permissions.");
            return out;
        }

        int pages = Math.max(1, (sorted.size() + INGAME_PAGE_SIZE - 1) / INGAME_PAGE_SIZE);
        page = Math.max(1, Math.min(page, pages));
        List<Entry> slice =
                sorted.subList(
                        (page - 1) * INGAME_PAGE_SIZE, Math.min(sorted.size(), page * INGAME_PAGE_SIZE));
        out.add("<b>Commands</b> (page " + page + "/" + pages + ")");
        String current = null;
        for (Entry e : slice) {
            if (!e.category().equals(current)) {
                current = e.category();
                out.add("<color=#FFCC66>" + current + "</color>");
            }
            String desc = shortDescription(e.description());
            out.add("/" + nameWithAliases(e) + (desc.isEmpty() ? "" : ": " + desc));
        }
        if (page < pages) out.add("Next page: /help " + (page + 1));
        out.add("/help <command> for usage");
        return out;
    }

    /* ------------------------------------------------------------------ */
    /* "help <command>"                                                    */
    /* ------------------------------------------------------------------ */

    /** Renders the detailed help of one command. */
    public static List<String> renderDetail(
            Entry e, Labels labels, boolean console) {
        Command a = e.annotation();
        List<String> out = new ArrayList<>();
        int width = console ? CONSOLE_WIDTH : Integer.MAX_VALUE;

        // Title + description (multi-line descriptions keep their own line breaks).
        String desc = stripFormatting(e.description() == null ? "" : e.description()).strip();
        if (desc.isEmpty()) desc = labels.noDescription();
        String[] descLines = desc.split("\\r?\\n");
        String title = console ? e.label() + " - " : "<b>" + e.label() + "</b> - ";
        out.addAll(wrap(descLines[0], title, "    ", width));
        for (int i = 1; i < descLines.length; i++) {
            String l = descLines[i].strip();
            if (l.isEmpty()) continue;
            out.addAll(wrap(l, "    ", "      ", width));
        }

        String pad = console ? "  " : "";
        int labelWidth =
                Math.max(
                        Math.max(labels.aliases().length(), labels.permission().length()),
                        Math.max(labels.target().length(), labels.usage().length()));
        java.util.function.Function<String, String> key =
                k -> console ? pad + k + " ".repeat(labelWidth - k.length() + 1) : k + " ";

        if (!e.aliases().isEmpty()) {
            out.add(key.apply(labels.aliases()) + String.join(", ", e.aliases()));
        }

        String perm = a.permission().isEmpty() ? labels.none() : a.permission();
        if (!a.permissionTargeted().isEmpty()) {
            perm += " " + String.format(labels.targetedPermissionFormat(), a.permissionTargeted());
        }
        String permKey = key.apply(labels.permission());
        out.addAll(wrap(perm, permKey, " ".repeat(console ? permKey.length() : 2), width));

        out.add(key.apply(labels.target()) + targetDescription(a.targetRequirement(), console));

        List<String> usages = usageLines(a, console);
        if (usages.size() == 1 && console) {
            String k = key.apply(labels.usage());
            out.addAll(wrap(usages.get(0), k, " ".repeat(k.length() + 4), width));
        } else {
            out.add(console ? pad + labels.usage() : labels.usage());
            for (String u : usages) {
                out.addAll(wrap(u, console ? "    " : "  ", console ? "        " : "    ", width));
            }
        }
        return out;
    }

    private static String targetDescription(Command.TargetRequirement req, boolean console) {
        return switch (req) {
            case NONE -> "none";
            case OFFLINE -> "an offline player (@<UID>)";
            case PLAYER -> console
                    ? "a player, online or offline (@<UID> required)"
                    : "a player, online or offline (@<UID>, default: you)";
            case ONLINE -> console
                    ? "an online player (@<UID> required)"
                    : "an online player (@<UID>, default: you)";
        };
    }
}
