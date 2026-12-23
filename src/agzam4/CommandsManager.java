package agzam4;

import java.nio.ByteBuffer;

import agzam4.achievements.AchievementsManager;
import agzam4.achievements.AchievementsManager.Achievement;
import agzam4.admins.Admins;
import agzam4.bans.Bans;
import agzam4.bot.Bots;
import agzam4.bot.Bots.NotifyTag;
import agzam4.bot.TUser.MessageData;
import agzam4.bot.TelegramBot;
import agzam4.commands.*;
import agzam4.commands.players.*;
import agzam4.commands.server.*;
import agzam4.commands.admin.*;
import agzam4.commands.any.*;
import agzam4.database.Databases;
import agzam4.database.Databases.PlayerEntity;
import agzam4.events.*;
import agzam4.io.ByteBufferIO;
import agzam4.logs.LogEvents.*;
import agzam4.logs.Logs;
import agzam4.managers.Players;
import agzam4.moderation.Captcha;
import agzam4.moderation.Kicks;
import agzam4.roles.Roles;
import agzam4.server.Server;
import agzam4.utils.Log;
import arc.Events;
import arc.func.*;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.struct.*;
import arc.util.ArcRuntimeException;
import arc.util.CommandHandler.CommandRunner;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import mindustry.Vars;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.ctype.MappableContent;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.net.Administration.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.power.PowerGenerator;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.consumers.ConsumeItemExplode;

import static agzam4.Emoji.*;

public class CommandsManager {

	private CommandsManager() {}
	
	private static Server server = new Server();
	
	private static Player lastThoriumReactorPlayer;
	
	public static boolean needServerRestart;
	
	public static void init() {
		registerBotCommands();
		registerPlayersCommands();
		registerAdminCommands();
		
		Vars.netServer.addBinaryPacketHandler("agzam4.cmd-sug", (player, bs) -> {
			try {
				Cons2<Byte, Seq<?>> send = (id,result) -> {
					int maxSize = Byte.MAX_VALUE;
					int parts = (result.size+maxSize-1)/maxSize;
					for (int p = 0; p < parts; p++) {
						int offset = p*maxSize;
						int size = Math.min(offset+maxSize, result.size) - offset;
						var res = ByteBuffer.allocate(size * Byte.MAX_VALUE);
						res.put(id);
						res.putShort((short) offset);
						res.put((byte) (size));
						res.putShort((short) result.size);
						for (int i = 0; i < size; i++) {
							var obj = result.get(i+offset);
							if(obj instanceof MappableContent content) {
								res.put((byte) content.getContentType().ordinal());
								res.putShort(content.id);
							} else {
								res.put((byte) -1);
								ByteBufferIO.writeString(res, obj.toString());
							}
						}
						Call.clientBinaryPacketReliable(player.con, "agzam4.cmd-sug", res.array());
					}
				};
				
				var buffer = ByteBuffer.wrap(bs);
				
				byte id = buffer.get();
				
				String command = ByteBufferIO.readString(buffer);
				if(command.length() == 0) {
					var result = playerCommands.select(c -> c.check(player)).map(c -> c.text);
					send.get(id, result);
					return;
				}
				PlayerCommand cmd = playerCommands.find(c -> c.text.equals(command));
				if(cmd == null || !cmd.check(player)) return;

				var completer = commandCompleters.get(command);
				if(completer == null) return;
				
				String[] args = new String[buffer.get()];
				for (int i = 0; i < args.length; i++) {
					args[i] = ByteBufferIO.readString(buffer);
				}
				var result = completer.complete(args, player, ReceiverType.player);
				if(result == null) return;
				send.get(id, result);
				
			} catch (Exception e) {
				Log.err(e);
			}
		});
		
		Events.on(GameOverEvent.class, e -> {
			if(needServerRestart) {
				Game.stop();
			}
		});
		
		Events.on(PlayerLeave.class, e -> {
			if(e.player == null) return;

			Bots.notify(NotifyTag.playerConnection, NotifyTag.playerConnection.bungle("left", TelegramBot.strip(e.player.name), Players.joinedAmount()));
			Logs.event(new PlayerLeaveLogEvent(e.player, Players.joinedAmount()));
			
			PlayerData data = PlayersData.getData(e.player.uuid());
			if(data == null || data.disconnectedMessage == null) Call.sendMessage(e.player.coloredName() + "[accent] отключился");
			else Call.sendMessage("[accent]" + data.disconnectedMessage.replaceAll("@name", e.player.coloredName() + "[accent]"));
		});

    	Events.on(PlayerJoin.class, e -> {
			Call.hideHudText(e.player.con);
			Logs.event(new PlayerJoinLogEvent(e.player, Players.joinedAmount()));
			Bots.notify(NotifyTag.playerConnection,
    				Strings.format("<b>@</b>@ has joined <i>(@ players)</i>", TelegramBot.strip(e.player.name), (e.player.admin() ? " (admin)":""), Players.joinedAmount()),
    				Strings.format("<b>@</b>@ has joined <i>(@ players)</i> <code>@</code>", TelegramBot.strip(e.player.name), (e.player.admin() ? " (admin)":""), Players.joinedAmount(), e.player.uuid())
    		);
			
    		PlayerData data = PlayersData.getData(e.player.uuid());

    		if(data != null && data.name != null)  e.player.name(data.name);
    		
    		if(data == null || data.connectMessage == null) Call.sendMessage(e.player.coloredName() + "[accent] подключился");
    		else Call.sendMessage("[accent]" + data.connectMessage.replaceAll("@name", e.player.coloredName() + "[accent]"));
    		
    		ServerEventsManager.playerJoin(e);
    		e.player.name(e.player.name().replaceAll(" ", "_"));
    		
			float rate = 1f - (e.player.getInfo().timesKicked * 5 / (float) e.player.getInfo().timesJoined);
			rate = Math.max(rate, 0);
			rate = Math.min(rate, 1f);
			
			if(e.player.getInfo().timesJoined != 1) {
				int startCount = (int) Math.ceil(rate*5);
				StringBuilder stars = new StringBuilder();
				Color color = Color.HSVtoRGB(rate*120, 100, 100);
				boolean extrastar = Server.extrastarUids.contains(e.player.uuid());
				if(extrastar) color = Color.magenta;
				stars.append("[#");
				stars.append(color.toString());
				stars.append("]");
				int count = 5;
				for (int j = 0; j < startCount; j++) {
					stars.append('\ue809');
					count--;
				}
				Color color2 = Color.HSVtoRGB(rate*120, 100, 33);
				stars.append("[#");
				stars.append(color2.toString());
				stars.append("]");
				for (float j = 0; j < count; j++) stars.append('\ue809');
				if(extrastar) stars.append("[magenta]\ue813");
				Call.sendMessage("Игрок " + e.player.name() + "[white] имеет рейтинг " + stars.toString());
			} else {
				Call.sendMessage("Игрок " + e.player.name() + "[white] в первый раз на этом сервере!");
			}
			
			if(e.player != null) {
				if(Bans.isBot(e.player.ip())) {
					Captcha.onBotJoin(e.player);
				}
			}
			
    	});
    	Events.on(PlayerLeave.class, e -> {
			Captcha.onLeave(e.player);
    	});
		
		Vars.netServer.admins.addActionFilter(action -> {
			if(action.type == ActionType.pickupBlock) {
				if(action.tile == null) return true;
				if(action.tile.block() == Blocks.thoriumReactor || action.tile.block() == Blocks.impactReactor) return false;
			}
			if(action.type == ActionType.placeBlock) {
				if(action.tile == null) return true;
				if(action.block == Blocks.thoriumReactor || action.block == Blocks.impactReactor) {
					if(action.player == null) return false;
	                var cores = action.player.team().cores();
	                for (int i = 0; i < cores.size; i++) {
	                	if(cores.get(i).dst2(action.tile) <= 500*Vars.tilesize*Vars.tilesize) {
	                		if(lastThoriumReactorPlayer != action.player) Call.sendMessage("[scarlet]" + emojiAlert + " Внимание " + emojiAlert + " []Игрок [" + Game.colorToHex(action.player.color()) + "]" + action.player.name + " []строит реактор рядом с ядром (" + (int)(World.toTile(cores.get(i).dst(action.tile))) + " блоках от ядра)");
	                		lastThoriumReactorPlayer = action.player;
	                		return false;
	                	}
	                }
				}
				if(Vars.state.hasSpawns() && action.tile.block() != Blocks.thoriumReactor){
					for(Tile spawn : Vars.spawner.getSpawns()) {

						int trad = (int)(Vars.state.rules.dropZoneRadius / Vars.tilesize);

						Tile tile = action.tile;
						if(tile != null && action.block != null) {
							int minx = tile.x + action.block.sizeOffset;
							int miny = tile.y + action.block.sizeOffset;
							int cx = spawn.x;
							int cy = spawn.y;
							if(cx < minx) cx = minx;
							if(cx > minx + action.block.size-1) cx = minx + action.block.size-1;

							if(cy < miny) cy = miny;
							if(cy > miny + action.block.size-1) cy = miny + action.block.size-1;

							int dx = spawn.x - cx;
							int dy = spawn.y - cy;
							if(dx*dx + dy*dy <= trad*trad) return false;
						}
					}
				}
			}
			
			if(action.type == ActionType.depositItem) {
			    if(action.tile == null || action.item == null) return true;

			    if(action.item == Items.blastCompound) {
			        Block block = action.tile.block();


			        
			        if(block instanceof CoreBlock) return true;
			        if(block instanceof Turret) return true;
			        if(block instanceof GenericCrafter) return true;
			        if(block instanceof PowerGenerator) {
			        	for (int i = 0; i < block.consumers.length; i++) {
							if(block.consumers[i].getClass() == ConsumeItemExplode.class) return false;
						}
			        	return true;
			        }

//			        if(block == Blocks.combustionGenerator) {
//			        	action.player.sendMessage("[scarlet]" + emojiAlert + " Запрещено класть взрывчатую смесь в этот генератор!");
//			              }
//			                return false;
//			            }
//			        
//			        if(block.consumesItem(Items.blastCompound)) {
//			            return true;
//			        }
//
//			        if(action.player != null) {
//			            action.player.sendMessage("[scarlet]" + emojiAlert + " Запрещено класть взрывчатую смесь в этот блок!");
//			        }
			        return false;
			    }
			}

			return true;
		});
		Vars.netServer.admins.addChatFilter((player, text) -> {
			if(Captcha.handleChat(player, text)) return null;
			if(player != null && text != null) {
				Bots.notify(NotifyTag.chatMessage, "<u><b>" + TelegramBot.strip(player.name) + "</b></u>: " + TelegramBot.strip(text));
				Logs.event(new ChatMessageLogEvent(player, text));
			}
			if(Players.muted(player)) {
				final String t = text;
	            String raw = "[lightgray]" + Iconc.volumeOff + " [gray]" + Strings.stripColors(player.name()) + ":[gray] " + t;
	            Groups.player.each(p -> Admins.has(p, Permissions.readMute), a -> a.sendMessage(raw, player, t));
	            return null;
			}
			if(ChatfilterCommand.chatFilter) {
				text = "[white]" + text + "[white]";
				char[] msg = text.toCharArray();

				StringBuilder result = new StringBuilder();

				int noobI = -1;
				StringBuilder noob = new StringBuilder();
				for (int i = 0; i < msg.length; i++) {
					char c = msg[i];
					char uc = Character.toUpperCase(c);
					if(noob.length() == 0 && (uc == 'N' || uc == 'Н')) {
						noob.append(c);
						noobI = i;
					} else if(uc == 'O' || uc == 'У' || uc == 'Y') {
						noob.append(c);
					} else if(uc == 'Б' || uc == 'B') {
						noob.append(c);
					} else {
						if(noob.length() > 2) {
							boolean isUpper = Character.isUpperCase(noob.charAt(0));
							char end = Character.toUpperCase(noob.charAt(noob.length()-1));
							if(end == 'B' || end == 'Б') {
								result.delete(noobI, noobI+noob.length());
								if(end == 'B') {
									result.append(isUpper ? "Pr" : "pr");
									for (int j = 0; j < noob.length()-3; j++) {
										result.append('o');
									}
								} else {
									result.append(isUpper ? "Пр" : "пр");
									for (int j = 0; j < noob.length()-2; j++) {
										result.append('о');
									}
								}
							}
						}
						noob.delete(0, noob.length());
					}
					result.append(msg[i]);
				}
				text = result.toString();
			}
			return text;
		});
	}

	private static Seq<PlayerCommand> playerCommands = new Seq<PlayerCommand>();
	private static Seq<BaseCommand> serverCommands = new Seq<BaseCommand>();
	private static Seq<BotCommand> botCommands = new Seq<BotCommand>();
	private static ObjectMap<String, CommandHandler<? super Player>> commandCompleters = ObjectMap.of();
	private static ObjectSet<String> anyAcsessCommands = ObjectSet.with("help");

	public static void anyAccessCommand(String text) {
		anyAcsessCommands.add(text);
	}
	
	public static ObjectSet<String> getAnyAcsessCommands() {
		return anyAcsessCommands;
	}
	
	public static enum ReceiverType {
		
		player,
		server,
		bot,
		any;

		public String bungle(String name) {
			return Game.bungleDef("command.response." + name + "." + name(), Game.bungle("command.response." + name));
		}
		
		public String format(String name, Object... args) {
			return Strings.format(bungle(name), args);
//			return Game.bungle("command.response." + name + "." + name(), args);
		}

		public String err(String name) {
			if(this == player) return "[red]" + Game.bungle("command.response." + name);
			return Game.bungle("command.response." + name);
		}
		
	}
	
	private static Func<Player, CommandSender> playerSender = p -> new CommandSender() {
		
		@Override
		public void sendMessage(String message) {
			p.sendMessage(message);
		}
		
		@Override
		public boolean hasPermissions(String type) {
			return Admins.has(p, type);
		}
		
	};

	private static Prov<CommandSender> serverSender = () -> new CommandSender() {
		
		@Override
		public void sendMessage(String message) {
			Log.info(message);
		}
		
		@Override
		public boolean hasPermissions(String type) {
			return true;
		}
		
	};

	private static Func<MessageData, CommandSender> botSender = chat -> new CommandSender() {
		
		@Override
		public void sendMessage(String message) {
			chat.chat.message(message);
		}
		
		@Override
		public boolean hasPermissions(String type) {
			return chat.hasPermissions(type);
		}
		
	};
	
	public static void playerCommand(String text, String parms, String desc, CommandRunner<Player> run) {
		anyAcsessCommands.add(text);
		playerCommands.add(new PlayerCommand(text, parms, desc, run));
	}

	public static void playerCommand(String text, String desc, CommandRunner<Player> run) {
		anyAcsessCommands.add(text);
		playerCommands.add(new PlayerCommand(text, "", desc, run));
	}

	public static void adminCommand(String text, String parms, String desc, CommandRunner<Player> run) {
		playerCommands.add(new PlayerCommand(text, parms, desc, run).admin(true));
	}

	public static void adminCommand(String text, String desc, CommandRunner<Player> run) {
		playerCommands.add(new PlayerCommand(text, "", desc, run).admin(true));
	}
	
	public static void serverCommand(String text, String desc, Cons4<String[], CommandSender, Object, ReceiverType> run) {
		playerCommands.add(new PlayerCommand(text, "", desc, (arg, player) -> run.get(arg, playerSender.get(player), player, ReceiverType.player)).admin(true));
		serverCommands.add(new BaseCommand(text, "", desc, (arg) -> run.get(arg, serverSender.get(), null, ReceiverType.server)));
		botCommands.add(new BotCommand(text, "", desc, (arg, chat) -> run.get(arg, botSender.get(chat), chat, ReceiverType.bot)));
	}

	public static void serverCommand(String text, String parms, String desc, Cons4<String[], CommandSender, Object, ReceiverType> run) {
		playerCommands.add(new PlayerCommand(text, parms, desc, (arg, player) -> run.get(arg, playerSender.get(player), player, ReceiverType.player)).admin(true));
		serverCommands.add(new BaseCommand(text, parms, desc, (arg) -> run.get(arg, serverSender.get(), null, ReceiverType.server)));
		botCommands.add(new BotCommand(text, parms, desc, (arg, chat) -> run.get(arg, botSender.get(chat), chat, ReceiverType.bot)));
	}

	public static void playerCommand(CommandHandler<Player> run) {
		commandCompleters.put(run.text, run);
		anyAcsessCommands.add(run.text);
		playerCommands.add(new PlayerCommand(run.text, run.parms, run.desc, (args, player) -> run.command(args, playerSender.get(player), player, ReceiverType.player)));
	}
	
	public static void anyCommand(CommandHandler<Object> run) {
		commandCompleters.put(run.text, run);
		anyAcsessCommands.add(run.text);
		playerCommands.add(new PlayerCommand(run.text, run.parms, run.desc, (arg, player) -> run.command(arg, playerSender.get(player), player, ReceiverType.player)));
		serverCommands.add(new BaseCommand(run.text, run.parms, run.desc, (arg) -> run.command(arg, serverSender.get(), server, ReceiverType.server)));
		botCommands.add(new BotCommand(run.text, run.parms, run.desc, (arg, chat) -> run.command(arg, botSender.get(chat), chat, ReceiverType.bot)));
	}

	public static void adminCommand(CommandHandler<Player> run) {
		commandCompleters.put(run.text, run);
		playerCommands.add(new PlayerCommand(run).admin(true));
	}
	
	public static void serverCommand(CommandHandler<Object> run) {
		commandCompleters.put(run.text, run);
		playerCommands.add(new PlayerCommand(run.text, run.parms, run.desc, (arg, player) -> run.command(arg, playerSender.get(player), player, ReceiverType.player)).admin(true));
		serverCommands.add(new BaseCommand(run.text, run.parms, run.desc, (arg) -> run.command(arg, serverSender.get(), server, ReceiverType.server)));
		botCommands.add(new BotCommand(run.text, run.parms, run.desc, (arg, chat) -> run.command(arg, botSender.get(chat), chat, ReceiverType.bot)));
	}
	
	public static void serverCommand(String text, String parms, String desc, CommandHandler<Object> run) {
		commandCompleters.put(text, run);
		playerCommands.add(new PlayerCommand(text, parms, desc, (arg, player) -> run.command(arg, playerSender.get(player), player, ReceiverType.player)).admin(true));
		serverCommands.add(new BaseCommand(text, parms, desc, (arg) -> run.command(arg, serverSender.get(), server, ReceiverType.server)));
		botCommands.add(new BotCommand(text, parms, desc, (arg, chat) -> run.command(arg, botSender.get(chat), chat, ReceiverType.bot)));
	}

	public static void botCommand(String text, String desc, Cons2<String[], MessageData> run) {
		botCommands.add(new BotCommand(text, "", desc, (arg, chat) -> run.get(arg, chat)));
	}

	public static void botCommand(String text, String parms, String desc, Cons2<String[], MessageData> run) {
		botCommands.add(new BotCommand(text, parms, desc, (arg, chat) -> run.get(arg, chat)));
	}
	
	public static interface CommandSender {
		
		void sendMessage(String message);
		boolean hasPermissions(String type);
		default boolean hasPermissions(Permissions permission) {
			return hasPermissions(permission.name);
		}
		
	}
	
	public static class BotCommand {

		private boolean registered;
		public final String text, parms, desc;
		private CommandRunner<MessageData> run;

		public BotCommand(String text, String parms, String desc, CommandRunner<MessageData> run) {
			this.text = text;
			this.parms = parms;
			this.desc = desc;
			this.run = run;
		}
		

		public CommandRunner<MessageData> run() {
			return (args, sender) -> {
				if(!sender.hasPermissions(text)) {
					sender.noAccess(text);
					return;
				}
				run.accept(args, sender);
			};
		}

//		private String build(String[] args) {
//			StringBuilder command = new StringBuilder("&#47;");
//			command.append(text);
//			for (int i = 0; i < args.length; i++) {
//				command.append(' ');
//				command.append(args[i] == null ? "null" : args[i]);
//			}
//			return command.toString();
//		}
	}

	static class BaseCommand {

		private final String text, parms, desc;
		private boolean registered;
		Cons<String[]> run;
		
		public BaseCommand(String text, String parms, String desc, Cons<String[]> run) {
			this.text = text;
			this.parms = parms;
			this.desc = desc;
			this.run = run;
		}

		public Cons<String[]> run() {
			return run;
		}
		
	}
	
	public static class PlayerCommand {
		
		public final String text, parms, desc;
		public boolean admin = false;
		private CommandRunner<Player> run;
		private boolean registered;
		
		private @Nullable CommandHandler<Player> handler = null;

		public PlayerCommand(CommandHandler<Player> handler) {
			this(handler.text, handler.parms, handler.desc, 
					(args, player) -> handler.command(args, playerSender.get(player), player, ReceiverType.player)
					);
			this.handler = handler;
		}
		
		public PlayerCommand(String text, String parms, String desc, CommandRunner<Player> run) {
			this.text = text;
			this.parms = parms;
			this.desc = desc;
			this.run = run;
		}

		public PlayerCommand admin(boolean admin) {
			this.admin = admin;
			return this;
		}
		
		public boolean check(Player player) {
			if(player.admin()) return true;
			return Roles.has(player, text);
		}
		
		public CommandRunner<Player> run() {
			return (args, player) -> {
				if(!check(player)) {
					player.sendMessage("[scarlet]У вас нет прав на использование этой команды.");
					return;
				}
				if(admin) {
					Bots.notify(NotifyTag.adminCommand, 
							player.admin() ? null : Strings.format("#helper <b><u>@</u></b>: <code>@</code>", TelegramBot.strip(player.name), buildHtml(args)),
							Strings.format("@ <b><u>@</u></b>: <code>@</code>", player.admin() ? "#admin" : "#helper", TelegramBot.strip(player.name), buildHtml(args))
					);
					Logs.event(new AdminCommandLogEvent(player, build(args)));
				} else {
					Bots.notify(NotifyTag.playerCommand, "<b><u>" + TelegramBot.strip(player.plainName()) + "</u></b>: <code>" + buildHtml(args) + "</code>");
					Logs.event(new PlayerCommandLogEvent(player, build(args)));
				}
				run.accept(args, player);
			};
		}

		public boolean hasHandler() {
			return handler != null;
		}
		
		public @Nullable CommandHandler<Player> handler(CommandSender sender) {
			if(!admin) return handler;
			if(sender.hasPermissions(text)) return handler;
			return null;
		}

		public @Nullable CommandHandler<Player> handlerAny(Object any) {
			if(!admin) return handler;
			if(Admins.has(any, text)) return handler;
			return null;
		}
		

		private String build(String[] args) {
			StringBuilder command = new StringBuilder("");
			command.append(text);
			for (int i = 0; i < args.length; i++) {
				command.append(' ');
				command.append(args[i] == null ? "null" : args[i]);
			}
			return command.toString();
		}
		
		private String buildHtml(String[] args) {
			StringBuilder command = new StringBuilder("&#47;");
			command.append(text);
			for (int i = 0; i < args.length; i++) {
				command.append(' ');
				command.append(args[i] == null ? "null" : args[i]);
			}
			return command.toString();
		}
	}
	
//	int commandVotekick

	public static void flushClientCommands() {
//		handler.removeCommand("a");
//		handler.removeCommand("help");
//		handler.removeCommand("votekick");
//		handler.removeCommand("vote");
//		handler.getCommandList().forEach(command -> {
//			if(command.text.equals("votekick")) {
//				command.description
//			}
//		});
		var handler = AgzamPlugin.clientHandler;
		if(handler == null) {
			Log.warn("client handler is null");
			return;
		}
		
		playerCommands.each(c -> {
			if(c.registered) return;
			handler.removeCommand(c.text);
			handler.register(c.text, c.parms, c.desc, c.run());
			c.registered = true;
		});

//		registerPlayersCommands(handler);
//		registerAdminCommands(handler);
	}


	public static PlayerCommand removeClientCommand(String text) {
		PlayerCommand cmd = playerCommands.find(c -> c.text.equals(text));
		if(cmd == null) throw new ArcRuntimeException("Command not found");
		playerCommands.remove(cmd);
		if(cmd.registered) AgzamPlugin.clientHandler.removeCommand(text);
		cmd.registered = false;
		return cmd;
	}

	public static BaseCommand removeServerCommand(String text) {
		BaseCommand cmd = serverCommands.find(c -> c.text.equals(text));
		if(cmd == null) throw new ArcRuntimeException("Command not found");
		serverCommands.remove(cmd);
		if(cmd.registered) AgzamPlugin.serverHandler.removeCommand(text);
		cmd.registered = false;
		return cmd;
	}

	public static BotCommand removeBotCommand(String text) {
		BotCommand cmd = botCommands.find(c -> c.text.equals(text));
		if(cmd == null) throw new ArcRuntimeException("Command not found");
		botCommands.remove(cmd);
		if(cmd.registered) AgzamPlugin.serverHandler.removeCommand(text);
		cmd.registered = false;
		return cmd;
	}
	
	public static void flushServerCommands() {
		var handler = AgzamPlugin.serverHandler;
		if(handler == null) {
			Log.warn("server handler is null");
			return;
		}
		serverCommands.each(c -> {
			if(c.registered) return;
			handler.removeCommand(c.text);
			handler.register(c.text, c.parms, c.desc, c.run());
			c.registered = true;
		});
	}

	public static void flushBotCommands() {
		var handler = Bots.handler;
		if(handler == null) {
			Log.warn("bot handler is null");
			return;
		}
		botCommands.each(c -> {
			if(c.registered) return;
			handler.removeCommand(c.text);
			handler.register(c.text, c.parms, c.desc, c.run());
			c.registered = true;
		});
	}


	public static void registerAdminCommands() {
		AdminCommandsRegistrar.register();
	}
	
	static String stopcode = generateStopCode();
	
	private static String generateStopCode() {
		char[] code = new char[10];
		for (int i = 0; i < code.length; i++) {
			code[i] = (char) ('0' + Mathf.random(9));
		}
		stopcode = new String(code);
		return stopcode;
	}

	public static void registerBotCommands() {
		BotCommandsRegistrar.register();
	}

	public static void registerPlayersCommands() {
		PlayerCommandsRegistrar.register();
	}

	public static boolean require(boolean b, Player player, String string) {
		if(b) player.sendMessage(string);
		return b;
	}

	public static boolean require(boolean b, CommandSender receiver, String string) {
		if(b) receiver.sendMessage(string);
		return b;
	}

//	public static void clearDoors() {
//		doorsCoordinates.clear();
//	}

	public static void cleanUpKicks() {
		Vars.netServer.admins.kickedIPs.copy().each((key,time) -> {
			if(Time.millis() < time) return;
			Vars.netServer.admins.kickedIPs.remove(key);
		});
	}

	public static void flushCommands() {
    	CommandsManager.flushBotCommands();
    	CommandsManager.flushServerCommands();
    	CommandsManager.flushClientCommands();		
	}

	public static Seq<PlayerCommand> playerCommands() {
		return playerCommands;
	}
	
	public static Seq<BotCommand> botCommands() {
		return botCommands;
	}
}
