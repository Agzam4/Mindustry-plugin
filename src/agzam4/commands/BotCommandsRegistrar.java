package agzam4.commands;

import agzam4.Images;
import agzam4.achievements.AchievementsManager;
import agzam4.achievements.AchievementsManager.Achievement;
import agzam4.admins.Admins;
import agzam4.bot.TelegramBot;
import agzam4.CommandsManager;
import agzam4.CommandsManager.BotCommand;
import agzam4.database.Databases;
import agzam4.database.Databases.PlayerEntity;
import agzam4.managers.Players;
import agzam4.moderation.Kicks;
import agzam4.roles.Rules;
import agzam4.utils.Log;
import arc.util.Nullable;
import arc.util.Strings;
import mindustry.Vars;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.net.Administration.PlayerInfo;

public class BotCommandsRegistrar {

	public static void register() {
		CommandsManager.botCommand("help", "Список всех команд", (args, receiver) -> {
			StringBuilder result = new StringBuilder("Команды:\n");
			for (BotCommand command : CommandsManager.botCommands()) {
				if (!receiver.hasPermissions(command.text)) continue;
				result.append("/").append(command.text).append(" ").append(TelegramBot.escapeHtml(command.parms)).append("<i> - ").append(command.desc).append("</i>\n");
			}
			receiver.sendMessage(result.toString());
		});

		CommandsManager.botCommand("players", "Список игроков", (args, receiver) -> {
			if (CommandsManager.require(Groups.player.size() == 0, receiver, "Нет игроков")) return;
			try {
				StringBuilder msg = new StringBuilder("Players:");
				Groups.player.each(p -> 
					msg.append("\nName: <code>").append(TelegramBot.strip(p.plainName()))
					.append("</code>\nID: <code>#").append(p.id)
					.append("</code>\nIP: <code>").append(p.ip())
					.append("</code>\nUSID: <code>").append(p.usid())
					.append("</code>\nUUID: <code>").append(p.uuid())
					.append("</code>\n***")
				);
				receiver.sendMessage(msg.toString());
			} catch (Exception e) {
				receiver.sendMessage("<code>" + e.getMessage() + "</code>");
			}
		});

		CommandsManager.botCommand("player", "<uuid>", "Информация об игроке", (args, receiver) -> {
			if (CommandsManager.require(args.length < 1, receiver, "arguments err")) return;
			
			String uuid = args[0];
			
			PlayerEntity entity = Players.joinedEntity(uuid);
			boolean online = true;
			if (entity == null) {
				online = false;
				entity = Databases.player(uuid);
			}
			
			@Nullable PlayerInfo info = Vars.netServer.admins.playerInfo.get(uuid);
			
			StringBuilder msg = new StringBuilder("Player <code>").append(uuid).append("</code>:\n");
			msg.append(online ? "(online)\n" : "(offline)\n");
			
			if (info != null) {
				msg.append("<b><u>Names:</u></b>\n");
				info.names.each(name -> msg.append("- <code>").append(TelegramBot.strip(name)).append("</code>\n"));

				msg.append("<b><u>IPs:</u></b>\n");
				info.ips.each(ip -> msg.append("- <code>").append(TelegramBot.strip(ip)).append("</code>\n"));
			}
			
			if (entity != null) {
				long playtimeMinutes = entity.playtime;
				long playtimeHours = playtimeMinutes / 60;
				long playtimeDays = playtimeHours / 24;
				playtimeHours %= 24;
				playtimeMinutes %= 60;

				msg.append("<b><u>Playtime:</u></b> ");
				if (playtimeDays > 0) msg.append("<b>").append(playtimeDays).append("</b> days ");
				if (playtimeHours > 0) msg.append("<b>").append(playtimeHours).append("</b>:");
				msg.append("<b>").append(playtimeMinutes < 10 ? ("0" + playtimeMinutes) : playtimeMinutes).append("</b>");

				msg.append("\n<b><u>Achivments:</u></b> ");
				entity.eachAchievements(a -> {
					msg.append(Strings.format("\n@ @ on @", Achievement.values()[a.type], a.tier, AchievementsManager.mapsIds.findKey(a.map, false)));
				});
			}
			
			receiver.sendMessage(msg.toString());
		});

		CommandsManager.botCommand("this", "информация", (args, receiver) -> {
			StringBuilder result = new StringBuilder();
			result.append(Strings.format("<b><u>User</u></b>:\nID: <code>u-@</code>\nTags: <code>@</code>\nPermissions: <code>@</code>", 
					receiver.user.fuid(), receiver.user.tagsString("</code> <code>"), receiver.user.permissionsString("</code> <code>")));
			if (receiver.user != receiver.chat) result.append(Strings.format("\n<b><u>Chat</u></b>:\nID: <code>c-@</code>\nTags: <code>@</code>\nPermissions: <code>@</code>", 
					receiver.chat.fuid(), receiver.chat.tagsString("</code> <code>"), receiver.chat.permissionsString("</code> <code>")));
			receiver.sendMessage(result.toString());
		});

		CommandsManager.botCommand("map", "mini screen of map", (args, receiver) -> {
			receiver.chat.message(Images.screenshot(0, 0, Vars.world.width(), Vars.world.height(), true));
		});

		CommandsManager.botCommand("mapm", "large screen of map", (args, receiver) -> {
			receiver.chat.message(Images.screenshot(0, 0, Vars.world.width(), Vars.world.height(), false));
		});

		CommandsManager.botCommand("at", "<player>", "screen around player", (args, receiver) -> {
			if (CommandsManager.require(args.length != 1, receiver, "wrong args amount")) return;
			Player found = Groups.player.find(p -> p.plainName().equalsIgnoreCase(args[0]));
			if (found == null) found = Groups.player.find(p -> p.plainName().indexOf(args[0]) != -1);
			if (found == null) {
				receiver.sendMessage("Player <i>" + args[0] + "</i> not found");
				return;
			}
			receiver.chat.message(Images.screenshot(found));
		});

		CommandsManager.botCommand("say", "<message...>", "оправить сообщение в игровой чат", (args, receiver) -> {
			if (CommandsManager.require(args.length != 1, receiver, "wrong args amount")) return;
			mindustry.gen.Call.sendMessage(Strings.format("[coral][[[white]@[coral]]:[white] @", receiver.user.name, args[0]));
		});

		CommandsManager.botCommand("kick", "[игрок] [причина...]", "Проголосовать, чтобы кикнуть игрока по уважительной причине", (args, receiver) -> {
			try {
				if (args.length == 0) {
					StringBuilder builder = new StringBuilder();
					builder.append("Игроки для кика:");
					Groups.player.each(p -> !p.admin && p.con != null, p -> {
						builder.append(Strings.format("\n<code>@</code> <code>#@</code>", TelegramBot.strip(p.name), p.id()));
					});
					receiver.sendMessage(builder.toString());
					return;
				}
				
				if (CommandsManager.require(args.length != 2, receiver, "wrong args amount")) return;
				
				String reason = args[1];
				if (reason.equalsIgnoreCase("g") || reason.equalsIgnoreCase("г")) reason = "гриф";
				if (reason.equalsIgnoreCase("f") || reason.equalsIgnoreCase("ф")) reason = "фрикик";

				Player found;
				if (args[0].length() > 1 && args[0].startsWith("#") && Strings.canParseInt(args[0].substring(1))) {
					int id = Strings.parseInt(args[0].substring(1));
					found = Groups.player.find(p -> p.id() == id);
				} else {
					found = Groups.player.find(p -> p.name.equalsIgnoreCase(args[0]));
					if (found == null) found = Groups.player.find(p -> p.name.equalsIgnoreCase(args[0]));
					if (found == null) found = Groups.player.find(p -> Strings.stripGlyphs(p.name).equalsIgnoreCase(Strings.stripGlyphs(args[0])));
					if (found == null) found = Groups.player.find(p -> Strings.stripColors(p.name).equalsIgnoreCase(Strings.stripColors(args[0])));
					if (found == null) found = Groups.player.find(p -> Strings.stripColors(Strings.stripGlyphs(p.name)).equalsIgnoreCase(Strings.stripColors(Strings.stripGlyphs(args[0]))));
				}
				if (found != null) {
					if (CommandsManager.require(Rules.has(found, Permissions.forceVotekick), receiver, "Этот игрок защищен пластаном")) return;
					if (CommandsManager.require(Rules.has(found, Permissions.whitelist), receiver, "Этот игрок защищен метастеклом")) return;
					Kicks.kickByName(receiver.user.name, found, reason);
					receiver.sendMessage("Игрок забанен");
				} else {
					receiver.sendMessage("Игрок " + args[0] + " не найден.");
				}
			} catch (Exception e) {
				Log.err(e);
				receiver.sendMessage(e.getLocalizedMessage());
			}
		});
	}
}
