package agzam4;

import arc.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.mod.Mods.LoadedMod;
import mindustry.mod.Plugin;

import agzam4.achievements.*;
import agzam4.admins.Admins;
import agzam4.antigrif.Antigriefs;
import agzam4.api.ApiServer;
import agzam4.arts.Arts;
import agzam4.bans.Bans;
import agzam4.bot.Bots;
import agzam4.bot.Bots.NotifyTag;
import agzam4.bot.TelegramBot;
import agzam4.database.Databases;
import agzam4.events.ServerEventsManager;
import agzam4.geo.GeoIp;
import agzam4.logs.LogEvents.GameBeginLogEvent;
import agzam4.logs.LogEvents.GameOverLogEvent;
import agzam4.logs.Logs;
import agzam4.managers.Players;
import agzam4.maps.MapsManager;
import agzam4.maps.MapsUi;
import agzam4.mcp.Mcp;
import agzam4.moderation.Captcha;
import agzam4.moderation.JoinHandler;
import agzam4.moderation.Kicks;
import agzam4.net.NetMenu;
import agzam4.server.MemoryGuard;
import agzam4.server.Server;
import agzam4.utils.Log;
import agzam4.votes.SkipmapVoteSession;
import agzam4gen.config.Configs;

import static mindustry.Vars.*;

import java.util.concurrent.TimeUnit;

public class AgzamPlugin extends Plugin {

	public static LoadedMod plugin; 
	
	public static AchievementsManager achievementsManager;

	public static CommandHandler serverHandler;
	public static CommandHandler clientHandler;
    
    @Override
    public void init() {
    	plugin = Vars.mods.getMod("agzam4plugin");
    	long start = Time.nanos();
    	Log.init();
    	
    	Log.info("[magenta][INIT] Loading configs...");
    	Configs.load();
    	JoinHandler.handle();
    	
    	try {
    		Log.info("[magenta][INIT] Databases...");
    		Databases.init();
    		Log.info("[magenta][INIT] Geoip...");
    		GeoIp.init();
    		Log.info("[magenta][INIT] Logs...");
    		Logs.init();
    		Log.info("[magenta][INIT] Api...");
    		ApiServer.init();
    		Log.info("[magenta][INIT] Server & game...");
    		Server.init();
    		MemoryGuard.init();
    		Game.init();
    		try {
    			Log.info("[magenta][INIT] Telegram...");
    			TelegramBot.init();
    		} catch (Throwable e) {
    			Log.err(e);
    		}
    		Log.info("[magenta][INIT] Admins...");
    		Admins.init();
    		PlayersData.init();
    		AchievementsManager.init();
    		NetMenu.init();

    		achievementsManager = new AchievementsManager();

    		Players.init();

    		Log.info("[magenta][INIT] Commands...");
    		CommandsManager.init();

    		Log.reset();

    		ServerEventsManager.init();

    		CommandsManager.flushCommands();

    		Log.info("[magenta][INIT] Kicks...");
    		Kicks.init();
    		Captcha.init();
    		Bans.init();
    		Antigriefs.init();

    		Log.info("[magenta][INIT] Maps...");
    		MapsManager.init();
    		MapsUi.init();
    		Log.info("[magenta][INIT] Arts...");
    		Arts.init();

    		try {
        		Log.info("[magenta][INIT] MCP...");
    			Mcp.init();
    		} catch (Throwable e2) {
    			Log.err(e2);
    		}

    		Log.info("[magenta][INIT] Listeners...");
    		Events.run(Trigger.update, () -> {
    			ServerEventsManager.update();
    			Arts.update();
    		});

    		Events.on(ServerLoadEvent.class, e -> {
    			Images.init();
    			Core.app.post(MemoryGuard::tryAutoRecover);
    		});

    		Events.on(GameOverEvent.class, e -> {
    			StringBuilder result = new StringBuilder(state.map.name());
    			result.append("\nСчёт: [lightgray]");
    			result.append(state.wave);
    			result.append('/');
    			result.append(state.map.getHighScore());
    			if(state.wave > state.map.getHighScore()) {
    				result.append("[gold] (Новый рекорд!)");
    				state.map.setHighScore(state.wave);
    			}
    			Call.sendMessage(result.toString());
    			SkipmapVoteSession.stop();
    			Bots.notify(NotifyTag.round, "<b>Game over</b>: " + state.wave + "/" + state.map.getHighScore());
    			Logs.event(new GameOverLogEvent(state.map.name(), state.wave, state.map.getHighScore()));
    		});

    		Events.on(WorldLoadBeginEvent.class, e -> {
    			Vars.state.rules.deconstructRefundMultiplier = .51f;
    		});

    		Events.on(WorldLoadEndEvent.class, e -> {
    			SkipmapVoteSession.stop();
    			ServerEventsManager.worldLoadEnd(e);
    			Timer.schedule(() -> {
    				Bots.notify(NotifyTag.round, Strings.format("<b>Next map is:</b> <code>@</code>", TelegramBot.strip(state.map.plainName())));
    				Logs.event(new GameBeginLogEvent(state.map.name()));
    			}, 1f);
    		});
    	} catch (Throwable e) {
    		Log.err(e);
    		Threads.sleep(10_000);
    		Core.app.exit();
    	}
    	
        Log.info("Plugin loaded in [lime]@ ms[]", TimeUnit.NANOSECONDS.toMillis(Time.nanos() - start));
    }
    
	@Override
    public void registerServerCommands(CommandHandler handler) {
		serverHandler = handler;
    	CommandsManager.flushServerCommands();
    }
    
    @Override
    public void registerClientCommands(CommandHandler handler) {
    	clientHandler = handler;
    	CommandsManager.flushClientCommands();
    }

	public static String name() {
		return plugin.name;
	}

	public static String version() {
		return plugin.meta.version;
	}
}
