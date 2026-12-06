package agzam4.commands.server;

import agzam4.CommandsManager.CommandSender;
import agzam4.CommandsManager.ReceiverType;
import agzam4.commands.CommandHandler;
import agzam4.managers.BotCleanup;
import agzam4.managers.BotCleanup.BotCleanupResult;
import agzam4.utils.Log;
import arc.struct.Seq;

public class CleanbotsCommand extends CommandHandler<Object> {

	{
		parms = "[dry|run] [bots-only]";
		desc = "Очистка ботов и пустых записей PlayerInfo / БД";
	}

	@Override
	public void command(String[] args, CommandSender sender, Object receiver, ReceiverType type) {
		boolean dryRun = true;
		boolean includeSingleJoin = true;

		for (String raw : args) {
			String arg = raw.trim();
			if(arg.isEmpty()) continue;
			if(arg.equalsIgnoreCase("run")) {
				dryRun = false;
			} else if(arg.equalsIgnoreCase("dry")) {
				dryRun = true;
			} else if(arg.equalsIgnoreCase("bots-only") || arg.equalsIgnoreCase("bots")) {
				includeSingleJoin = false;
			} else {
				sender.sendMessage("Использование: cleanbots [dry|run] [bots-only]");
				return;
			}
		}

		boolean postToAppThread = type != ReceiverType.player;
		try {
			BotCleanupResult result = BotCleanup.run(dryRun, includeSingleJoin, postToAppThread);
			sender.sendMessage(BotCleanup.formatReport(result));
		} catch (Throwable t) {
			Log.err(t);
			sender.sendMessage("Ошибка очистки: " + t.getMessage());
		}
	}

	@Override
	public Seq<?> complete(String[] args, Object receiver, ReceiverType type) {
		return Seq.with("dry", "run", "bots-only");
	}
}
