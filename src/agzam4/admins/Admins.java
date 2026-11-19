package agzam4.admins;

import agzam4.bot.TUser.MessageData;
import agzam4.commands.Permissions;
import agzam4.roles.Rules;
import agzam4.roles.UserRole;
import agzam4.server.Server;
import agzam4.utils.Log;
import arc.util.Nullable;
import mindustry.gen.Player;
import mindustry.net.Administration.PlayerInfo;

@Deprecated
public class Admins {

	public static void init() {}

	public static boolean has(Object any, String string) {
		if(any instanceof Player player) return has(player, string);
		if(any instanceof Server) return true;
		if(any instanceof MessageData data) return data.hasPermissions(string);
		Log.warn("unimpleneted righs check for @", any.getClass());
		return false;
	}
	
	public static boolean has(Object any, Permissions permissions) {
		if(any instanceof Player player) return has(player, permissions);
		if(any instanceof Server) return true;
		Log.warn("unimpleneted righs check for @", any.getClass());
		return false;
	}
	
	public static boolean has(Player player, String string) {
		return Rules.has(player, string);
	}

	public static boolean has(PlayerInfo info, String string) {
		return Rules.has(info, string);
	}
	
	public static boolean has(PlayerInfo info, Permissions permissions) {
		return has(info, permissions.name);
	}
	
	public static boolean has(Player player, Permissions permissions) {
		return has(player, permissions.name);
	}

	/**
	 * @param player - target player
	 * @return true of player was added or null if player is null or already added
	 */
	public static boolean add(@Nullable Player player) {
		return Rules.add(player);
	}

	/**
	 * @param player - target player
	 * @return true of player was removed or null if player is null or not found
	 */
	public static boolean remove(@Nullable Player player) {
		return Rules.remove(player);
	}

	public static boolean remove(@Nullable PlayerInfo player) {
		return Rules.remove(player);
	}
	
	public static @Nullable UserRole user(@Nullable Player player) {
		return Rules.user(player);
	}

	public static @Nullable UserRole user(@Nullable PlayerInfo info) {
		return Rules.user(info);
	}

	public static void save() {
		Rules.save();
	}
}
