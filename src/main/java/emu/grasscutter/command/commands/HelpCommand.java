package emu.grasscutter.command.commands;

import static emu.grasscutter.utils.lang.Language.translate;

import emu.grasscutter.command.*;
import emu.grasscutter.command.HelpFormatter.Entry;
import emu.grasscutter.command.HelpFormatter.Labels;
import emu.grasscutter.game.Account;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.utils.lang.Language;
import java.util.*;

@Command(
        label = "help",
        usage = {"[<command>]", "[<page>]"},
        targetRequirement = Command.TargetRequirement.NONE)
public final class HelpCommand implements CommandHandler {
    private static final String MISSING = "This value does not exist.";

    /**
     * Translate with a clean fallback: a missing key yields the en-US text (or {@code def}) instead
     * of the "This value does not exist..." diagnostic.
     */
    private static String tr(Player player, String key, String def) {
        String s = translate(player, key);
        if (s != null && !s.startsWith(MISSING)) return s;
        String en = Language.getLanguage("en-US").get(key);
        return (en == null || en.startsWith(MISSING)) ? def : en;
    }

    private static boolean canUse(Player player, Command annotation) {
        if (player == null) return true; // console sees everything
        Account account = player.getAccount();
        return account != null && account.hasPermission(annotation.permission());
    }

    private static Entry toEntry(Player player, CommandMap map, CommandHandler handler) {
        Command a = handler.getClass().getAnnotation(Command.class);
        // Only aliases that actually resolve to this command (e.g. "w" is claimed by two commands).
        List<String> aliases = new ArrayList<>();
        for (String alias : a.aliases()) {
            if (alias.equalsIgnoreCase(a.label())) continue;
            if (map.getHandler(alias.toLowerCase(Locale.ROOT)) != handler) continue;
            if (!aliases.contains(alias)) aliases.add(alias);
        }
        String desc = tr(player, handler.getDescriptionKey(), "");
        return new Entry(a.label(), aliases, desc, a, HelpFormatter.categoryOf(a.label()));
    }

    private static Labels labels(Player player) {
        return new Labels(
                tr(player, "commands.help.aliases", "Aliases:").strip(),
                tr(player, "commands.help.tip_need_permission", "Permission:").strip(),
                tr(player, "commands.help.tip_need_no_permission", "None").strip(),
                tr(player, "commands.execution.usage_prefix", "Usage:").strip(),
                Labels.ENGLISH.target(),
                Labels.ENGLISH.targetedPermissionFormat(),
                Labels.ENGLISH.noDescription());
    }

    private static void send(Player player, List<String> lines) {
        CommandHandler.sendMessage(player, String.join("\n", lines));
    }

    @Override
    public void execute(Player player, Player targetPlayer, List<String> args) {
        CommandMap map = CommandMap.getInstance();
        boolean console = player == null;

        if (args.isEmpty() || args.get(0).matches("\\d{1,4}")) {
            int page = args.isEmpty() ? 1 : Integer.parseInt(args.get(0));
            List<Entry> entries = new ArrayList<>();
            Set<CommandHandler> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            for (CommandHandler handler : map.getHandlersAsList()) {
                if (!seen.add(handler)) continue;
                Command a = handler.getClass().getAnnotation(Command.class);
                if (a == null || !canUse(player, a)) continue;
                entries.add(toEntry(player, map, handler));
            }
            send(player, HelpFormatter.renderList(entries, HelpFormatter.CATEGORY_ORDER, console, page));
            return;
        }

        String name = args.get(0).toLowerCase(Locale.ROOT);
        if (name.startsWith("/") || name.startsWith("!")) name = name.substring(1);
        CommandHandler handler = map.getHandler(name);
        if (handler == null) {
            List<String> lines = new ArrayList<>();
            lines.add(tr(player, "commands.generic.command_exist_error", "Unknown command.") + " " + name);
            final String q = name;
            List<String> similar =
                    map.getHandlersAsList().stream()
                            .map(CommandHandler::getLabel)
                            .filter(l -> l.toLowerCase(Locale.ROOT).contains(q))
                            .sorted(String.CASE_INSENSITIVE_ORDER)
                            .toList();
            if (!similar.isEmpty()) lines.add("Did you mean: " + String.join(", ", similar));
            lines.add("Type 'help' for the list of commands.");
            send(player, lines);
            return;
        }

        Command a = handler.getClass().getAnnotation(Command.class);
        List<String> lines =
                new ArrayList<>(
                        HelpFormatter.renderDetail(toEntry(player, map, handler), labels(player), console));
        if (!canUse(player, a)) {
            lines.add(
                    tr(
                            player,
                            "commands.help.warn_player_has_no_permission",
                            "Notice: You do not have permission to run this command."));
        }
        send(player, lines);
    }
}
