package agzam4proc.lib;

import arc.files.Fi;
import mindustry.Vars;

public class PVars {

	public static final Fi dataDirectory = Vars.dataDirectory != null ? Vars.dataDirectory.child("agzam4plugin") : Fi.get("build/tmp/agzam4plugin");
	
	public static final Fi databasesDirectory = dataDirectory.child("data");
	
}
