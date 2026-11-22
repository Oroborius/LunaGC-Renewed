package emu.grasscutter.command;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;
import emu.grasscutter.command.HelpFormatter.Entry;
import emu.grasscutter.command.HelpFormatter.Labels;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.reflections.Reflections;

/**
 * Offline check of the help output. Does not touch Grasscutter/Language (which would load the
 * server config): annotations are read by reflection and descriptions straight from en-US.json.
 * Writes the rendered samples to build/help-samples.txt.
 */
public final class HelpFormatterTest {
    private static Map<String, Class<?>> labels; // lower-case label -> class
    private static Map<String, Class<?>> aliases; // alias -> class (last registration wins)
    private static JsonObject commandStrings;

    @BeforeAll
    static void load() throws IOException {
        labels = new TreeMap<>();
        aliases = new HashMap<>();
        for (Class<?> c :
                new Reflections("emu.grasscutter.command.commands").getTypesAnnotatedWith(Command.class)) {
            Command a = c.getAnnotation(Command.class);
            labels.put(a.label().toLowerCase(Locale.ROOT), c);
            for (String alias : a.aliases()) aliases.put(alias, c);
        }
        try (Reader r =
                Files.newBufferedReader(
                        Path.of("src/main/resources/languages/en-US.json"), StandardCharsets.UTF_8)) {
            commandStrings = JsonParser.parseReader(r).getAsJsonObject().getAsJsonObject("commands");
        }
    }

    private static Class<?> resolve(String name) {
        Class<?> c = labels.get(name.toLowerCase(Locale.ROOT));
        return c != null ? c : aliases.get(name.toLowerCase(Locale.ROOT));
    }

    private static Entry entry(Class<?> c) {
        Command a = c.getAnnotation(Command.class);
        List<String> al = new ArrayList<>();
        for (String alias : a.aliases()) {
            if (alias.equalsIgnoreCase(a.label()) || resolve(alias) != c || al.contains(alias)) continue;
            al.add(alias);
        }
        String desc = "";
        JsonElement obj = commandStrings.get(a.label());
        if (obj != null && obj.isJsonObject() && obj.getAsJsonObject().has("description")) {
            desc = obj.getAsJsonObject().get("description").getAsString();
        }
        return new Entry(a.label(), al, desc, a, HelpFormatter.categoryOf(a.label()));
    }

    private static List<String> list(boolean console, int page) {
        List<Entry> entries = labels.values().stream().map(HelpFormatterTest::entry).toList();
        return HelpFormatter.renderList(entries, HelpFormatter.CATEGORY_ORDER, console, page);
    }

    private static List<String> detail(String name, boolean console) {
        return HelpFormatter.renderDetail(entry(resolve(name)), Labels.ENGLISH, console);
    }

    @Test
    void everyCommandHasADescription() {
        for (Class<?> c : labels.values()) {
            assertFalse(
                    entry(c).description().isBlank(),
                    "missing commands." + c.getAnnotation(Command.class).label() + ".description");
        }
    }

    @Test
    void consoleListIsCleanAndNarrow() {
        for (String line : list(true, 1)) {
            assertTrue(line.length() <= HelpFormatter.CONSOLE_WIDTH, "too wide: " + line);
            assertFalse(line.contains("\t") || line.contains("\n") || line.contains("<color"), line);
        }
    }

    @Test
    void usageNeverRepeatsTheCommandName() {
        for (Class<?> c : labels.values()) {
            Command a = c.getAnnotation(Command.class);
            for (String u : HelpFormatter.usageLines(a, true)) {
                String[] tok = u.split(" ");
                assertEquals(a.label(), tok[0]);
                if (tok.length > 1) {
                    String second = tok[1].replace("/", "").toLowerCase(Locale.ROOT);
                    assertNotEquals(a.label().toLowerCase(Locale.ROOT), second, u);
                    assertFalse(Arrays.asList(a.aliases()).contains(second), u);
                }
                assertFalse(u.contains("\n") || u.toLowerCase().contains("description:"), u);
            }
        }
        assertEquals(
                List.of("weather @<UID> [<weatherId>] [<climateType>]"),
                HelpFormatter.usageLines(resolve("weather").getAnnotation(Command.class), true));
    }

    @Test
    void stripKeepsPlaceholders() {
        assertEquals(
                "give <itemId> [lv<level>] Hi bold",
                HelpFormatter.stripFormatting(
                        "give <itemId> [lv<level>] <color=#FF0000>Hi</color> <b>bold</b>\u001B[0;39m"));
        assertEquals(
                List.of("a", "    b", "c"), HelpFormatter.consoleLines("a\n\tb\r\n<i>c</i>\n"));
    }

    @Test
    void writeSamples() throws IOException {
        StringBuilder sb = new StringBuilder();
        java.util.function.BiConsumer<String, List<String>> section =
                (title, lines) -> {
                    sb.append("===== ").append(title).append(" =====\n");
                    // What the console prints: one log record per line.
                    for (String l : HelpFormatter.consoleLines(String.join("\n", lines)))
                        sb.append("12:00:00 <INFO:?> ").append(l).append('\n');
                    sb.append('\n');
                };
        section.accept("console: help", list(true, 1));
        section.accept("console: help give", detail("give", true));
        section.accept("console: help weather", detail("weather", true));
        section.accept("console: help w", detail("w", true));
        section.accept("console: help setStats", detail("setStats", true));
        sb.append("===== in-game: /help (raw chat text, page 1) =====\n")
                .append(String.join("\n", list(false, 1)))
                .append("\n\n===== in-game: /help give =====\n")
                .append(String.join("\n", detail("give", false)))
                .append('\n');
        Path out = Path.of("build/help-samples.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, sb.toString());
    }
}
