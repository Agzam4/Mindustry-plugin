package agzam4.commands;

import agzam4.CommandsManager;
import agzam4.commands.admin.AdminCommand;
import agzam4.commands.admin.BotCommand;
import agzam4.commands.admin.BrushCommand;
import agzam4.commands.admin.CustomCommand;
import agzam4.commands.admin.MCommand;
import agzam4.commands.admin.MbCommand;
import agzam4.commands.admin.NickCommand;
import agzam4.commands.admin.UnitCommand;
import agzam4.commands.server.*;
import agzam4.events.ServerEventsManager;

public class AdminCommandsRegistrar {

	public static void register() {
		CommandsManager.adminCommand(new AdminCommand());
		CommandsManager.adminCommand(new UnitCommand());
		CommandsManager.adminCommand(new BrushCommand());
		CommandsManager.adminCommand(new BotCommand());
		CommandsManager.adminCommand(new NickCommand());
		CommandsManager.adminCommand(new MCommand());
		CommandsManager.adminCommand(new MbCommand());
		CommandsManager.adminCommand(new CustomCommand());
		CommandsManager.adminCommand("etrigger", "<trigger> [args...]", "Устанваливает кисточку", (args, player) -> ServerEventsManager.trigger(player, args));
		
		CommandsManager.serverCommand(new ConfigCommand());
		CommandsManager.serverCommand(new FillitemsCommand());
		CommandsManager.serverCommand(new NextmapCommand());
		CommandsManager.serverCommand(new EventCommand());
		CommandsManager.serverCommand(new RestartCommand());
		CommandsManager.serverCommand(new SetcustomCommand());
		CommandsManager.serverCommand(new UnbanCommand());
		CommandsManager.serverCommand(new LinkCommand());
		CommandsManager.serverCommand(new HelperCommand());
		CommandsManager.serverCommand(new SetnickCommand());
		CommandsManager.serverCommand(new TeamCommand());
		CommandsManager.serverCommand(new ReloadmapsCommand());
		CommandsManager.serverCommand(new RunwaveCommand());
		CommandsManager.serverCommand(new BansCommand());
		CommandsManager.serverCommand(new Banlist());
		CommandsManager.serverCommand(new ChatfilterCommand());
		CommandsManager.serverCommand(new JsCommand());
		CommandsManager.serverCommand(new SetdiscordCommand());
		CommandsManager.serverCommand(new ThreadsCommand());
		CommandsManager.serverCommand(new DoorscapCommand());
		CommandsManager.serverCommand(new SandboxCommand());
		CommandsManager.serverCommand(new ExtrastarCommand());
		CommandsManager.serverCommand(new InfoCommand());
		CommandsManager.serverCommand(new AsCommand());
		CommandsManager.serverCommand(new StatCommand());
		CommandsManager.serverCommand(new McpCommand());
		CommandsManager.serverCommand(new MuteCommand());
		CommandsManager.serverCommand(new MemoryCommand());
		CommandsManager.serverCommand(new CleanbotsCommand());
	}
}
