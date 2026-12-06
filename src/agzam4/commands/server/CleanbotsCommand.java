package agzam4.commands.server;

import agzam4.CommandsManager.CommandSender;
import agzam4.CommandsManager.ReceiverType;
import agzam4.commands.CommandHandler;
import agzam4.managers.BotCleanup;
import agzam4.managers.BotCleanup.BotCleanupResult;
import agzam4.utils.Log;
import arc.struct.Seq;
import arc.util.Strings;

public class CleanbotsCommand extends CommandHandler<Object> {

	{
		parms = "[dry|run] [bot-ip] [playtime=N] [joins=N]";
		desc = "Очистка PlayerInfo / БД по фильтрам (условия объединяются по AND)";
	}

	@Override
	public void command(String[] args, CommandSender sender, Object receiver, ReceiverType type) {
		boolean dryRun = true;
		boolean hasExplicitFilter = false;
		boolean requireBotIp = false;
		int maxPlaytime = -1;
		int maxJoins = -1;

		for (String raw : args) {
			String arg = raw.trim();
			if(arg.isEmpty()) continue;
			String lower = arg.toLowerCase();

			if(lower.equals("run")) {
				dryRun = false;
			} else if(lower.equals("dry")) {
				dryRun = true;
			} else if(lower.equals("bot-ip") || lower.equals("botip") || lower.equals("bots")) {
				requireBotIp = true;
				hasExplicitFilter = true;
			} else if(lower.startsWith("playtime=") || lower.startsWith("playtime<=") || lower.startsWith("pt=")) {
				String val = arg.substring(arg.indexOf('=') + 1);
				if(!Strings.canParseInt(val) || Strings.parseInt(val) < 0) {
					sender.sendMessage("Некорректное значение playtime: " + val);
					return;
				}
				maxPlaytime = Strings.parseInt(val);
				hasExplicitFilter = true;
			} else if(lower.startsWith("joins=") || lower.startsWith("joins<=") || lower.startsWith("j=")) {
				String val = arg.substring(arg.indexOf('=') + 1);
				if(!Strings.canParseInt(val) || Strings.parseInt(val) < 0) {
					sender.sendMessage("Некорректное значение joins: " + val);
					return;
				}
				maxJoins = Strings.parseInt(val);
				hasExplicitFilter = true;
			} else {
				sender.sendMessage("Использование: cleanbots [dry|run] [bot-ip] [playtime=N] [joins=N]");
				return;
			}
		}

		if(!hasExplicitFilter) {
			requireBotIp = true;
			maxPlaytime = 0;
			maxJoins = 1;
		}

		boolean postToAppThread = type != ReceiverType.player;
		try {
			BotCleanupResult result = BotCleanup.run(dryRun, requireBotIp, maxPlaytime, maxJoins, postToAppThread);
			sender.sendMessage(BotCleanup.formatReport(result));
		} catch (Throwable t) {
			Log.err(t);
			sender.sendMessage("Ошибка очистки: " + t.getMessage());
		}
	}
	
	@Override
	public Seq<?> complete(String[] args, Object receiver, ReceiverType type) {
		return Seq.with("dry", "run", "joins<=", "playtime<=");
	}
	
}
