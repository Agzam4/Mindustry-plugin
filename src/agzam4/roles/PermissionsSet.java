package agzam4.roles;

import arc.struct.ObjectSet;

public class PermissionsSet {
	
	public String permissions;

	private transient ObjectSet<String> allow = ObjectSet.with();
	private transient ObjectSet<String> deny = ObjectSet.with();
	private transient ObjectSet<String> roles = ObjectSet.with();

	public PermissionsSet() {}
	
	public PermissionsSet(String ...list) {
		for (int i = 0; i < list.length; i++) add(list[i]);
	}
	
	public void init() {
		for (var p : permissions.split("\n")) add(p);
	}
	
	public void preWrite() {
		StringBuilder builder = new StringBuilder();
		builder.append(allow.toString(" "));
		
		if(builder.length() != 0) builder.append(" ");
		if(deny.size > 0) builder.append('-');
		builder.append(deny.toString(" -"));
		
		if(builder.length() != 0) builder.append(" ");
		if(roles.size > 0) builder.append('@');
		builder.append(roles.toString(" @"));
		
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
	
	public boolean add(String p) {
		String trim = p.trim();
		if(trim.isEmpty()) return false;
		if(trim.charAt(0) == '@') return roles.add(trim.substring(1));
		if(trim.charAt(0) == '-') {
			String val = trim.substring(1);
			allow.remove(val);
			return deny.add(val);
		}
		deny.remove(trim);
		return allow.add(trim);
	}

	public boolean remove(String p) {
		String trim = p.trim();
		if(trim.isEmpty()) return false;
		if(trim.charAt(0) == '@') return roles.remove(trim.substring(1));
		if(trim.charAt(0) == '-') {
			String val = trim.substring(1);
			allow.remove(val);
			return deny.remove(val);
		}
		deny.remove(trim);
		return allow.remove(trim);
	}
	
}
