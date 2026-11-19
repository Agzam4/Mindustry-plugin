package agzam4.roles;

import agzam4.CommandsManager;

public class RoleRule {
	
	public static RoleRule def = new RoleRule() {{
		name = "default";
		title = "user";
		color = "#38bdf8";
		permissions.add("help");
		permissions.add("votekick");
		permissions.add("skipmap");
		permissions.add("smvote");
		permissions.add("mapinfo");
		permissions.add("maps");
		permissions.add("vote");
		permissions.add("pluginfo");
		permissions.add("auth");
		permissions.add("discord");
		if (CommandsManager.playerCommands() != null) {
			for (var c : CommandsManager.playerCommands()) {
				permissions.add(c.text);
			}
		}
	}};

	public String name;
	public String title;
	public String color;
	public PermissionsSet permissions = new PermissionsSet();
	
}
