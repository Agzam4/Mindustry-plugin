package agzam4.api.endpoints;

import java.util.Arrays;

import agzam4.CommandsManager;
import agzam4.PlayersData;
import agzam4.admins.Admins;
import agzam4.api.auth.SensitiveData;
import agzam4.api.auth.SensitiveData.SensitiveType;
import agzam4.commands.Permissions;
import agzam4.roles.PermissionsSet;
import agzam4.roles.RoleRule;
import agzam4.roles.Rules;
import agzam4gen.api.dependencies.Auth;
import agzam4gen.api.dependencies.BodyParm;
import agzam4gen.config.RolesConfig;
import agzam4proc.apt.api.ApiAnnotations.Post;
import agzam4proc.apt.api.ApiAnnotations.Router;
import agzam4proc.apt.api.ApiAnnotations.Type;
import agzam4proc.apt.api.lib.ApiResponse;
import arc.Core;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.net.Administration.PlayerInfo;

@Router("/admins")
public class ApiAdminds {

	@Type
	public static class RoleInfo {
		public String name;
		public String title;
		public String color;
		public String[] permissions;
	}

	@Type
	public static class RolesAndPermissions {
		public RoleInfo[] roles;
		public String[] permissions;
	}

	@Post
	public static RolesAndPermissions available(@Auth PlayerInfo info) throws ApiResponse {
		if(!Admins.has(info, "helper")) throw ApiResponse.forbidden;
		
		var res = new RolesAndPermissions();
		var rList = Rules.roles;
		res.roles = new RoleInfo[rList.size];
		for (int i = 0; i < rList.size; i++) {
			RoleRule r = rList.get(i);
			var ri = new RoleInfo();
			ri.name = r.name;
			ri.title = r.title;
			ri.color = r.color;
			ri.permissions = r.permissions != null ? r.permissions.toArray() : new String[0];
			res.roles[i] = ri;
		}
		ObjectSet<String> allPerms = new ObjectSet<>();
		for (Permissions p : Permissions.values()) {
			allPerms.add(p.name);
		}
		for (var cmd : CommandsManager.playerCommands()) {
			allPerms.add(cmd.text);
		}
		res.permissions = allPerms.toSeq().toArray(String.class);
		Arrays.sort(res.permissions);
		return res;
	}

	@Post
	public static RoleInfo[] saveRoles(@Auth PlayerInfo info, @BodyParm String json) throws ApiResponse {
		if(!Admins.has(info, "helper")) throw ApiResponse.forbidden;
		try {
			Jval val = Jval.read(json);
			Seq<RoleRule> newRoles = new Seq<>();
			if (val.isArray()) {
				for (Jval item : val.asArray()) {
					String name = item.getString("name", "");
					if (!name.isEmpty()) {
						RoleRule r = new RoleRule();
						r.name = name;
						r.title = item.getString("title", name);
						r.color = item.getString("color", "#38bdf8");
						r.permissions = new PermissionsSet();
						if (item.has("permissions") && item.get("permissions").isArray()) {
							for (Jval p : item.get("permissions").asArray()) {
								if (p.isString()) r.permissions.add(p.asString());
							}
						}
						r.permissions.preWrite();
						newRoles.add(r);
					}
				}
			}
			boolean hasDefault = false;
			for (int i = 0; i < newRoles.size; i++) {
				if ("default".equals(newRoles.get(i).name)) {
					hasDefault = true;
					break;
				}
			}
			if (!hasDefault) {
				newRoles.add(RoleRule.def);
			}
			RolesConfig.roles = newRoles;
			Rules.roles = newRoles;
			Rules.save();
		} catch (Exception e) {
			throw new ApiResponse("Invalid roles json: " + e.getMessage());
		}

		var rList = Rules.roles;
		RoleInfo[] out = new RoleInfo[rList.size];
		for (int i = 0; i < rList.size; i++) {
			RoleRule r = rList.get(i);
			var ri = new RoleInfo();
			ri.name = r.name;
			ri.title = r.title;
			ri.color = r.color;
			ri.permissions = r.permissions != null ? r.permissions.toArray() : new String[0];
			out[i] = ri;
		}
		return out;
	}

	@Type
	public static class HelperTrace {

		public String name;
		public @Nullable String adminName;
		
		public int id;
		
		public String[] permissions;
		
	}

	@Post
	public static HelperTrace[] helpers(@Auth PlayerInfo info) throws ApiResponse {
		if(!Admins.has(info, "helper")) throw ApiResponse.forbidden;
		boolean allowSensitiveData = Admins.has(info, Permissions.sensitiveData);
		
		var all = Rules.users;
		var keys = all.keys().toSeq();
		HelperTrace[] helpers = new HelperTrace[keys.size];
		for (int i = 0; i < helpers.length; i++) {
			var trace = new HelperTrace();
			String uuid = keys.get(i);
			var user = all.get(uuid);
			var hinfo = Vars.netServer.admins.getInfo(uuid);
			var playerData = PlayersData.data(uuid);
			
			if(allowSensitiveData) {
				trace.id = SensitiveData.insertOrGet(uuid, SensitiveType.uuid);
			}
			trace.name = hinfo != null ? hinfo.lastName : (user.name != null ? user.name : uuid);
			trace.adminName = playerData != null ? playerData.name : null;
			
			trace.permissions = (user != null && user.permissions != null) ? user.permissions.toArray() : new String[0];
			
			helpers[i] = trace;
		}
		return helpers;
	}


	@Post
	public static boolean addPermission(@Auth PlayerInfo info, @BodyParm int id, @BodyParm String permission) throws ApiResponse {
		if(!Admins.has(info, "helper")) throw ApiResponse.forbidden;

		String uuid = SensitiveData.resolve(id);
		if(uuid == null) throw new ApiResponse("Player not found");
		var user = Rules.user(uuid);
		if(user == null) throw new ApiResponse("Player not helper");
		if (Core.app != null) {
			Core.app.post(() -> {
				user.permissions.add(permission);
				user.permissions.preWrite();
				Rules.save();
			});
		} else {
			user.permissions.add(permission);
			user.permissions.preWrite();
			Rules.save();
		}
		return true;
	}
	
	@Post
	public static boolean removePermission(@Auth PlayerInfo info, @BodyParm int id, @BodyParm String permission) throws ApiResponse {
		if(!Admins.has(info, "helper")) throw ApiResponse.forbidden;
		
		String uuid = SensitiveData.resolve(id);
		if(uuid == null) throw new ApiResponse("Player not found");
		var user = Rules.user(uuid);
		if(user == null) throw new ApiResponse("Player not helper");
		if (Core.app != null) {
			Core.app.post(() -> {
				user.permissions.remove(permission);
				user.permissions.preWrite();
				Rules.save();
			});
		} else {
			user.permissions.remove(permission);
			user.permissions.preWrite();
			Rules.save();
		}
		return true;
	}
	
}
