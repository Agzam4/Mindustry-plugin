package agzam4.api.endpoints;

import agzam4.admins.Admins;
import agzam4.api.auth.SensitiveData;
import agzam4.bans.Bans;
import agzam4.commands.Permissions;
import agzam4.database.Databases;
import agzam4.geo.GeoAction;
import agzam4.geo.GeoInfo;
import agzam4.geo.GeoIp;
import agzam4.geo.GeoRule;
import agzam4.managers.Players;
import agzam4gen.api.dependencies.Auth;
import agzam4gen.api.dependencies.BodyParm;
import agzam4proc.apt.api.ApiAnnotations.Post;
import agzam4proc.apt.api.ApiAnnotations.Router;
import agzam4proc.apt.api.ApiAnnotations.Type;
import agzam4proc.apt.api.lib.ApiResponse;
import arc.Core;
import arc.struct.IntIntMap;
import arc.struct.IntSeq;
import arc.struct.IntSet;
import arc.struct.ObjectIntMap;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.net.Administration.PlayerInfo;

@Router("/bans")
public class ApiBans {

	@Type
	public static class IpListInfo {
		
		public String name;
		public long size;
		
	}
	
    @Post
    public static IpListInfo[] groups(@Auth PlayerInfo player) throws ApiResponse {
    	if(!Admins.has(player, "banslist")) throw ApiResponse.forbidden;
    	return new IpListInfo[] {
    			new IpListInfo() {{
    					name = "bots";
    					size = Bans.bots.list.size();
    			}}
    	};
    }

    @Post
    public static long add(@Auth PlayerInfo player, @BodyParm String group, @BodyParm String cidr) throws ApiResponse {
    	if(!Admins.has(player, "banslist")) throw ApiResponse.forbidden;
    	try {
        	Bans.bots.list.addSubnet(cidr);
        	return Bans.bots.list.size();
		} catch (Exception e) {
			 throw new ApiResponse(e.getMessage()).serverError();
		}
    }

    @Post
    public static long remove(@Auth PlayerInfo player, @BodyParm String group, @BodyParm String cidr) throws ApiResponse {
    	if(!Admins.has(player, "banslist")) throw ApiResponse.forbidden;
    	try {
    		Bans.bots.removeSubnet(cidr);
    		return Bans.bots.list.size();
		} catch (Exception e) {
			 throw new ApiResponse(e.getMessage()).serverError();
		}
    }

    @Post
    public static boolean test(@Auth PlayerInfo player, @BodyParm String group, @BodyParm String ip) throws ApiResponse {
    	if(!Admins.has(player, "banslist")) throw ApiResponse.forbidden;
    	try {
        	return Bans.bots.has(ip);
		} catch (Exception e) {
			 throw new ApiResponse(e.getMessage()).serverError();
		}
    }
    

    @Post
    public static String get(@Auth PlayerInfo player, @BodyParm String group, @BodyParm String cidr) throws ApiResponse {
    	if(!Admins.has(player, "banslist")) throw ApiResponse.forbidden;
    	return Bans.bots.list.file.readString();
    }



    @Post
    public static boolean unban(@Auth PlayerInfo player, @BodyParm int id) throws ApiResponse {
    	if(!Admins.has(player, "unban")) throw ApiResponse.forbidden;
    	String uuid = SensitiveData.resolve(id);
    	if(uuid == null) throw ApiResponse.notFound;
    	var info = Vars.netServer.admins.playerInfo.get(uuid);
    	if(info == null) throw ApiResponse.notFound;
    	if (Core.app != null) {
    		Core.app.post(() -> Bans.unbanInfo(info));
    	} else {
    		Bans.unbanInfo(info);
    	}
		return true;
    }

	@Type
	public static class AsnMeta {
		public int asn;
		public String asnOrganization;
		public String countryCode;
		public String geoRule;
		public String geoAction;
	}

	@Type
	public static class IpMeta {
		public String ip;
		public int asn;
		public boolean botlisted;
		public String geoRule;
		public String geoAction;
	}

	@Type
	public static class BansAnalytics {
		public boolean allowSensitiveData;
		public int uniqueIps;
		public int uniqueAsns;
		public AsnMeta[] asns;
		public IpMeta[] ips;
		public int[] playerPlaytime;
		public int[] playerJoins;
		public int[] playerAsn;
		public int[] playerFlags;
		public int[] playerIpIndex;
	}

	@Post
	public static BansAnalytics analytics(@Auth PlayerInfo player) throws ApiResponse {
		if(!Admins.has(player, "banslist")) throw ApiResponse.forbidden;
		boolean allowSensitiveData = Admins.has(player, Permissions.sensitiveData);

		ObjectIntMap<String> dbPlaytime = new ObjectIntMap<>();
		if (Databases.players != null) {
			Databases.players.select("", ent -> {
				if (ent.uuid != null && ent.playtime != null) {
					dbPlaytime.put(ent.uuid, ent.playtime);
				}
			});
		}

		ObjectMap<String, GeoInfo> geoCache = new ObjectMap<>();
		ObjectMap<String, GeoRule> ruleCache = new ObjectMap<>();
		ObjectMap<String, Boolean> ipBotCache = new ObjectMap<>();

		IntIntMap asnToIndex = new IntIntMap();
		Seq<AsnMeta> asnMetas = new Seq<>();
		IntSet uniqueAsns = new IntSet();

		ObjectIntMap<String> ipToIndex = new ObjectIntMap<>();
		Seq<IpMeta> ipMetas = new Seq<>();
		ObjectSet<String> allIps = new ObjectSet<>();

		IntSeq pPlaytime = new IntSeq();
		IntSeq pJoins = new IntSeq();
		IntSeq pAsn = new IntSeq();
		IntSeq pFlags = new IntSeq();
		IntSeq pIpIdx = new IntSeq();

		if(Vars.netServer != null && Vars.netServer.admins != null) {
			for(PlayerInfo info : Vars.netServer.admins.playerInfo.values()) {
				if(info == null) continue;

				int pt = dbPlaytime.get(info.id, 0);
				var joined = Players.joinedEntity(info.id);
				if(joined != null) pt = joined.playtime + joined.sessionPlaytime();
				int joins = info.timesJoined;

				String ip = info.lastIP;
				if((ip == null || ip.isEmpty() || "<unknown>".equals(ip)) && info.ips != null && info.ips.size > 0) {
					for(int k = info.ips.size - 1; k >= 0; k--) {
						String cand = info.ips.get(k);
						if(cand != null && !cand.isEmpty() && !"<unknown>".equals(cand)) {
							ip = cand;
							break;
						}
					}
				}
				if(ip == null || "<unknown>".equals(ip)) ip = "";

				GeoInfo geo = null;
				GeoRule matchedRule = null;
				boolean ipBot = false;

				if(!ip.isEmpty()) {
					allIps.add(ip);
					if(geoCache.containsKey(ip)) {
						geo = geoCache.get(ip);
						matchedRule = ruleCache.get(ip);
						ipBot = ipBotCache.get(ip, false);
					} else {
						geo = GeoIp.lookup(ip);
						geoCache.put(ip, geo);
						matchedRule = geo != null ? GeoIp.matchRule(geo) : null;
						ruleCache.put(ip, matchedRule);
						ipBot = Bans.bots.has(ip);
						ipBotCache.put(ip, ipBot);
					}
				}

				boolean geoBot = matchedRule != null && matchedRule.action == GeoAction.botlist;
				int flags = (ipBot ? 1 : 0) | (geoBot ? 2 : 0);
				int asn = geo != null && geo.asn != null ? geo.asn : 0;
				uniqueAsns.add(asn);

				if(allowSensitiveData) {
					int asnIdx = asnToIndex.get(asn, -1);
					if(asnIdx < 0) {
						AsnMeta meta = new AsnMeta();
						meta.asn = asn;
						meta.asnOrganization = geo != null && geo.asnOrganization != null ? geo.asnOrganization : "";
						meta.countryCode = geo != null && geo.countryCode != null ? geo.countryCode : "";
						meta.geoRule = matchedRule != null && matchedRule.name != null ? matchedRule.name : "";
						meta.geoAction = matchedRule != null ? (matchedRule.action != null ? matchedRule.action.name() : "botlist") : "";
						asnIdx = asnMetas.size;
						asnMetas.add(meta);
						asnToIndex.put(asn, asnIdx);
					} else {
						AsnMeta meta = asnMetas.get(asnIdx);
						if (meta.asnOrganization.isEmpty() && geo != null && geo.asnOrganization != null) meta.asnOrganization = geo.asnOrganization;
						if (meta.countryCode.isEmpty() && geo != null && geo.countryCode != null) meta.countryCode = geo.countryCode;
						if (meta.geoAction.isEmpty() && matchedRule != null) {
							meta.geoRule = matchedRule.name != null ? matchedRule.name : "";
							meta.geoAction = matchedRule.action != null ? matchedRule.action.name() : "botlist";
						}
					}

					int ipIdx = -1;
					if (!ip.isEmpty()) {
						ipIdx = ipToIndex.get(ip, -1);
						if (ipIdx < 0) {
							IpMeta ipMeta = new IpMeta();
							ipMeta.ip = ip;
							ipMeta.asn = asn;
							ipMeta.botlisted = ipBot;
							ipMeta.geoRule = matchedRule != null && matchedRule.name != null ? matchedRule.name : "";
							ipMeta.geoAction = matchedRule != null ? (matchedRule.action != null ? matchedRule.action.name() : "botlist") : "";
							ipIdx = ipMetas.size;
							ipMetas.add(ipMeta);
							ipToIndex.put(ip, ipIdx);
						}
					}
					pAsn.add(asn);
					pIpIdx.add(ipIdx);
				}

				pPlaytime.add(pt);
				pJoins.add(joins);
				pFlags.add(flags);
			}
		}

		BansAnalytics res = new BansAnalytics();
		res.allowSensitiveData = allowSensitiveData;
		res.uniqueIps = allIps.size;
		res.uniqueAsns = uniqueAsns.size;
		res.asns = allowSensitiveData ? asnMetas.toArray(AsnMeta.class) : new AsnMeta[0];
		res.ips = allowSensitiveData ? ipMetas.toArray(IpMeta.class) : new IpMeta[0];
		res.playerPlaytime = pPlaytime.toArray();
		res.playerJoins = pJoins.toArray();
		res.playerAsn = allowSensitiveData ? pAsn.toArray() : new int[0];
		res.playerFlags = pFlags.toArray();
		res.playerIpIndex = allowSensitiveData ? pIpIdx.toArray() : new int[0];
		return res;
	}
    
}
