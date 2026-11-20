package agzam4.commands;

import agzam4.AgzamPlugin;
import agzam4.CommandsManager;
import agzam4.CommandsManager.PlayerCommand;
import agzam4.commands.any.*;
import agzam4.commands.players.AuthCommand;
import agzam4.commands.players.DiscordCommand;
import agzam4.commands.players.VotekickCommand;
import agzam4.roles.Rules;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.struct.Seq;
import arc.util.Strings;
import mindustry.gen.Groups;
import mindustry.gen.Iconc;

public class PlayerCommandsRegistrar {

	public static void register() {
		CommandsManager.playerCommand("help", "[страница]", "Список всех команд", (args, player) -> {
			if (CommandsManager.require(args.length > 0 && !Strings.canParseInt(args[0]), player, "[red]\"страница\" может быть только числом.")) return;
			final int commandsPerPage = 6;
			int count = 0;
			Seq<PlayerCommand> pCmds = CommandsManager.playerCommands();
			for (int i = 0; i < pCmds.size; i++) {
				if (pCmds.get(i).check(player)) count++;
			}
			int pages = Math.max(1, Mathf.ceil((float) count / commandsPerPage));
			int page = (args.length > 0 ? Strings.parseInt(args[0]) : 1) - 1;
			if (count == 0) {
				player.sendMessage("[lightgray]Нет доступных команд.");
				return;
			}
			if (CommandsManager.require(page >= pages || page < 0, player, "[red]\"страница\" должна быть числом между[orange] 1[] и[orange] " + pages + "[red]")) return;
			StringBuilder result = new StringBuilder();
			result.append(Strings.format("[orange]-- Страница команд[lightgray] @[gray]/[lightgray]@[orange] --\n\n", (page + 1), pages));
			int skip = commandsPerPage * page;
			for (int i = 0; i < pCmds.size; i++) {
				if (!pCmds.get(i).check(player)) continue;
				if (--skip >= 0) continue;
				if (-skip > commandsPerPage) break;
				PlayerCommand command = pCmds.get(i);
				result.append("[orange] /").append(command.text).append("[white] ").append(command.parms).append("[lightgray] - ").append(command.desc + (command.admin ? " [red] Только для администраторов" : "")).append("\n");
			}
			player.sendMessage(result.toString());
		});
		
		CommandsManager.playerCommand(new VotekickCommand());
		CommandsManager.playerCommand(new DiscordCommand());
		CommandsManager.playerCommand(new AuthCommand());

		CommandsManager.anyCommand(new SkipmapCommand());
		CommandsManager.anyCommand(new SmvoteCommand());
		CommandsManager.anyCommand(new MapinfoCommand());
		CommandsManager.anyCommand(new MapsCommand());
		CommandsManager.anyCommand(new VoteCommand());

		CommandsManager.playerCommand("a", "<сообщение...>", "Сообщение администраторам", (args, player) -> {
			String raw = "[#" + Color.scarlet.toString() + "]" + Iconc.admin + " " + player.coloredName() + ":[red] " + args[0];
			Groups.player.each(p -> Rules.has(p, Permissions.adminChat), a -> a.sendMessage(raw, player, args[0]));
		});

		CommandsManager.playerCommand("pluginfo", "info about pluging", (arg, player) -> {
			player.sendMessage(""
					+ "[green] Agzam's plugin " + AgzamPlugin.version() + "\n"
					+ "[gray] Download: github.com/Agzam4/Mindustry-plugin");
		});
	}
}
