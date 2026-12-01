package agzam4.roles;


public class RoleRule {
	
	public static RoleRule def = new RoleRule() {{
		name = "default";
		title = "user";
		color = "#667788";
		permissions.add("help");
	}};

	public String name;
	public String title;
	public String color;
	public PermissionsSet permissions = new PermissionsSet();
	
}
