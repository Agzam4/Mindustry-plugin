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
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Strings;
import arc.util.Time;
import mindustry.Vars;
import mindustry.gen.Groups;
import mindustry.net.Administration.PlayerInfo;

/**
 * Safely prunes bot and empty one-time {@link PlayerInfo} entries from memory
 * and corresponding zero-progress rows from {@code players} table, while
 * preserving admins, bans, roles, achievements, playtime, and online players.
 */
public class BotCleanup {

	@Type
	public static class BotCleanupResult {
		public boolean dryRun;
		public boolean includeSingleJoin;
		public int totalPlayerInfo;
		public int botIpMatches;
		public int singleJoinZeroPlaytime;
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

	public static BotCleanupResult run(boolean dryRun, boolean includeSingleJoin, boolean postToAppThread) {
		long started = Time.millis();
		BotCleanupResult result = new BotCleanupResult();
		result.dryRun = dryRun;
		result.includeSingleJoin = includeSingleJoin;

		if(Vars.netServer == null || Vars.netServer.admins == null) return result;

		// Snapshot PlayerInfo & online UUIDs on main thread
		Seq<Candidate> candidates = new Seq<>();
		ObjectSet<String> onlineUuids = new ObjectSet<>();

		Runnable snapshotTask = () -> {
			Groups.player.each(p -> {
				if(p != null && p.uuid() != null) onlineUuids.add(p.uuid());
			});
			for(PlayerInfo info : Vars.netServer.admins.playerInfo.values()) {
				if(info == null || info.id == null) continue;
				candidates.add(new Candidate(info));
			}
		};

		if(postToAppThread && Core.app != null) {
			runOnAppThread(snapshotTask);
		} else {
			snapshotTask.run();
		}

		result.totalPlayerInfo = candidates.size;

		// Load protected UUIDs from SQLite in bulk
		ObjectSet<String> protectedDb = loadProtectedDbUuids();

		// Evaluate candidates off the main thread
		long now = Time.millis();
		Seq<String> toRemove = new Seq<>();
		{
			ObjectMap<String, Boolean> ipBotCache = new ObjectMap<>();
			for(int i = 0; i < candidates.size; i++) {
				Candidate c = candidates.get(i);
				if(isProtected(c, onlineUuids, protectedDb, now)) {
					result.protectedSkipped++;
					continue;
				}

				boolean isBotIp = hasBotIp(c, ipBotCache);
				boolean isSingleZero = includeSingleJoin && c.timesJoined <= 1;

				if(isBotIp) {
					result.botIpMatches++;
					toRemove.add(c.uuid);
					continue;
				}
				if(isSingleZero) {
					result.singleJoinZeroPlaytime++;
					toRemove.add(c.uuid);
				}
			}
		}

		if(dryRun) {
			result.removedPlayerInfo = toRemove.size;
			result.removedDbPlayers = countRemovableDbPlayers(toRemove);
			result.remainingPlayerInfo = result.totalPlayerInfo - toRemove.size;
			result.durationMs = Time.millis() - started;
			return result;
		}

		// Remove from PlayerInfo on main thread with final safety re-check
		Seq<String> actuallyRemoved = new Seq<>(toRemove.size);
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
					actuallyRemoved.add(uuid);
				}
				if(!actuallyRemoved.isEmpty()) {
					Vars.netServer.admins.save();
				}
				result.remainingPlayerInfo = Vars.netServer.admins.playerInfo.size;
			};

			if(postToAppThread && Core.app != null) {
				runOnAppThread(removeTask);
			} else {
				removeTask.run();
			}
		} else {
			result.remainingPlayerInfo = result.totalPlayerInfo;
		}

		result.removedPlayerInfo = actuallyRemoved.size;
		result.removedDbPlayers = deleteEmptyDbPlayers(actuallyRemoved);
		result.durationMs = Time.millis() - started;

		Log.info("BotCleanup finished: removed @ PlayerInfo, @ DB rows (remaining: @, @ms)", result.removedPlayerInfo, result.removedDbPlayers, result.remainingPlayerInfo, result.durationMs);
		return result;
	}

	private static boolean isProtected(Candidate c, ObjectSet<String> onlineUuids, ObjectSet<String> protectedDb, long now) {
		// Online
		if(onlineUuids.contains(c.uuid)) return true;
		if(Players.joinedEntity(c.uuid) != null) return true;
		// admins active bans
		if(c.admin || c.banned || c.lastKicked > now) return true;
		if(Vars.netServer.admins.isIDBanned(c.uuid)) return true;
		// permissions
		if(Roles.user(c.uuid) != null) return true;
		// extra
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

	private static ObjectSet<String> loadProtectedDbUuids() {
		ObjectSet<String> set = new ObjectSet<>();

		if(Databases.players != null) {
			Databases.players.select("WHERE playtime > 0 OR truekicks > 0 OR freekicks > 0", ent -> {
				if(ent.uuid != null) set.add(ent.uuid);
			});
		}

		if(Databases.achievements != null) {
			Databases.achievements.select("", ent -> {
				if(ent.uuid != null) set.add(ent.uuid);
			});
		}

		if(Bans.table != null) {
			long now = Time.millis();
			Bans.table.select("WHERE ban >= ? OR escalation >= ?", ent -> {
				if(ent.key != null) set.add(ent.key);
			}, now, now);
		}

		return set;
	}

	private static int countRemovableDbPlayers(Seq<String> uuids) {
		if(Databases.players == null || uuids.isEmpty()) return 0;
		ObjectSet<String> emptyDbUuids = new ObjectSet<>();
		Databases.players.select("WHERE playtime = 0 AND truekicks = 0 AND freekicks = 0", ent -> {
			if(ent.uuid != null) emptyDbUuids.add(ent.uuid);
		});
		int count = 0;
		for (int i = 0; i < uuids.size; i++) {
			if(emptyDbUuids.contains(uuids.get(i))) count++;
		}
		return count;
	}

	private static int deleteEmptyDbPlayers(Seq<String> uuids) {
		if(Databases.players == null || uuids.isEmpty()) return 0;
		return Databases.players.deleteBatch("playtime = 0 AND truekicks = 0 AND freekicks = 0", uuids);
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
				"[@] total=@, botIp=@, singleZero=@, protected=@, removedInfo=@, removedDb=@, remaining=@ (@ms)",
				r.dryRun ? "DRY-RUN" : "CLEANED",
				r.totalPlayerInfo,
				r.botIpMatches,
				r.singleJoinZeroPlaytime,
				r.protectedSkipped,
				r.removedPlayerInfo,
				r.removedDbPlayers,
				r.remainingPlayerInfo,
				r.durationMs);
	}
}
