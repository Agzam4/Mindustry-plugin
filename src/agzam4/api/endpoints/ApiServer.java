package agzam4.api.endpoints;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import agzam4.admins.Admins;
import agzam4.commands.Permissions;
import agzam4.managers.BotCleanup;
import agzam4.managers.BotCleanup.BotCleanupResult;
import agzam4.utils.MemoryProfiler;
import agzam4gen.api.dependencies.Auth;
import agzam4gen.api.dependencies.BodyParm;
import agzam4proc.apt.api.ApiAnnotations.Post;
import agzam4proc.apt.api.ApiAnnotations.Router;
import agzam4proc.apt.api.ApiAnnotations.Type;
import agzam4proc.apt.api.lib.ApiResponse;
import arc.Core;
import mindustry.Vars;
import mindustry.net.Administration.PlayerInfo;

@Router("/server")
public class ApiServer {

	@Post
	public static String js(@Auth PlayerInfo info, @BodyParm String js) throws ApiResponse {
		if(!Admins.has(info, "js")) throw ApiResponse.forbidden;
		
		AtomicReference<String> resultRef = new AtomicReference<>();
		AtomicReference<Throwable> errorRef = new AtomicReference<>();
		CountDownLatch latch = new CountDownLatch(1);

		Core.app.post(() -> {
			try {
				String res = Vars.mods.getScripts().runConsole(js);
				resultRef.set(res);
			} catch (Throwable t) {
				errorRef.set(t);
			} finally {
				latch.countDown();
			}
		});
		try {
			boolean completed = latch.await(3, TimeUnit.SECONDS);
			if (!completed) {
				throw new ApiResponse("uncompleted due timeout (3 SECONDS)");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new ApiResponse(e.getMessage());
		}

		if (errorRef.get() != null) return "Error: " + errorRef.get().getMessage();
	    return resultRef.get();
	}

	@Post
	public static MemorySnapshot memory(@Auth PlayerInfo info, @BodyParm int top, @BodyParm boolean all, @BodyParm boolean deep) throws ApiResponse {
		if(!Admins.has(info, Permissions.memory)) throw ApiResponse.forbidden;
		return MemoryProfiler.snapshot(top, all, deep);
	}

	@Post
	public static BotCleanupResult botCleanup(
			@Auth PlayerInfo info,
			@BodyParm boolean dryRun,
			@BodyParm boolean requireBotIp,
			@BodyParm int maxPlaytime,
			@BodyParm int maxJoins) throws ApiResponse {
		if(!Admins.has(info, Permissions.botCleanup)) throw ApiResponse.forbidden;
		if(!requireBotIp && maxPlaytime < 0 && maxJoins < 0) {
			throw new ApiResponse("Выберите хотя бы один фильтр");
		}
		return BotCleanup.run(dryRun, requireBotIp, maxPlaytime, maxJoins, true);
	}

	@Type
	public static class MemoryUsageInfo {
		public String name;
		public String type;
		public long used;
		public long committed;
		public long max;
	}

	@Type
	public static class BufferPoolInfo {
		public String name;
		public long count;
		public long used;
		public long capacity;
	}

	@Type
	public static class GcInfo {
		public String name;
		public long collections;
		public long timeMs;
	}

	@Type
	public static class CategoryMemoryEntry {
		public String id;
		public String parentId;
		public String name;
		public String description;
		public long instances;
		public long bytes;
	}

	@Type
	public static class ClassHistogramEntry {
		public int rank;
		public long instances;
		public long bytes;
		public String className;
		public String module;
		public CategoryMemoryEntry[] breakdown;
	}

	@Type
	public static class MemorySnapshot {
		public MemoryUsageInfo heap;
		public MemoryUsageInfo nonHeap;
		public MemoryUsageInfo[] pools;
		public BufferPoolInfo[] buffers;
		public GcInfo[] gc;
		public ClassHistogramEntry[] histogram;
		public long totalInstances;
		public long totalBytes;
		public String histogramError;
		public boolean allObjects;
		public boolean deep;
		public CategoryMemoryEntry[] categories;
		public long deepDurationMs;
		public long deepVisitedObjects;
		public boolean deepTruncated;
		public String deepError;
	}
	
}
