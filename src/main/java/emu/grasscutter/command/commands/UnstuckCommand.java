package emu.grasscutter.command.commands;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.command.*;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.player.Player;
import java.util.List;

/** Moves a player to a safe spot: yourself with no arguments, or another player by UID. */
@Command(
        label = "unstuck",
        usage = {"", "<uid>"},
        resolveTarget = false,
        targetRequirement = Command.TargetRequirement.NONE)
public final class UnstuckCommand implements CommandHandler {

    @Override
    public void execute(Player sender, Player targetPlayer, List<String> args) {
        int uid;
        if (args.isEmpty() && sender != null) {
            uid = sender.getUid();
        } else if (args.size() == 1) {
            try {
                var arg = args.getFirst();
                uid = Integer.parseInt(arg.startsWith("@") ? arg.substring(1) : arg);
            } catch (NumberFormatException e) {
                CommandHandler.sendTranslatedMessage(sender, "commands.generic.invalid.uid");
                return;
            }

            if (sender != null
                    && sender.getUid() != uid
                    && !sender.getAccount().hasPermission("player.unstuck.others")) {
                CommandHandler.sendTranslatedMessage(sender, "commands.generic.permission_error");
                return;
            }
        } else {
            this.sendUsageMessage(sender);
            return;
        }

        var online = Grasscutter.getGameServer().getPlayers().get(uid);
        String result;
        if (online != null) {
            result = online.getStuckRecovery().unstuck(online);
            // The moved player already got a message of their own.
            if (sender == online && result.equals("commands.unstuck.success")) return;
        } else if (DatabaseHelper.requestUnstuck(uid)) {
            result = "commands.unstuck.next_login";
        } else {
            result = "commands.execution.player_exist_error";
        }
        CommandHandler.sendTranslatedMessage(sender, result);
    }
}
