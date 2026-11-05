package agzam4.api.endpoints;

import agzam4.admins.Admins;
import agzam4.commands.Permissions;
import agzam4.geo.GeoAction;
import agzam4.geo.GeoInfo;
import agzam4.geo.GeoIp;
import agzam4.geo.GeoRule;
import agzam4gen.api.dependencies.Auth;
import agzam4gen.api.dependencies.BodyParm;
import agzam4gen.config.GeoConfig;
import agzam4proc.apt.api.ApiAnnotations.Post;
import agzam4proc.apt.api.ApiAnnotations.Router;
import agzam4proc.apt.api.ApiAnnotations.Type;
import agzam4proc.apt.api.lib.ApiResponse;
import arc.struct.Seq;
import arc.util.serialization.Jval;
import mindustry.net.Administration.PlayerInfo;

@Router("/geo")
public class ApiGeo {

	@Type
	public static class GeoRuleModel {
		public String name;
		public boolean enabled;
		public String action;
		public String match;
		public String[] countries;
		public String[] org;
		public String[] asn;
	}

	@Type
	public static class GeoTestResult {
		public String ip;
		public boolean found;
		public int asn;
		public String asnOrganization;
		public String country;
		public String countryCode;
		public String region;
		public String city;
		public String matchingRule;
		public String action;
	}

	@Post
	public static GeoRuleModel[] rules(@Auth PlayerInfo player) throws ApiResponse {
		if (!Admins.has(player, Permissions.georules)) throw ApiResponse.forbidden;
		Seq<GeoRule> rules = GeoConfig.rules;
		if (rules == null) return new GeoRuleModel[0];

		GeoRuleModel[] models = new GeoRuleModel[rules.size];
		for (int i = 0; i < rules.size; i++) {
			GeoRule r = rules.get(i);
			GeoRuleModel m = new GeoRuleModel();
			m.name = r.name != null ? r.name : "";
			m.enabled = r.enabled;
			m.action = r.action != null ? r.action.name() : "botlist";
			m.match = r.match != null ? r.match : "any";
			m.countries = r.countries != null ? r.countries.toArray(String.class) : new String[0];
			m.org = r.org != null ? r.org.toArray(String.class) : new String[0];
			m.asn = r.asn != null ? r.asn.toArray(String.class) : new String[0];
			models[i] = m;
		}
		return models;
	}

	@Post
	public static boolean saveRules(@Auth PlayerInfo player, @BodyParm String json) throws ApiResponse {
		if (!Admins.has(player, Permissions.georules)) throw ApiResponse.forbidden;
		try {
			Jval val = Jval.read(json);
			if (!val.isArray()) throw new ApiResponse("Expected JSON array", 400);
			Seq<GeoRule> newRules = new Seq<>();
			for (var item : val.asArray()) {
				GeoRule rule = GeoConfig.readGeoRule(item);
				if (rule != null) newRules.add(rule);
			}
			GeoConfig.rules(newRules);
			GeoConfig.save();
			return true;
		} catch (ApiResponse r) {
			throw r;
		} catch (Exception e) {
			throw new ApiResponse(e.getMessage(), 400);
		}
	}

	@Post
	public static GeoTestResult test(@Auth PlayerInfo player, @BodyParm String ip) throws ApiResponse {
		if (!Admins.has(player, Permissions.georules)) throw ApiResponse.forbidden;
		GeoTestResult res = new GeoTestResult();
		res.ip = ip != null ? ip.trim() : "";
		GeoInfo info = GeoIp.lookup(res.ip);
		if (info != null && !info.isEmpty()) {
			res.found = true;
			res.asn = info.asn != null ? info.asn : 0;
			res.asnOrganization = info.asnOrganization != null ? info.asnOrganization : "";
			res.country = info.country != null ? info.country : "";
			res.countryCode = info.countryCode != null ? info.countryCode : "";
			res.region = info.region != null ? info.region : "";
			res.city = info.city != null ? info.city : "";
		} else {
			res.found = false;
			res.asn = 0;
			res.asnOrganization = "";
			res.country = "";
			res.countryCode = "";
			res.region = "";
			res.city = "";
			res.matchingRule = "";
			res.action = "none";
			return res;
		}

		Seq<GeoRule> rules = GeoConfig.rules;
		if (rules != null) {
			for (int i = 0; i < rules.size; i++) {
				GeoRule rule = rules.get(i);
				if (!rule.enabled) continue;
				if (rule.matches(info)) {
					res.matchingRule = rule.name != null ? rule.name : "";
					res.action = rule.action != null ? rule.action.name() : "botlist";
					return res;
				}
			}
		}

		res.matchingRule = "";
		res.action = "none";
		return res;
	}
}
