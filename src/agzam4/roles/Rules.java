package agzam4.roles;

import agzam4gen.config.RolesConfig;
import arc.struct.ObjectMap;
import arc.struct.Seq;

public class Rules {

	public static ObjectMap<String, UserRole> users = ObjectMap.of();
	public static Seq<RoleRule> roles = Seq.with();
	
	public static boolean has(String permission, String uuid, String usid) {
		var user = users.get(usid);
		if(user == null) return defaulUser(permission);
		if(!user.usid.equals(usid)) return defaulUser(permission);
		return user.permissions.has(permission);
	}

	private static boolean defaulUser(String permission) {
		return RoleRule.def.permissions.has(permission);
	}
	
	public void save() {
		RolesConfig.save();
	}
	
}
