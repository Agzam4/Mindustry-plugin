package agzam4.api.endpoints;

import agzam4.CommandsManager;
import agzam4.Game;
import agzam4.roles.Roles;
import agzam4.admins.Admins;
import agzam4.api.auth.SensitiveData;
import agzam4.bans.Bans;
import agzam4.commands.Permissions;
import agzam4.geo.GeoInfo;
import agzam4.geo.GeoIp;
import agzam4.managers.Players;
import agzam4.managers.Players.PlayerSearchResult;
import agzam4.maps.MapsManager;
import agzam4gen.api.dependencies.*;
import agzam4proc.apt.api.ApiAnnotations.*;
import agzam4proc.apt.api.lib.ApiResponse;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.net.Administration.PlayerInfo;

@Router("/info")
public class ApiInfo {

    @Type
    public static class ResolvedPlayerStats {

    	public String uuid;
    	public String name;
		public long playtime;
		public boolean admin;
		public boolean mapMaker;
		public String[] permissions;
    	
    	public ResolvedPlayerStats(PlayerInfo info) {
    		this.uuid = info.id;
    		this.name = info.lastName;
    		this.playtime = Players.gamePlaytime(info.id);
    		this.admin = info.admin;
    		this.mapMaker = MapsManager.maker(info.id) != null;
    		this.permissions = resolvePermissions(info);
		}

		private static String[] resolvePermissions(PlayerInfo info) {
			if (info.admin) return new String[0];
			ObjectSet<String> candidates = new ObjectSet<>();
			for (Permissions p : Permissions.values()) candidates.add(p.name);
			for (var cmd : CommandsManager.playerCommands()) candidates.add(cmd.text);
			candidates.addAll("helper", "banslist", "unban", "js");
			var user = Roles.user(info);
			if (user != null && user.permissions != null) {
				for (String p : user.permissions.allow()) candidates.add(p);
			}
			for (var role : Roles.roles) {
				if (role.permissions != null) {
					for (String p : role.permissions.allow()) candidates.add(p);
				}
			}
			Seq<String> granted = new Seq<>();
			for (String perm : candidates) {
				if (Admins.has(info, perm)) granted.add(perm);
			}
			return granted.toArray(String.class);
		}

    }
	
    
    @Type
    public static class ResolvedPlayerInfo {

    	public String uuid;
    	public String name;
    	public boolean botlisted;
    	
    	public ResolvedPlayerInfo(String uuid, String name) {
    		this.uuid = uuid;
    		this.name = name;
    		var info = Vars.netServer.admins.playerInfo.get(uuid);
    		botlisted = info != null && Bans.isBot(info.lastIP);
		}
    	
    }

    @Type
    public static class PlayerTrace {

    	public String uuid;
    	
    	// Logs
    	public String name;
    	public String[] names;
    	public @Nullable String ip;
    	public @Nullable String[] ips;

    	// Stats
        public int timesKicked;
        public int timesJoined;
		public long playtime;
        
        public boolean admin, helper;
        public @Nullable String[] permissions;
        
        // Bans
        public long lastKicked;
        public boolean permaban, dosBlacklist, botlisted;
        
        public boolean geoBot;
        public @Nullable String geoRule;
        public @Nullable String geoAction;
        public @Nullable GeoInfo geo;
        public @Nullable GeoInfo[] ipsGeo;
        
        public long escalation;
        public int escalationLevel;

    	public PlayerTrace() {}

    }

	@Post
	public static ResolvedPlayerInfo[] resolvePlayer(@Auth PlayerInfo info, @BodyParm int[] ids) throws ApiResponse {
		boolean allowSensitiveData = Admins.has(info, Permissions.sensitiveData);
		ResolvedPlayerInfo[] result = new ResolvedPlayerInfo[ids.length];
		for (int i = 0; i < result.length; i++) {
			String uuid = SensitiveData.resolve(ids[i]);
			if(uuid == null) continue;
			result[i] = new ResolvedPlayerInfo(allowSensitiveData ? uuid : "", Game.nameByUuid(uuid));
		}
		return result;
	}

	@Post
	public static PlayerTrace playerTrace(@Auth PlayerInfo info, @BodyParm int id) throws ApiResponse {
		if(!Admins.has(info, Permissions.logs)) throw ApiResponse.forbidden;
		
		boolean allowSensitiveData = Admins.has(info, Permissions.sensitiveData);
		boolean allowTraceAdmins = Admins.has(info, Permissions.traceAdmins);
		
		String uuid = SensitiveData.resolve(id);
		PlayerInfo target = Vars.netServer.admins.getInfo(uuid);
		if(target == null) return null;
		if(uuid == null) return null;
		PlayerTrace trace = new PlayerTrace();
		var user = Roles.user(uuid);
		
		trace.name = target.lastName;
		trace.admin = target.admin;
		trace.helper = user != null;

		if((!trace.admin && !trace.helper) || allowTraceAdmins) {
			if(allowSensitiveData) {
				trace.uuid = uuid;
				trace.ip = target.lastIP;
				trace.ips = target.ips.toArray(String.class);
				trace.geo = GeoIp.lookup(target.lastIP);
				trace.ipsGeo = GeoIp.lookupAll(trace.ips);
				var matched = GeoIp.matchRule(trace.geo);
				if (matched != null) {
					trace.geoRule = matched.name != null && !matched.name.isEmpty() ? matched.name : "(unnamed rule)";
					trace.geoAction = matched.action != null ? matched.action.name() : "botlist";
					trace.geoBot = matched.action == agzam4.geo.GeoAction.botlist;
				} else {
					trace.geoRule = null;
					trace.geoAction = null;
					trace.geoBot = false;
				}
				trace.permissions = (user != null && user.permissions != null) ? user.permissions.toArray() : new String[0];
			}
			
			trace.timesJoined = target.timesJoined;
			trace.timesKicked = target.timesKicked;
			
			trace.names = target.names.toArray(String.class);
			trace.playtime = Players.gamePlaytime(uuid);
			
			trace.lastKicked = target.lastKicked;
			trace.permaban = target.banned;
			trace.botlisted = Bans.bots.has(target.lastIP);
			
			for (int i = 0; i < target.ips.size; i++) {
				String ip = target.ips.get(i);
				if(!trace.dosBlacklist) trace.dosBlacklist = Vars.netServer.admins.dosBlacklist.contains(ip);
				trace.lastKicked = Math.max(trace.lastKicked, Vars.netServer.admins.kickedIPs.get(ip, 0L));
			}
			
			// TODO: into one request to database
			trace.escalation = Bans.escalation(target.id, target.lastIP);
			trace.escalationLevel = Bans.escalationLevel(target.id, target.lastIP);
		}
		
		return trace;
	}
	
	
	@Post
	public static ResolvedPlayerStats me(@Auth PlayerInfo info) throws ApiResponse {
		return new ResolvedPlayerStats(info);
	}

    public static class SearchResultPlayer {

        public PlayerInfo player;
        public int score;

        public SearchResultPlayer(PlayerInfo player, int score) {
            this.player = player;
            this.score = score;
        }
    }
	
	@Post
	public static PlayerSearchResult[] search(@Auth PlayerInfo info2, @BodyParm String query, @BodyParm int limit) throws ApiResponse {
		if(!Admins.has(info2, Permissions.logs)) throw ApiResponse.forbidden;
		if(limit > 100) throw new ApiResponse("limit must be <= 100").forbidden();
		return Players.search(query, limit);
	}

}



