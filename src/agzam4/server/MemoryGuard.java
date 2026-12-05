package agzam4.server;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryNotificationInfo;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.management.NotificationEmitter;
import javax.management.NotificationListener;

import agzam4.PlayersData;
import agzam4.api.endpoints.ApiServer.ClassHistogramEntry;
import agzam4.api.endpoints.ApiServer.MemorySnapshot;
import agzam4.bot.Bots;
import agzam4.bot.Bots.NotifyTag;
import agzam4.bot.TelegramBot;
import agzam4.events.ServerEvent;
import agzam4.events.ServerEventsManager;
import agzam4.maps.MapSlot;
import agzam4.maps.MapsManager;
import agzam4.utils.Log;
import agzam4.utils.MemoryProfiler;
import agzam4gen.config.MemoryGuardConfig;
import arc.Core;
import arc.files.Fi;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Threads;
import arc.util.serialization.Jval;
import arc.util.serialization.Jval.Jformat;
import mindustry.Vars;
import mindustry.core.GameState.State;
import mindustry.game.Gamemode;
import mindustry.gen.Groups;
import mindustry.io.SaveIO;
import mindustry.net.Packets.KickReason;

/**
 * Monitors JVM heap/GC pressure and catches OutOfMemoryError to perform an emergency
 * save of the world, active event states, and diagnostics before exiting cleanly.
 */
public final class MemoryGuard {

	private static final double mb = 1024.0 * 1024.0;
	private static final int saveTimeoutSeconds = 10;
	private static final DateTimeFormatter fileTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(ZoneId.systemDefault());

	private static final AtomicBoolean initialized = new AtomicBoolean(false);
	private static final AtomicBoolean triggered = new AtomicBoolean(false);

	@SuppressWarnings("unused")
	private static volatile byte[] emergencyReserve;
	private static volatile Thread mainThread;
	private static volatile Thread monitorThread;
	private static volatile boolean collectionThresholdExceeded = false;
	private static volatile Thread.UncaughtExceptionHandler previousUncaughtHandler;

	private MemoryGuard() {
	}

	public static void init() {
		if(!initialized.compareAndSet(false, true)) return;

		if(Core.app != null) Core.app.post(() -> mainThread = Thread.currentThread());

		if(!MemoryGuardConfig.enabled) {
			Log.info("[yellow]MemoryGuard disabled by config");
			return;
		}

		allocateReserve();
		installUncaughtExceptionHandler();
		installPoolThresholds();
		startMonitorThread();

		Log.info("[lime]MemoryGuard Initialized (warn=@%, crit=@%, reserve=@ MB)", 
				(int)(MemoryGuardConfig.warningThreshold * 100),
				(int)(MemoryGuardConfig.criticalThreshold * 100),
				MemoryGuardConfig.reserveMb);
	}

	private static void allocateReserve() {
		int mbCount = MemoryGuardConfig.reserveMb;
		if(mbCount <= 0) return;
		try {
			long bytes = (long) mbCount * 1024L * 1024L;
			if(bytes <= Integer.MAX_VALUE) {
				emergencyReserve = new byte[(int) bytes];
			}
		} catch (OutOfMemoryError e) {
			emergencyReserve = null;
			Log.err("Failed to allocate emergency reserve", e);
		}
	}

	private static void installUncaughtExceptionHandler() {
		previousUncaughtHandler = Thread.getDefaultUncaughtExceptionHandler();
		Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
			if(isOutOfMemory(throwable)) triggerEmergency("Uncaught OutOfMemoryError in thread " + thread.getName(), throwable);

			if(previousUncaughtHandler != null && previousUncaughtHandler != Thread.getDefaultUncaughtExceptionHandler()) {
				previousUncaughtHandler.uncaughtException(thread, throwable);
			} else {
				Log.err("Uncaught exception in thread " + thread.getName(), throwable);
			}
		});
	}

	private static void installPoolThresholds() {
		try {
			MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
			if(memoryBean instanceof NotificationEmitter emitter) {
				NotificationListener listener = (notification, handback) -> {
					String type = notification.getType();
					if(MemoryNotificationInfo.MEMORY_COLLECTION_THRESHOLD_EXCEEDED.equals(type)) {
						collectionThresholdExceeded = true;
						Thread t = monitorThread;
						if(t != null) t.interrupt();
					}
				};
				emitter.addNotificationListener(listener, null, null);
			}

			float thresholdRatio = Math.max(0.5f, Math.min(0.98f, MemoryGuardConfig.warningThreshold));
			for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
				if(pool.getType() != MemoryType.HEAP || !pool.isCollectionUsageThresholdSupported()) continue;
				MemoryUsage usage = pool.getUsage();
				if(usage == null || usage.getMax() <= 0) continue;
				long thresholdBytes = (long) (usage.getMax() * thresholdRatio);
				if(thresholdBytes > 0 && thresholdBytes < usage.getMax()) {
					pool.setCollectionUsageThreshold(thresholdBytes);
				}
			}
		} catch (Throwable t) {
			Log.err("Could not configure JMX pool thresholds", t);
		}
	}

	private static void startMonitorThread() {
		monitorThread = Threads.daemon("memory-guard", () -> {
			MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
			long prevGcTimeMs = totalGcTimeMs();
			long prevCheckNs = System.nanoTime();
			int highChecks = 0;

			while (!triggered.get() && !Thread.currentThread().isInterrupted()) {
				long intervalMs = Math.max(500L, MemoryGuardConfig.checkIntervalMs);
				try {
					Thread.sleep(intervalMs);
				} catch (InterruptedException e) {
					if(!collectionThresholdExceeded) break;
				}

				if(triggered.get()) break;

				try {
					long nowNs = System.nanoTime();
					long elapsedMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(nowNs - prevCheckNs));
					prevCheckNs = nowNs;

					long gcTimeMs = totalGcTimeMs();
					long gcDeltaMs = Math.max(0L, gcTimeMs - prevGcTimeMs);
					prevGcTimeMs = gcTimeMs;
					double gcRatio = (double) gcDeltaMs / elapsedMs;

					MemoryUsage heap = memoryBean.getHeapMemoryUsage();
					long used = heap.getUsed();
					long max = heap.getMax() > 0 ? heap.getMax() : Runtime.getRuntime().maxMemory();
					double ratio = max > 0 ? (double) used / max : 0.0;

					if(collectionThresholdExceeded) {
						collectionThresholdExceeded = false;
						if(ratio >= MemoryGuardConfig.warningThreshold) {
							triggerEmergency(String.format(Locale.ROOT,
									"Post-GC heap usage exceeded threshold: %.1f%% (%.1f / %.1f MB)",
									ratio * 100.0, used / mb, max / mb), null);
							break;
						}
					}

					if(ratio >= MemoryGuardConfig.criticalThreshold) {
						triggerEmergency(String.format(Locale.ROOT,
								"Critical heap usage: %.1f%% (%.1f / %.1f MB)",
								ratio * 100.0, used / mb, max / mb), null);
						break;
					}

					if(ratio >= MemoryGuardConfig.warningThreshold && gcRatio >= MemoryGuardConfig.gcThrashThreshold) {
						triggerEmergency(String.format(Locale.ROOT,
								"GC thrashing under high heap: heap=%.1f%% (%.1f / %.1f MB), GC=%.0f%%",
								ratio * 100.0, used / mb, max / mb, gcRatio * 100.0), null);
						break;
					}

					if(ratio >= MemoryGuardConfig.warningThreshold) {
						highChecks++;
						int required = Math.max(1, MemoryGuardConfig.consecutiveChecks);
						if(highChecks >= required) {
							triggerEmergency(String.format(Locale.ROOT,
									"Sustained high heap usage (%d checks): %.1f%% (%.1f / %.1f MB)",
									highChecks, ratio * 100.0, used / mb, max / mb), null);
							break;
						}
					} else {
						highChecks = 0;
					}
				} catch (OutOfMemoryError oom) {
					triggerEmergency("OutOfMemoryError in memory-guard monitor", oom);
					break;
				} catch (Throwable t) {
					Log.err("Monitor check failed", t);
				}
			}
		});
	}

	private static long totalGcTimeMs() {
		long total = 0;
		List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
		for (int i = 0; i < gcBeans.size(); i++) {
			long t = gcBeans.get(i).getCollectionTime();
			if(t > 0) total += t;
		}
		return total;
	}

	public static boolean isOutOfMemory(@Nullable Throwable throwable) {
		Throwable current = throwable;
		int depth = 0;
		while (current != null && depth < 16) {
			if(current instanceof OutOfMemoryError) return true;
			current = current.getCause();
			depth++;
		}
		return false;
	}

	/**
	 * Saves world, active event states, and plugin data so the next startup
	 * automatically restores the session via {@link #tryAutoRecover()}.
	 */
	public static boolean saveForRestart(String reason) {
		String timestamp = fileTimeFormat.format(Instant.now());
		return saveAllState(reason, timestamp);
	}

	/**
	 * Executes the emergency OOM sequence once: frees ballast, writes diagnostic report,
	 * saves map + event states + plugin data, notifies Telegram, and exits.
	 */
	public static void triggerEmergency(String reason, @Nullable Throwable cause) {
		if(!triggered.compareAndSet(false, true)) return;

		// Free reserved ballast first so diagnostics, saving, and notifications have heap headroom
		emergencyReserve = null;

		String timestamp = fileTimeFormat.format(Instant.now());
		Log.err("Emergency triggered: @", reason);
		if(cause != null) Log.err(cause);

		MemorySnapshot snapshot = safeSnapshot();
		String report = buildDiagnosticsReport(reason, cause, snapshot);
		Fi reportFile = writeReportFile(timestamp, report);

		boolean savedWorld = saveAllState(reason, timestamp);
		notifyTelegram(reason, snapshot, savedWorld, reportFile);

		try {
			Thread.sleep(1500);
		} catch (InterruptedException ignored) {
		}

		kickPlayersAndExit();
	}

	private static @Nullable MemorySnapshot safeSnapshot() {
		try {
			return MemoryProfiler.snapshot(30, false);
		} catch (Throwable t) {
			return null;
		}
	}

	static String buildDiagnosticsReport(String reason, @Nullable Throwable cause, @Nullable MemorySnapshot snapshot) {
		StringBuilder sb = new StringBuilder(4096);
		sb.append("=== OOM / MemoryGuard Emergency Report ===\n");
		sb.append("Timestamp: ").append(Instant.now()).append('\n');
		sb.append("UptimeMs: ").append(ManagementFactory.getRuntimeMXBean().getUptime()).append('\n');
		sb.append("Reason: ").append(reason).append('\n');

		if(cause != null) {
			sb.append("\n=== Cause ===\n");
			StringWriter sw = new StringWriter();
			cause.printStackTrace(new PrintWriter(sw));
			sb.append(sw).append('\n');
		}

		sb.append("\n=== Game State ===\n");
		appendGameState(sb);

		sb.append("\n=== JVM Memory ===\n");
		appendMemoryStats(sb, snapshot);

		if(snapshot != null && snapshot.histogram != null) {
			sb.append("\n=== Class Histogram (top ").append(snapshot.histogram.length).append(") ===\n");
			for (ClassHistogramEntry e : snapshot.histogram) {
				sb.append(String.format(Locale.ROOT, "%4d: %10d %12d  %s%n",
						e.rank, e.instances, e.bytes, e.className));
			}
			sb.append(String.format(Locale.ROOT, "Total %10d %12d%n", snapshot.totalInstances, snapshot.totalBytes));
		} else if(snapshot != null && snapshot.histogramError != null) {
			sb.append("\n=== Class Histogram Error ===\n").append(snapshot.histogramError).append('\n');
		}

		sb.append("\n=== Threads ===\n");
		appendThreads(sb);

		return sb.toString();
	}

	private static void appendGameState(StringBuilder sb) {
		try {
			if(Vars.state == null) {
				sb.append("Vars.state: null\n");
				return;
			}
			sb.append("State: ").append(Vars.state.getState()).append('\n');
			sb.append("Map: ").append(Vars.state.map != null ? Vars.state.map.plainName() : "none").append('\n');
			sb.append("MapSlot: ").append(MapsManager.current != null ? MapsManager.current.id + " (" + MapsManager.current.name() + ")" : "none").append('\n');
			sb.append("Wave: ").append(Vars.state.wave).append('\n');
			sb.append("Tick: ").append(Vars.state.tick).append('\n');
			if(Core.graphics != null) {
				sb.append("TPS: ").append(Core.graphics.getFramesPerSecond()).append('\n');
			}
			sb.append("Players: ").append(Groups.player.size()).append('\n');
			sb.append("Units: ").append(Groups.unit.size()).append('\n');
			sb.append("Buildings: ").append(Groups.build.size()).append('\n');
			sb.append("Bullets: ").append(Groups.bullet.size()).append('\n');

			if(Groups.player.size() > 0) {
				sb.append("Online players: ");
				Seq<String> names = new Seq<>();
				Groups.player.each(p -> names.add(p.plainName()));
				sb.append(names.toString(", ")).append('\n');
			}

			sb.append("Active events: ");
			if(ServerEventsManager.activeEvents.isEmpty()) {
				sb.append("none\n");
			} else {
				Seq<String> evNames = new Seq<>();
				for (int i = 0; i < ServerEventsManager.activeEvents.size; i++) {
					ServerEvent ev = ServerEventsManager.activeEvents.get(i);
					evNames.add(ev.name + (ev.isRunning() ? "(running)" : "(idle)"));
				}
				sb.append(evNames.toString(", ")).append('\n');
			}
		} catch (Throwable t) {
			sb.append("Failed to read game state: ").append(t).append('\n');
		}
	}

	private static void appendMemoryStats(StringBuilder sb, @Nullable MemorySnapshot snapshot) {
		try {
			MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
			MemoryUsage heap = memoryBean.getHeapMemoryUsage();
			MemoryUsage nonHeap = memoryBean.getNonHeapMemoryUsage();
			sb.append(String.format(Locale.ROOT, "Heap: used=%.2f MB, committed=%.2f MB, max=%.2f MB%n",
					heap.getUsed() / mb, heap.getCommitted() / mb, heap.getMax() / mb));
			sb.append(String.format(Locale.ROOT, "Non-Heap: used=%.2f MB, committed=%.2f MB, max=%.2f MB%n",
					nonHeap.getUsed() / mb, nonHeap.getCommitted() / mb, nonHeap.getMax() / mb));

			for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
				MemoryUsage u = pool.getUsage();
				if(u == null) continue;
				sb.append(String.format(Locale.ROOT, "Pool [%s] (%s): used=%.2f MB, committed=%.2f MB, max=%.2f MB%n",
						pool.getName(), pool.getType(), u.getUsed() / mb, u.getCommitted() / mb, u.getMax() / mb));
			}

			for (BufferPoolMXBean b : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
				sb.append(String.format(Locale.ROOT, "Buffer [%s]: count=%d, used=%.2f MB, capacity=%.2f MB%n",
						b.getName(), b.getCount(), b.getMemoryUsed() / mb, b.getTotalCapacity() / mb));
			}

			for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
				sb.append(String.format(Locale.ROOT, "GC [%s]: collections=%d, time=%d ms%n",
						gc.getName(), gc.getCollectionCount(), gc.getCollectionTime()));
			}
		} catch (Throwable t) {
			sb.append("Failed to read memory stats: ").append(t).append('\n');
		}
	}

	private static void appendThreads(StringBuilder sb) {
		try {
			Map<Thread, StackTraceElement[]> traces = Thread.getAllStackTraces();
			for (Map.Entry<Thread, StackTraceElement[]> entry : traces.entrySet()) {
				Thread t = entry.getKey();
				StackTraceElement[] stack = entry.getValue();
				sb.append(String.format(Locale.ROOT, "\"%s\" [%s]%s%n",
						t.getName(), t.getState(), t.isDaemon() ? " daemon" : ""));
				int limit = Math.min(stack.length, 8);
				for (int i = 0; i < limit; i++) {
					sb.append("\tat ").append(stack[i]).append('\n');
				}
			}
		} catch (Throwable t) {
			sb.append("Failed to capture thread dump: ").append(t).append('\n');
		}
	}

	private static @Nullable Fi writeReportFile(String timestamp, String report) {
		try {
			if(Vars.dataDirectory == null) return null;
			Fi dir = Vars.dataDirectory.child("oom-reports");
			dir.mkdirs();
			Fi file = dir.child("oom-" + timestamp + ".txt");
			file.writeString(report, false);
			return file;
		} catch (Throwable t) {
			Log.err("Failed to write OOM report", t);
			return null;
		}
	}

	private static boolean saveAllState(String reason, String timestamp) {
		AtomicBoolean saved = new AtomicBoolean(false);
		Runnable task = () -> {
			try {
				if(Vars.state != null && Vars.state.isGame() && Vars.saveDirectory != null) {
					Fi saveFile = recoverySaveFile();
					saveFile.parent().mkdirs();
					SaveIO.save(saveFile);

					Jval meta = Jval.newObject();
					meta.put("timestamp", timestamp);
					meta.put("reason", reason);
					meta.put("mapName", Vars.state.map != null ? Vars.state.map.plainName() : "");
					meta.put("mapSlotId", MapsManager.current != null ? MapsManager.current.id : -1);
					meta.put("wave", Vars.state.wave);
					meta.put("players", Groups.player.size());
					meta.put("events", ServerEventsManager.collectRecoveryData());

					recoveryMetaFile().writeString(meta.toString(Jformat.formatted), false);
					saved.set(true);
				}
			} catch (Throwable t) {
				Log.err("Failed to save world/events on OOM", t);
			}

			try {
				PlayersData.save();
			} catch (Throwable t) {
				Log.err("Failed to save PlayersData", t);
			}
			try {
				if(Vars.netServer != null && Vars.netServer.admins != null) {
					Vars.netServer.admins.save();
				}
			} catch (Throwable t) {
				Log.err("Failed to save admins", t);
			}
			try {
				if(Core.settings != null) {
					Core.settings.forceSave();
				}
			} catch (Throwable t) {
				Log.err("Failed to save Core.settings", t);
			}
		};

		if(Core.app == null || Thread.currentThread() == mainThread) {
			task.run();
		} else {
			CountDownLatch latch = new CountDownLatch(1);
			Core.app.post(() -> {
				try {
					task.run();
				} finally {
					latch.countDown();
				}
			});
			try {
				if(!latch.await(saveTimeoutSeconds, TimeUnit.SECONDS)) {
					Log.err("Main thread save timed out after @s", saveTimeoutSeconds);
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		return saved.get();
	}

	private static void notifyTelegram(String reason, @Nullable MemorySnapshot snapshot, boolean savedWorld, @Nullable Fi reportFile) {
		try {
			StringBuilder msg = new StringBuilder();
			msg.append("<b>[MemoryGuard] Emergency OOM Shutdown</b>\n");
			msg.append("<b>Reason:</b> <code>").append(TelegramBot.strip(reason)).append("</code>\n");
			if(Vars.state != null && Vars.state.isGame()) {
				String mapName = Vars.state.map != null ? TelegramBot.strip(Vars.state.map.plainName()) : "unknown";
				msg.append("<b>Map:</b> <code>").append(mapName).append("</code> (wave ").append(Vars.state.wave).append(")\n");
				msg.append("<b>Entities:</b> players=").append(Groups.player.size())
						.append(", units=").append(Groups.unit.size())
						.append(", builds=").append(Groups.build.size())
						.append(", bullets=").append(Groups.bullet.size()).append('\n');
			}
			msg.append("<b>Recovery save:</b> ").append(savedWorld ? "OK" : "FAILED / NO GAME").append('\n');
			if(reportFile != null) {
				msg.append("<b>Report:</b> <code>").append(reportFile.name()).append("</code>\n");
			}
			if(snapshot != null && snapshot.histogram != null && snapshot.histogram.length > 0) {
				msg.append("<b>Top classes:</b>\n");
				int count = Math.min(5, snapshot.histogram.length);
				for (int i = 0; i < count; i++) {
					ClassHistogramEntry e = snapshot.histogram[i];
					msg.append(String.format(Locale.ROOT, "• <code>%s</code>: %.1f MB (%d)\n",
							TelegramBot.strip(e.className), e.bytes / mb, e.instances));
				}
			}
			Bots.notify(NotifyTag.serverInfo, msg.toString());
		} catch (Throwable t) {
			Log.err("Failed to send Telegram notification", t);
		}
	}

	private static void kickPlayersAndExit() {
		Runnable kickTask = () -> {
			try {
				if(Groups.player != null) {
					Groups.player.each(p -> p.kick(KickReason.serverRestarting));
				}
			} catch (Throwable ignored) {
			}
		};

		if(Core.app != null && Thread.currentThread() != mainThread) {
			CountDownLatch latch = new CountDownLatch(1);
			Core.app.post(() -> {
				try {
					kickTask.run();
				} finally {
					latch.countDown();
				}
			});
			try {
				latch.await(2, TimeUnit.SECONDS);
			} catch (InterruptedException ignored) {
			}
		} else {
			kickTask.run();
		}

		System.exit(MemoryGuardConfig.exitCode);
	}

	/**
	 * Restores the last OOM recovery save on server startup if present and valid.
	 */
	public static void tryAutoRecover() {
		if(!MemoryGuardConfig.autoRecover) return;
		if(Vars.saveDirectory == null) return;

		Fi saveFile = recoverySaveFile();
		Fi metaFile = recoveryMetaFile();
		if(!saveFile.exists()) return;

		if(!SaveIO.isSaveValid(saveFile)) {
			Log.err("Recovery save exists but is invalid, skipping: @", saveFile.absolutePath());
			return;
		}

		// Archive before loading so a corrupt/crashing save cannot cause an infinite restart loop
		Fi lastSave = Vars.saveDirectory.child("oom-recovery.last.msav");
		Fi lastMeta = Vars.saveDirectory.child("oom-recovery.last.json");
		saveFile.moveTo(lastSave);

		Jval meta = null;
		if(metaFile.exists()) {
			try {
				meta = Jval.read(metaFile.readString());
			} catch (Throwable t) {
				Log.err("Failed to parse recovery metadata", t);
			}
			metaFile.moveTo(lastMeta);
		}

		if(meta != null) {
			int mapSlotId = meta.getInt("mapSlotId", -1);
			String mapName = meta.getString("mapName", "");
			MapSlot slot = findMapSlot(mapSlotId, mapName);
			if(slot != null) {
				MapsManager.current = slot;
			}
			if(meta.has("events")) {
				ServerEventsManager.setPendingRecovery(meta.get("events"));
			}
		}

		try {
			if(!Vars.net.server()) {
				Vars.netServer.openServer();
			}
			SaveIO.load(lastSave);
			Vars.state.rules.sector = null;
			Vars.state.set(State.playing);
			String restoredMap = Vars.state.map != null ? Vars.state.map.plainName() : "unknown";
			String reason = meta != null ? meta.getString("reason", "") : "";
			Log.info("[lime]Auto-recovered map '@' at wave @ (@)", restoredMap, Vars.state.wave, reason);
			Bots.notify(NotifyTag.serverInfo, Strings.format(
					"<b>[MemoryGuard]</b> Server restored: <code>@</code> (wave @)@",
					TelegramBot.strip(restoredMap), Vars.state.wave,
					reason.isEmpty() ? "" : " — <code>" + TelegramBot.strip(reason) + "</code>"));
		} catch (Throwable t) {
			Log.err("Failed to auto-recover save", t);
			ServerEventsManager.resetAfterFailedLoad();
			Vars.state.set(State.menu);
			Bots.notify(NotifyTag.serverInfo, "<b>[MemoryGuard]</b> Failed to auto-recover save: <code>"
					+ TelegramBot.strip(String.valueOf(t.getMessage())) + "</code>");
			try {
				mindustry.maps.Map fallback = Vars.maps.getNextMap(Gamemode.survival, null);
				if(fallback != null) {
					Vars.world.loadMap(fallback);
					Vars.state.set(State.playing);
				}
			} catch (Throwable fallbackErr) {
				Log.err("Failed to load fallback map after failed recovery", fallbackErr);
			}
		}
	}

	static @Nullable MapSlot findMapSlot(int mapSlotId, String mapName) {
		if(mapSlotId >= 0) {
			for (int i = 0; i < MapsManager.maps.size; i++) {
				MapSlot s = MapsManager.maps.get(i);
				if(s.id == mapSlotId) return s;
			}
		}
		if(mapName != null && !mapName.isEmpty()) {
			for (int i = 0; i < MapsManager.maps.size; i++) {
				MapSlot s = MapsManager.maps.get(i);
				if(mapName.equals(s.name())) return s;
			}
		}
		return null;
	}

	public static Fi recoverySaveFile() {
		return Vars.saveDirectory.child("oom-recovery.msav");
	}

	public static Fi recoveryMetaFile() {
		return Vars.saveDirectory.child("oom-recovery.json");
	}
}
