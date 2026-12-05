package agzam4.commands.server;

import agzam4.CommandsManager.CommandSender;
import agzam4.CommandsManager.ReceiverType;
import agzam4.commands.CommandHandler;
import agzam4.utils.MemoryProfiler;
import arc.util.Strings;

public class MemoryCommand extends CommandHandler<Object> {

	{
		parms = "[top] [all]";
		desc = "Профилировка памяти JVM и гистограмма классов";
	}

	@Override
	public void command(String[] args, CommandSender sender, Object receiver, ReceiverType type) {
		int top = 30;
		boolean all = false;

		for(String raw : args) {
			String arg = raw.trim();
			if(arg.isEmpty()) continue;
			if(arg.equalsIgnoreCase("all") || arg.equalsIgnoreCase("-all")) {
				all = true;
			} else if(Strings.canParsePositiveInt(arg)) {
				top = Strings.parseInt(arg);
			} else {
				sender.sendMessage("Использование: memory [top] [all]");
				return;
			}
		}

		sender.sendMessage(MemoryProfiler.report(top, all));
	}
}
