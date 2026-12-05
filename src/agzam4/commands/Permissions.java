package agzam4.commands;

import arc.util.Strings;

public enum Permissions {

	forceVotekick, forceSkipmap, adminChat,
	
	logs,
	sensitiveData,
	traceAdmins,
	forceRunwave, brushSandbox, longname, whitelist, manageMaps, manageMapCreators, manageMcp, manageArts, forceJoin, readMute, georules, memory;
	
	public final String name;
	
	Permissions() {
		name = Strings.camelToKebab(name());
	}
}
