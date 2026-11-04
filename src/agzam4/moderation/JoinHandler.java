package agzam4.moderation;

import static arc.util.Log.err;
import static arc.util.Log.info;
import static mindustry.Vars.headless;
import static mindustry.Vars.mods;
import static mindustry.Vars.net;
import static mindustry.Vars.netServer;
import static mindustry.Vars.platform;
import static mindustry.Vars.steam;

import java.util.Arrays;
import java.util.concurrent.CopyOnWriteArrayList;

import agzam4.admins.Admins;
import agzam4.bans.Bans;
import agzam4.commands.Permissions;
import agzam4.managers.Players;
import arc.Core;
import arc.Events;
import arc.net.Connection;
import arc.net.DcReason;
import arc.net.NetListener;
import arc.net.Server;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Reflect;
import arc.util.Strings;
import arc.util.Time;
import arc.util.io.ReusableByteOutStream;
import arc.util.io.Writes;
import mindustry.Vars;
import mindustry.core.Version;
import mindustry.game.EventType.ConnectPacketEvent;
import mindustry.game.EventType.PlayerConnect;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.net.SteamAdmin;
import mindustry.net.Administration.Config;
import mindustry.net.Administration.PlayerInfo;
import mindustry.net.ArcNetProvider.ArcConnection;
import mindustry.net.ArcNetProvider;
import mindustry.net.Packet;
import mindustry.net.Packets.Connect;
import mindustry.net.Packets.ConnectPacket;
import mindustry.net.Packets.Disconnect;
import mindustry.net.Packets.KickReason;

public class JoinHandler {

	
	public static void handle() {
		
		var admins = Vars.netServer.admins;
	    ReusableByteOutStream writeBuffer =  Reflect.get(Vars.netServer, "writeBuffer");
	    Writes outputBuffer = Reflect.get(Vars.netServer, "outputBuffer");
		
		net.handleServer(ConnectPacket.class, (con, packet) -> {
//			Log.info("=== Begin of Screen 1 ===");
//			Log.info("name: @", packet.name);
			
			if(con.kicked) return;

			if(con.address.startsWith("steam:")){
				packet.uuid = con.address.substring("steam:".length());
			}

			Events.fire(new ConnectPacketEvent(con, packet));

			con.connectTime = Time.millis();

			String uuid = packet.uuid;

			if(admins.isIPBanned(con.address) || admins.isSubnetBanned(con.address) || con.kicked || !con.isConnected()) return;

			if(admins.checkUuidChanges(con.address, packet.uuid)){
				Log.info("Banning IP @ due to more than @ ID changes in @ hour(s).", con.address, Config.uuidChangeLimit.num(), Config.uuidChangeTimePeriod.num());
				con.kick(KickReason.banned);
				return;
			}

			if(con.hasBegunConnecting){
				con.kick(KickReason.idInUse);
				return;
			}

			PlayerInfo info = admins.getInfo(uuid);

			con.hasBegunConnecting = true;
			con.mobile = packet.mobile;

			if(packet.uuid == null || packet.usid == null){
				con.kick(KickReason.idInUse);
				return;
			}

			//there's no reason to tell users that their name is inappropriate, as they may try to bypass it
			if(admins.isIDBanned(uuid) || admins.isNameBanned(packet.name)){
				con.kick(KickReason.banned);
				return;
			}

			if(Time.millis() < admins.getKickTime(uuid, con.address)){
				con.kick(KickReason.recentKick);
				return;
			}

//			Log.info("Groups.player.size(): @", Groups.player.size());
			var maxPlayers = admins.getPlayerLimit()-1;
			if(maxPlayers > 0 && Groups.player.size() >= maxPlayers && !netServer.admins.isAdmin(uuid, packet.usid)){
				if(Bans.isBot(con.address)) {
					con.kick(KickReason.playerLimit);
					return;
				}
				Groups.player.each(p -> {
					if(Bans.isBot(p.ip())) {
						p.kick(KickReason.playerLimit);
					}
				});
				boolean force = Admins.has(admins.getInfo(uuid), Permissions.forceJoin);
				if(force) {
					// kick non-admins
					if(Groups.player.size() >= maxPlayers){
						var players = Groups.player.copy().select(p -> !Admins.has(p, Permissions.forceJoin)).sort(p -> Players.mapPlaytime(p));
						for (int i = 0; i < maxPlayers-Groups.player.size()+1; i++) {
							var p = players.first();
							if(p == null) continue;
							p.kick(KickReason.playerLimit);
						}
					}
					// kick a
					if(Groups.player.size() >= maxPlayers){
						var players = Groups.player.copy().sort(p -> Players.mapPlaytime(p));
						for (int i = 0; i < maxPlayers-Groups.player.size()+1; i++) {
							var p = players.first();
							if(p == null) continue;
							p.kick(KickReason.playerLimit);
						}
					}
				}
				if(Groups.player.size() >= maxPlayers){
					if(!force) {
						con.kick(KickReason.playerLimit);
						return;
					}
				}
			}

			Seq<String> extraMods = packet.mods.copy();
			Seq<String> missingMods = mods.getIncompatibility(extraMods);

			if(!extraMods.isEmpty() || !missingMods.isEmpty()){
				//can't easily be localized since kick reasons can't have formatted text with them
				StringBuilder result = new StringBuilder("[accent]Несовместимые моды![]\n\n");
				if(!missingMods.isEmpty()){
					result.append("Missing:[lightgray]\n").append("> ").append(missingMods.toString("\n> "));
					result.append("[]\n");
				}

				if(!extraMods.isEmpty()){
					result.append("Ненужные моды:[lightgray]\n").append("> ").append(extraMods.toString("\n> "));
				}
				con.kick(result.toString(), 0);
				return;
			}

			if(!admins.isWhitelisted(packet.uuid, packet.usid)){
				info.adminUsid = packet.usid;
				info.lastName = packet.name;
				info.id = packet.uuid;
				admins.save();
				Call.infoMessage(con, "You are not whitelisted here.");
				info("&lcDo &lywhitelist add @&lc to whitelist the player &lb'@'", packet.uuid, packet.name);
				con.kick(KickReason.whitelist);
				return;
			}

			if(packet.versionType == null || ((packet.version == -1 || !packet.versionType.equals(Version.type)) && Version.build != -1 && !admins.allowsCustomClients())){
				con.kick(!Version.type.equals(packet.versionType) ? KickReason.typeMismatch : KickReason.customClient);
				return;
			}

			boolean preventDuplicates = headless && netServer.admins.isStrict();

			if(preventDuplicates){
				if(Groups.player.contains(p -> Strings.stripColors(p.name).trim().equalsIgnoreCase(Strings.stripColors(packet.name).trim()))){
					con.kick(KickReason.nameInUse);
					return;
				}

				if(Groups.player.contains(player -> player.uuid().equals(packet.uuid) || player.usid().equals(packet.usid))){
					con.uuid = packet.uuid;
					con.kick(KickReason.idInUse);
					return;
				}

				for(var otherCon : net.getConnections()){
					if(otherCon != con && uuid.equals(otherCon.uuid)){
						con.uuid = packet.uuid;
						con.kick(KickReason.idInUse);
						return;
					}
				}
			}

			packet.name = Vars.netServer.fixName(packet.name);

			if(packet.name.trim().length() <= 0){
				con.kick(KickReason.nameEmpty);
				return;
			}

			if(packet.locale == null){
				packet.locale = "en";
			}

			String ip = con.address;

			admins.updatePlayerJoined(uuid, ip, packet.name);

			if(packet.version != Version.build && Version.build != -1 && packet.version != -1){
				con.kick(packet.version > Version.build ? KickReason.serverOutdated : KickReason.clientOutdated);
				return;
			}

			if(packet.version == -1){
				con.modclient = true;
			}

			Player player = Player.create();
			player.admin = admins.isAdmin(uuid, packet.usid) || (steam && SteamAdmin.isAdmin(con.address));
			player.con = con;
			player.con.usid = packet.usid;
			player.con.uuid = uuid;
			player.con.mobile = packet.mobile;
			player.name = packet.name;
			player.locale = packet.locale;
			player.color.set(packet.color).a(1f);

			//save admin ID but don't overwrite it
			if(!player.admin && !info.admin){
				info.adminUsid = packet.usid;
			}

			try{
				writeBuffer.reset();
				player.write(outputBuffer);
			}catch(Throwable t){
				con.kick(KickReason.nameEmpty);
				err(t);
				return;
			}

			con.player = player;

			//playing in pvp mode automatically assigns players to teams
			player.team(Vars.netServer.assignTeam(player));

			Vars.netServer.sendWorldAndAssets(player);

			platform.updateRPC();
			Events.fire(new PlayerConnect(player));
//			Log.info("=== End of Screen 1 ===");
		});
		
//		ArcNetProvider provider = Reflect.get(Vars.net, "provider");
//	    final Server server = Reflect.get(provider, "server");
//	    NetListener[] listeners = Reflect.get(server, "listeners");
//		Log.info("@: @", listeners.length, Arrays.toString(listeners));
//		
//		server.removeListener(listeners[0]);
//		server.addListener(new NetListener(){
//
//			@Override
//			public void connected(Connection connection){
//				Log.info("=== Begin of Screen 2 ===");
//				listeners[0].connected(connection);
//				Log.info("=== End of Screen 2 ===");
//			}
//
//			@Override
//			public void disconnected(Connection connection, DcReason reason){
//				listeners[0].disconnected(connection, reason);
//			}
//
//			@Override
//			public void received(Connection connection, Object object){
//				listeners[0].received(connection, object);
//			}
//		});
	}
	
}
