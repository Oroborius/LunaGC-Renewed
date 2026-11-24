package emu.grasscutter.command.commands;

import static emu.grasscutter.utils.lang.Language.translate;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.command.*;
import emu.grasscutter.game.gacha.*;
import emu.grasscutter.game.player.Player;
import java.util.*;

/**
 * Controls the gacha banner rotation (data/Banners folder mode): show status, list / search the
 * banner sets, temporarily pin one, or step the rotation manually. Nothing is persisted: a restart
 * returns to normal rotation from the first set.
 */
@Command(
        label = "banner",
        aliases = {"banners"},
        usage = {
            "status",
            "list [page]",
            "find <text|itemId>",
            "pin <index|path|text> [minutes] [--first]",
            "unpin",
            "next",
            "prev"
        },
        permission = "server.banner",
        targetRequirement = Command.TargetRequirement.NONE)
public final class BannerCommand implements CommandHandler {
    private static final int PAGE_SIZE = 15;
    private static final int MAX_FIND_RESULTS = 30;
    private static final long DEFAULT_PIN_MINUTES = 60;

    @Override
    public void execute(Player sender, Player targetPlayer, List<String> args) {
        var gacha = Grasscutter.getGameServer().getGachaSystem();
        String sub = args.isEmpty() ? "status" : args.get(0).toLowerCase(Locale.ROOT);
        var rest = args.isEmpty() ? List.<String>of() : args.subList(1, args.size());

        switch (sub) {
            case "status", "info" -> status(sender, gacha);
            case "list", "ls" -> list(sender, gacha, rest);
            case "find", "search" -> find(sender, gacha, rest);
            case "pin", "set" -> pin(sender, gacha, rest);
            case "unpin", "resume" -> unpin(sender, gacha);
            case "next" -> step(sender, gacha, 1);
            case "prev", "previous" -> step(sender, gacha, -1);
            default -> sendUsageMessage(sender);
        }
    }

    // ---------------------------------------------------------------------------------------------

    private static String gachaTypeName(int gachaType) {
        return switch (gachaType) {
            case 100 -> "Beginner";
            case 200 -> "Standard";
            case 301 -> "Character";
            case 302 -> "Weapon";
            case 400 -> "Character-2";
            case 500 -> "Chronicled";
            default -> "type " + gachaType;
        };
    }

    private static String formatDuration(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s >= 3600) return "%dh %02dm".formatted(s / 3600, (s % 3600) / 60);
        if (s >= 60) return "%dm %02ds".formatted(s / 60, s % 60);
        return s + "s";
    }

    private static String bannerLine(int gachaType, String comment, int[] rateUp5) {
        var sb = new StringBuilder("  [").append(gachaType).append(' ').append(gachaTypeName(gachaType)).append("] ");
        sb.append(comment == null || comment.isEmpty() ? "(no comment)" : comment);
        if (rateUp5.length > 0) sb.append("  5*: ").append(Arrays.toString(rateUp5));
        return sb.toString();
    }

    private static String frameLine(BannerFrames.Frame f) {
        return "#%d  %s  —  %s".formatted(f.index() + 1, f.path(), f.summary());
    }

    private boolean requireRotation(Player sender, GachaSystem gacha) {
        if (gacha.isRotationEnabled()) return true;
        CommandHandler.sendTranslatedMessage(sender, "commands.banner.not_rotating");
        return false;
    }

    private void reopenHint(Player sender) {
        CommandHandler.sendTranslatedMessage(sender, "commands.banner.reopen");
    }

    // ---------------------------------------------------------------------------------------------

    private void status(Player sender, GachaSystem gacha) {
        var st = gacha.getRotationStatus();
        long now = System.currentTimeMillis();
        var sb = new StringBuilder();
        if (!st.enabled()) {
            sb.append(translate(sender, "commands.banner.status_legacy"));
        } else {
            sb.append(
                    translate(
                            sender,
                            "commands.banner.status_frame",
                            String.valueOf(st.index() + 1),
                            String.valueOf(st.frameCount()),
                            st.path()));
            sb.append('\n');
            if (st.pinned()) {
                String left =
                        st.pinUntil() > 0
                                ? formatDuration(st.pinUntil() - now)
                                : translate(sender, "commands.banner.until_unpin");
                sb.append(
                        translate(
                                sender,
                                "commands.banner.status_pinned",
                                left,
                                String.valueOf(st.resumeIndex() + 1)));
            } else if (st.nextChangeAt() > 0) {
                sb.append(
                        translate(
                                sender,
                                "commands.banner.status_rotating",
                                formatDuration(st.intervalMs()),
                                formatDuration(st.nextChangeAt() - now)));
            } else {
                sb.append(translate(sender, "commands.banner.status_single"));
            }
        }
        sb.append('\n').append(translate(sender, "commands.banner.active_banners"));
        for (var b : gacha.getActiveBanners())
            sb.append('\n').append(bannerLine(b.getGachaType(), b.getComment(), b.getRateUpItems5()));
        CommandHandler.sendMessage(sender, sb.toString());
    }

    private void list(Player sender, GachaSystem gacha, List<String> args) {
        if (!requireRotation(sender, gacha)) return;
        var frames = gacha.getFrameSummaries();
        int pages = Math.max(1, (frames.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = 1;
        if (!args.isEmpty()) {
            try {
                page = Integer.parseInt(args.get(0));
            } catch (NumberFormatException e) {
                sendUsageMessage(sender);
                return;
            }
        }
        page = Math.max(1, Math.min(pages, page));
        int current = gacha.getRotationStatus().index();
        var sb =
                new StringBuilder(
                        translate(
                                sender,
                                "commands.banner.list_header",
                                String.valueOf(page),
                                String.valueOf(pages),
                                String.valueOf(frames.size())));
        for (int i = (page - 1) * PAGE_SIZE; i < Math.min(frames.size(), page * PAGE_SIZE); i++) {
            var f = frames.get(i);
            sb.append('\n').append(f.index() == current ? "> " : "  ").append(frameLine(f));
        }
        if (page < pages)
            sb.append('\n').append(translate(sender, "commands.banner.list_more", String.valueOf(page + 1)));
        CommandHandler.sendMessage(sender, sb.toString());
    }

    private void find(Player sender, GachaSystem gacha, List<String> args) {
        if (args.isEmpty()) {
            sendUsageMessage(sender);
            return;
        }
        if (!requireRotation(sender, gacha)) return;
        String query = String.join(" ", args);
        var found = BannerFrames.find(gacha.getFrameSummaries(), query);
        if (found.isEmpty()) {
            CommandHandler.sendTranslatedMessage(sender, "commands.banner.no_match", query);
            return;
        }
        var sb =
                new StringBuilder(
                        translate(
                                sender, "commands.banner.find_header", String.valueOf(found.size()), query));
        for (int i = 0; i < Math.min(found.size(), MAX_FIND_RESULTS); i++)
            sb.append('\n').append("  ").append(frameLine(found.get(i)));
        if (found.size() > MAX_FIND_RESULTS)
            sb.append('\n').append("  … +").append(found.size() - MAX_FIND_RESULTS);
        sb.append('\n').append(translate(sender, "commands.banner.find_hint"));
        CommandHandler.sendMessage(sender, sb.toString());
    }

    private void pin(Player sender, GachaSystem gacha, List<String> rawArgs) {
        if (rawArgs.isEmpty()) {
            sendUsageMessage(sender);
            return;
        }
        if (!requireRotation(sender, gacha)) return;

        var args = new ArrayList<String>();
        boolean first = false;
        for (String a : rawArgs) {
            if (a.equalsIgnoreCase("--first") || a.equalsIgnoreCase("-f")) first = true;
            else if (!a.isEmpty()) args.add(a);
        }
        // A trailing integer is the duration in minutes, as long as something precedes it.
        long minutes = DEFAULT_PIN_MINUTES;
        if (args.size() >= 2) {
            try {
                minutes = Long.parseLong(args.get(args.size() - 1));
                args.remove(args.size() - 1);
            } catch (NumberFormatException ignored) {
                // not a duration; part of the target
            }
        }
        if (args.isEmpty() || minutes < 0) {
            sendUsageMessage(sender);
            return;
        }
        String target = String.join(" ", args);

        var frames = gacha.getFrameSummaries();
        var res = BannerFrames.resolve(frames, target, first);
        if (!res.isUnique()) {
            if (res.candidates().isEmpty()) {
                CommandHandler.sendTranslatedMessage(sender, "commands.banner.no_match", target);
                return;
            }
            var sb =
                    new StringBuilder(
                            translate(
                                    sender,
                                    "commands.banner.ambiguous",
                                    String.valueOf(res.candidates().size()),
                                    target));
            for (int i = 0; i < Math.min(res.candidates().size(), MAX_FIND_RESULTS); i++)
                sb.append('\n').append("  ").append(frameLine(res.candidates().get(i)));
            CommandHandler.sendMessage(sender, sb.toString());
            return;
        }

        var frame = frames.get(res.index());
        if (frame.error() != null) {
            CommandHandler.sendTranslatedMessage(
                    sender, "commands.banner.unreadable", frame.path(), frame.error());
            return;
        }
        gacha.pinFrame(res.index(), minutes * 60_000L);
        String duration =
                minutes > 0
                        ? formatDuration(minutes * 60_000L)
                        : translate(sender, "commands.banner.until_unpin");
        CommandHandler.sendTranslatedMessage(
                sender,
                "commands.banner.pinned",
                String.valueOf(res.index() + 1),
                frame.path(),
                duration);
        CommandHandler.sendMessage(sender, "  " + frame.summary());
        reopenHint(sender);
    }

    private void unpin(Player sender, GachaSystem gacha) {
        if (!requireRotation(sender, gacha)) return;
        if (!gacha.unpinFrame()) {
            CommandHandler.sendTranslatedMessage(sender, "commands.banner.not_pinned");
            return;
        }
        var st = gacha.getRotationStatus();
        CommandHandler.sendTranslatedMessage(
                sender, "commands.banner.unpinned", String.valueOf(st.index() + 1), st.path());
        reopenHint(sender);
    }

    private void step(Player sender, GachaSystem gacha, int delta) {
        if (!requireRotation(sender, gacha)) return;
        boolean wasPinned = gacha.getRotationStatus().pinned();
        gacha.stepFrame(delta);
        var st = gacha.getRotationStatus();
        if (wasPinned) CommandHandler.sendTranslatedMessage(sender, "commands.banner.step_unpinned");
        CommandHandler.sendTranslatedMessage(
                sender, "commands.banner.stepped", String.valueOf(st.index() + 1), String.valueOf(st.frameCount()), st.path());
        reopenHint(sender);
    }
}
