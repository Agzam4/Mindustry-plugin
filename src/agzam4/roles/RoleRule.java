package agzam4.roles;

import agzam4.CommandsManager;

public class RoleRule {
	
	public static RoleRule def = new RoleRule() {{
		name = "default";
		title = "user";
		color = "#38bdf8";
		for (var c : CommandsManager.playerCommands()) {
			permissions.add(c.text);
		}
	}};

	public String name;
	public String title;
	public String color;
	public PermissionsSet permissions;
	
}
