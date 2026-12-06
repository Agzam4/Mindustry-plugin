package agzam4.managers;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import agzam4.bans.Bans;
import agzam4.database.Databases;
import agzam4.geo.GeoAction;
import agzam4.geo.GeoIp;
import agzam4.geo.GeoRule;
import agzam4.roles.Roles;
import agzam4.utils.Log;
import agzam4proc.apt.api.ApiAnnotations.Type;
import arc.Core;
import arc.struct.ObjectIntMap;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Strings;
import arc.util.Time;
import mindustry.Vars;
import mindustry.gen.Groups;
import mindustry.net.Administration.PlayerInfo;

/**
 * Safely prunes {@link PlayerInfo} entries from memory and corresponding
 * rows from {@code players} table using AND-combined filters, while
 * preserving admins, bans, roles, achievements, kicks, and online players.
 */
public class BotCleanup {

	@Type
	public static class BotCleanupResult {
		public boolean dryRun;
		public boolean requireBotIp;
		public int maxPlaytime;
		public int maxJoins;
		public int totalPlayerInfo;
		public int protectedSkipped;
		public int removedPlayerInfo;
		public int removedDbPlayers;
		public int remainingPlayerInfo;
		public long durationMs;
	}

	private static class Candidate {
		final String uuid;
		final String lastIp;
		final String[] ips;
		final int timesJoined;
		final boolean admin;
		final boolean banned;
		final long lastKicked;

		Candidate(PlayerInfo info) {
			this.uuid = info.id;
			this.lastIp = info.lastIP;
			this.ips = info.ips != null && info.ips.size > 0 ? info.ips.toArray(String.class) : null;
			this.timesJoined = info.timesJoined;
			this.admin = info.admin;
			this.banned = info.banned;
			this.lastKicked = info.lastKicked;
		}
	}

	private static class DbPlayerState {
		final ObjectSet<String> protectedUuids = new ObjectSet<>();
		final ObjectIntMap<String> playtimes = new ObjectIntMap<>();
		final ObjectSet<String> presentInPlayersTable = new ObjectSet<>();
	}

	public static BotCleanupResult run(boolean preview, boolean requireBotIp, int maxPlaytime, int maxJoins, boolean useAppThread) {
		long started = Time.millis();
		BotCleanupResult res = new BotCleanupResult();
		res.dryRun = preview;
		res.requireBotIp = requireBotIp;
		res.maxPlaytime = maxPlaytime;
		res.maxJoins = maxJoins;

		if(!requireBotIp && maxPlaytime < 0 && maxJoins < 0) throw new IllegalArgumentException("At least one filter must be enabled");

		if(Vars.netServer == null || Vars.netServer.admins == null) return res;

		// Snapshot PlayerInfo & online UUIDs on main thread
		Seq<Candidate> candidates = new Seq<>();
		ObjectSet<String> onlineUuids = new ObjectSet<>();

		Runnable snapshotTask = () -> {
			Groups.player.each(p -> {
				if(p != null && p.uuid() != null) onlineUuids.add(p.uuid());
			});
			for (PlayerInfo info : Vars.netServer.admins.playerInfo.values()) {
				if(info == null || info.id == null) continue;
				candidates.add(new Candidate(info));
			}
		};

		if(useAppThread && Core.app != null) {
			runOnAppThread(snapshotTask);
		} else {
			snapshotTask.run();
		}

		res.totalPlayerInfo = candidates.size;

		// Load protected UUIDs & playtime map from ORM tables
		DbPlayerState state = loadState();

		// Evaluate candidates off the main thread using AND-combined filters
		long now = Time.millis();
		Seq<String> toRemove = new Seq<>();
		{
			ObjectMap<String, Boolean> ipBotCache = new ObjectMap<>();

			for(int i = 0; i < candidates.size; i++) {
				Candidate c = candidates.get(i);
				if(isProtected(c, onlineUuids, state.protectedUuids, now)) {
					res.protectedSkipped++;
					continue;
				}

				if(requireBotIp && !hasBotIp(c, ipBotCache)) {
					continue;
				}
				if(maxPlaytime >= 0) {
					int playtime = state.playtimes.get(c.uuid, 0);
					if(playtime > maxPlaytime) continue;
				}
				if(maxJoins >= 0 && c.timesJoined > maxJoins) {
					continue;
				}

				toRemove.add(c.uuid);
			}
		}

		if(preview) {
			res.removedPlayerInfo = toRemove.size;
			int count = 0;
			for(int i = 0; i < toRemove.size; i++) {
				if(state.presentInPlayersTable.contains(toRemove.get(i))) count++;
			}
			res.removedDbPlayers = count;
			res.remainingPlayerInfo = res.totalPlayerInfo - toRemove.size;
			res.durationMs = Time.millis() - started;
			return res;
		}

		// Remove from PlayerInfo on main thread with final safety re-check
		Seq<String> removed = new Seq<>(toRemove.size);
		if(!toRemove.isEmpty()) {
			Runnable removeTask = () -> {
				long checkNow = Time.millis();
				for (int i = 0; i < toRemove.size; i++) {
					String uuid = toRemove.get(i);
					
					if(Players.joinedEntity(uuid) != null) continue;
					if(Groups.player.contains(p -> uuid.equals(p.uuid()))) continue;
					
					PlayerInfo info = Vars.netServer.admins.playerInfo.get(uuid);
					if(info == null) continue;
					if(info.admin || info.banned || info.lastKicked > checkNow) continue;
					
					if(Vars.netServer.admins.isIDBanned(uuid)) continue;
					if(Roles.user(uuid) != null) continue;

					Vars.netServer.admins.playerInfo.remove(uuid);
					removed.add(uuid);
				}
				if(!removed.isEmpty()) Vars.netServer.admins.save();
				res.remainingPlayerInfo = Vars.netServer.admins.playerInfo.size;
			};

			if(useAppThread && Core.app != null) {
				runOnAppThread(removeTask);
			} else {
				removeTask.run();
			}
		} else {
			res.remainingPlayerInfo = res.totalPlayerInfo;
		}

		res.removedPlayerInfo = removed.size;
		res.removedDbPlayers = deleteDatabasePlayers(removed, maxPlaytime);
		res.durationMs = Time.millis() - started;

		Log.info("tCleanup finished: removed @ PlayerInfo, @ DB rows (remaining: @, @ms)", res.removedPlayerInfo, res.removedDbPlayers, res.remainingPlayerInfo, res.durationMs);
		return res;
	}

	private static boolean isProtected(Candidate c, ObjectSet<String> onlineUuids, ObjectSet<String> protectedDb, long now) {
		if(onlineUuids.contains(c.uuid)) return true;
		if(Players.joinedEntity(c.uuid) != null) return true;
		if(c.admin || c.banned || c.lastKicked > now) return true;
		if(Vars.netServer.admins.isIDBanned(c.uuid)) return true;
		if(Roles.user(c.uuid) != null) return true;
		if(protectedDb.contains(c.uuid)) return true;
		return false;
	}

	private static boolean hasBotIp(Candidate c, ObjectMap<String, Boolean> cache) {
		if(isIpBot(c.lastIp, cache)) return true;
		if(c.ips != null) {
			for (String ip : c.ips) {
				if(isIpBot(ip, cache)) return true;
			}
		}
		return false;
	}

	private static boolean isIpBot(String ip, ObjectMap<String, Boolean> cache) {
		if(ip == null || ip.isEmpty() || "<unknown>".equals(ip)) return false;
		if(cache.containsKey(ip)) return cache.get(ip, false);
		boolean bot = Bans.bots.has(ip);
		if(!bot) {
			var geo = GeoIp.lookup(ip);
			GeoRule rule = geo != null ? GeoIp.matchRule(geo) : null;
			bot = rule != null && rule.action == GeoAction.botlist;
		}
		cache.put(ip, bot);
		return bot;
	}

	private static DbPlayerState loadState() {
		DbPlayerState state = new DbPlayerState();

		if(Databases.players != null) {
			Databases.players.select("", e -> {
				if(e.uuid == null) return;
				
				state.presentInPlayersTable.add(e.uuid);
				
				int playtime = e.playtime != null ? e.playtime : 0;
				state.playtimes.put(e.uuid, playtime);
				
				int trueKicks = e.truekicks != null ? e.truekicks : 0;
				int freeKicks = e.freekicks != null ? e.freekicks : 0;
				if(trueKicks > 0 || freeKicks > 0) state.protectedUuids.add(e.uuid);
			});
		}

		if(Databases.achievements != null) {
			Databases.achievements.select("", e -> {
				if(e.uuid != null) state.protectedUuids.add(e.uuid);
			});
		}

		if(Bans.table != null) {
			long now = Time.millis();
			Bans.table.select("WHERE ban >= ? OR escalation >= ?", e -> {
				if(e.key != null) state.protectedUuids.add(e.key);
			}, now, now);
		}

		return state;
	}

	private static int deleteDatabasePlayers(Seq<String> uuids, int maxPlaytime) {
		if(Databases.players == null || uuids.isEmpty()) return 0;
		String guard = maxPlaytime >= 0 ? 
				Strings.format("playtime <= @ AND truekicks = 0 AND freekicks = 0", maxPlaytime) 
				: "truekicks = 0 AND freekicks = 0";
		return Databases.players.deleteBatch(guard, uuids);
	}

	private static void runOnAppThread(Runnable task) {
		CountDownLatch latch = new CountDownLatch(1);
		AtomicReference<Throwable> err = new AtomicReference<>();
		Core.app.post(() -> {
			try {
				task.run();
			} catch (Throwable t) {
				err.set(t);
			} finally {
				latch.countDown();
			}
		});
		try {
			if(!latch.await(10, TimeUnit.SECONDS)) {
				throw new RuntimeException("BotCleanup main-thread step timed out");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new RuntimeException(e);
		}
		if(err.get() != null) {
			throw new RuntimeException(err.get());
		}
	}

	public static String formatReport(BotCleanupResult r) {
		return Strings.format(
				"[@] filters(botIp=@, playtime<=@, joins<=@) | total=@, protected=@, removedInfo=@, removedDb=@, remaining=@ (@ms)",
				r.dryRun ? "DRY-RUN" : "CLEANED",
				r.requireBotIp,
				r.maxPlaytime >= 0 ? String.valueOf(r.maxPlaytime) : "off",
				r.maxJoins >= 0 ? String.valueOf(r.maxJoins) : "off",
				r.totalPlayerInfo,
				r.protectedSkipped,
				r.removedPlayerInfo,
				r.removedDbPlayers,
				r.remainingPlayerInfo,
				r.durationMs);
	}
}
