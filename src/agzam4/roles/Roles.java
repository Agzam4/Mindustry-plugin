package agzam4.roles;

import agzam4.CommandsManager;
import agzam4.commands.Permissions;
import agzam4gen.config.RolesConfig;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Log;
import mindustry.gen.Player;
import mindustry.net.Administration.PlayerInfo;

public class Roles {

	public static ObjectMap<String, UserRole> users = ObjectMap.of();
	public static Seq<RoleRule> roles = Seq.with();

	public static boolean has(Player player, String permission) {
		if(player == null) return false;
		if(player.admin) return true;
		return has(permission, player.uuid(), player.usid());
	}

	public static boolean has(PlayerInfo info, String permission) {
		if(info == null) return false;
		if(info.admin) return true;
		return has(permission, info.id, info.adminUsid);
	}

	public static boolean has(Player player, Permissions permission) {
		return has(player, permission.name);
	}

	public static boolean has(PlayerInfo info, Permissions permission) {
		return has(info, permission.name);
	}

	public static boolean has(String permission, String uuid) {
		return has(permission, uuid, null);
	}
	
	public static boolean has(String permission, String uuid, String usid) {
		var user = users.get(uuid);
		if(user == null) {
//			Log.info("== user not found ==");
			var res = RoleRule.def.permissions.has(permission);
//			Log.info("Check: @ is @", permission, res);
			if(res == PermissionTestResult.allow) return true;
			if(res == PermissionTestResult.deny) return false;
			return defaulUser(permission);
		}
		if(user.usid != null && !user.usid.equals(usid)) return defaulUser(permission);
		var res = user.permissions.has(permission);
//		Log.info("== user is ok ==");
//		Log.info("Check: @ is @", permission, res);
		if(res == PermissionTestResult.allow) return true;
		if(res == PermissionTestResult.deny) return false;
		return defaulUser(permission);
	}

	public static boolean defaulUser(String permission) {
//		Log.info("Default: @", CommandsManager.getAnyAcsessCommands());
		return CommandsManager.getAnyAcsessCommands().contains(permission); //RoleRule.def.permissions.has(permission) == PermissionTestResult.allow;
	}
	
	public static UserRole user(String uuid) {
		return users.get(uuid);
	}

	public static UserRole user(Player player) {
		return player == null ? null : users.get(player.uuid());
	}

	public static UserRole user(PlayerInfo info) {
		return info == null ? null : users.get(info.id);
	}

	public static boolean refresh(Player player) {
		if(player == null) return false;
		UserRole u = user(player);
		if(u == null) return false;
		if(player.usid() != null) {
			u.usid = player.usid();
			save();
			return true;
		}
		return false;
	}

	public static boolean add(Player player) {
		if(player == null) return false;
		if(users.containsKey(player.uuid())) return false;
		UserRole u = new UserRole();
		u.uuid = player.uuid();
		u.usid = player.usid();
		u.name = player.plainName();
		u.permissions = new PermissionsSet();
		u.permissions.init();
		users.put(u.uuid, u);
		RoleConfigSpec.users.add(u);
		save();
		return true;
	}

	public static boolean remove(String uuid) {
		if(uuid == null) return false;
		UserRole removed = users.remove(uuid);
		if(removed != null) {
			RoleConfigSpec.users.remove(removed);
			save();
			return true;
		}
		return false;
	}

	public static boolean remove(PlayerInfo info) {
		return info == null ? false : remove(info.id);
	}

	public static boolean remove(Player player) {
		return player == null ? false : remove(player.uuid());
	}

	public static void save() {
		RolesConfig.save();
	}
	
}
