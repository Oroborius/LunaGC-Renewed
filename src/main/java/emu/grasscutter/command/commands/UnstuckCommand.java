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
        permissionTargeted = "player.unstuck.others",
        targetRequirement = Command.TargetRequirement.NONE)
public final class UnstuckCommand implements CommandHandler {

    @Override
    public void execute(Player sender, Player targetPlayer, List<String> args) {
        int uid;
        if (!args.isEmpty()) {
            try {
                uid = Integer.parseInt(args.get(0));
            } catch (NumberFormatException e) {
                CommandHandler.sendTranslatedMessage(sender, "commands.generic.invalid.uid");
                return;
            }
        } else if (targetPlayer != null) {
            uid = targetPlayer.getUid();
        } else {
            this.sendUsageMessage(sender);
            return;
        }

        // A UID given as a plain argument is not covered by the targeted permission check.
        if (sender != null
                && sender.getUid() != uid
                && !sender.getAccount().hasPermission("player.unstuck.others")) {
            CommandHandler.sendTranslatedMessage(sender, "commands.generic.permission_error");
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
