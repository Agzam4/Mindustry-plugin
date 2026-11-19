package agzam4.roles;

import agzam4proc.apt.config.ConfigAnnotations.Config;
import arc.struct.Seq;

@Config("roles")
public class RoleConfigSpec {

	/** List of roles */
	public static Seq<RoleRule> roles = Seq.with();

	/** List of users */
	public static Seq<UserRole> users = Seq.with();

	
	public static void postLoad() {
		Rules.users.clear();
		users.each(u -> {
			if (u.permissions != null) u.permissions.init();
			Rules.users.put(u.uuid, u);
		});
		boolean hasDefault = false;
		for (int i = 0; i < roles.size; i++) {
			var r = roles.get(i);
			if (r.permissions != null) r.permissions.init();
			if(!r.name.equals("default")) continue;
			hasDefault = true;
		}
		if(!hasDefault) roles.add(RoleRule.def);
		Rules.roles = roles;
	}
	
}
