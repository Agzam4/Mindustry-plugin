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

	public PermissionsSet(Iterable<String> list) {
		if (list != null) {
			for (String s : list) add(s);
		}
	}
	
	public void init() {
		if (permissions == null) return;
		for (var p : permissions.split("\n")) {
			for (var part : p.trim().split(" ")) {
				if (!part.isEmpty()) add(part);
			}
		}
	}
	
	public void preWrite() {
		StringBuilder builder = new StringBuilder();
		builder.append(allow.toString(" "));
		
		if(builder.length() != 0 && deny.size > 0) builder.append(" ");
		if(deny.size > 0) builder.append('-');
		builder.append(deny.toString(" -"));
		
		if(builder.length() != 0 && roles.size > 0) builder.append(" ");
		if(roles.size > 0) builder.append('@');
		builder.append(roles.toString(" @"));
		
		this.permissions = builder.toString();
	}

	public PermissionTestResult has(String permission) {
		return has(permission, null);
	}

	public PermissionTestResult has(String permission, ObjectSet<String> visited) {
		if(deny.contains(permission)) return PermissionTestResult.deny;
		if(allow.contains(permission)) return PermissionTestResult.allow;
		for (int i = 0; i < Roles.roles.size; i++) {
			var role = Roles.roles.get(i);
			if(!role.name.equals("default") && !roles.contains(role.name)) continue;
			if(role.permissions == null) continue;
			if(visited != null && visited.contains(role.name)) continue;
			if(role.permissions.denyed(permission)) return PermissionTestResult.deny;

			if(visited == null) visited = new ObjectSet<>();
			visited.add(role.name);
			var res = role.permissions.has(permission, visited);
			if(res != PermissionTestResult.none) return res;
		}
		return PermissionTestResult.none;
	}

	public boolean allowed(String permission) {
		return allow.contains(permission);
	}
	
	public boolean denyed(String permission) {
		return deny.contains(permission);
	}

	public ObjectSet<String> allow() {
		return allow;
	}

	public ObjectSet<String> deny() {
		return deny;
	}

	public ObjectSet<String> roles() {
		return roles;
	}

	public arc.struct.Seq<String> all() {
		arc.struct.Seq<String> res = new arc.struct.Seq<>();
		for (String r : roles) res.add("@" + r);
		for (String a : allow) res.add(a);
		for (String d : deny) res.add("-" + d);
		return res;
	}

	public String[] toArray() {
		return all().toArray(String.class);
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
