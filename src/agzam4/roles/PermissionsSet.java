package agzam4.roles;

import arc.struct.ObjectSet;

public class PermissionsSet {
	
	public String permissions;

	private transient ObjectSet<String> allow = ObjectSet.with();
	private transient ObjectSet<String> deny = ObjectSet.with();
	private transient ObjectSet<String> roles = ObjectSet.with();
	
	public void init() {
		for (var p : permissions.split("\n")) {
			String trim = p.trim();
			if(trim.isEmpty()) continue;
			if(trim.charAt(0) == '@') {
				roles.add(trim.substring(1));
				continue;
			}
			if(trim.charAt(0) == '-') {
				deny.add(trim.substring(1));
				continue;
			}
			allow.add(trim);
		}
	}

	public boolean has(String permission) {
		if(deny.contains(permission)) return false;
		if(allow.contains(permission)) return true;
		for (int i = 0; i < Rules.roles.size; i++) {
			var role = Rules.roles.get(i);
			if(!roles.contains(role.name)) continue;
			if(role.permissions.allowed(permission)) return true;
			if(role.permissions.denyed(permission)) return false;
		}
		return false;
	}

	public boolean allowed(String permission) {
		return allow.contains(permission);
	}
	
	public boolean denyed(String permission) {
		return deny.contains(permission);
	}
	
}
