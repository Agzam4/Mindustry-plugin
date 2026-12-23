package agzam4.utils;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.management.JMException;
import javax.management.ObjectName;

import agzam4.api.endpoints.ApiServer.BufferPoolInfo;
import agzam4.api.endpoints.ApiServer.ClassHistogramEntry;
import agzam4.api.endpoints.ApiServer.GcInfo;
import agzam4.api.endpoints.ApiServer.MemorySnapshot;
import agzam4.api.endpoints.ApiServer.MemoryUsageInfo;
import arc.Core;

public final class MemoryProfiler {

	private static final int defaultTopLimit = 30;
	private static final int maxTopLimit = 200;
	private static final double mb = 1024.0 * 1024.0;

	private static final Pattern histRowPattern = Pattern.compile(
			"^(\\d+):\\s+(\\d+)\\s+(\\d+)\\s+([^\\s(]+)(?:\\s+\\(([^)]+)\\))?\\s*$");
	private static final Pattern histTotalPattern = Pattern.compile(
			"^Total\\s+(\\d+)\\s+(\\d+)\\s*$");

	private MemoryProfiler() {
	}

	public static MemorySnapshot snapshot(int topLimit, boolean allObjects) {
		return snapshot(topLimit, allObjects, false);
	}

	public static MemorySnapshot snapshot(int topLimit, boolean allObjects, boolean deep) {
		int limit = topLimit <= 0 ? defaultTopLimit : Math.min(topLimit, maxTopLimit);
		MemorySnapshot snap = new MemorySnapshot();
		snap.allObjects = allObjects;
		snap.deep = deep;

		MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
		snap.heap = toUsageInfo("Heap", "HEAP", memoryBean.getHeapMemoryUsage());
		snap.nonHeap = toUsageInfo("Non-Heap", "NON_HEAP", memoryBean.getNonHeapMemoryUsage());

		List<MemoryPoolMXBean> poolBeans = ManagementFactory.getMemoryPoolMXBeans();
		snap.pools = new MemoryUsageInfo[poolBeans.size()];
		for(int i = 0; i < poolBeans.size(); i++) {
			MemoryPoolMXBean p = poolBeans.get(i);
			snap.pools[i] = toUsageInfo(p.getName(), p.getType().name(), p.getUsage());
		}

		List<BufferPoolMXBean> bufferBeans = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class);
		snap.buffers = new BufferPoolInfo[bufferBeans.size()];
		for(int i = 0; i < bufferBeans.size(); i++) {
			BufferPoolMXBean b = bufferBeans.get(i);
			BufferPoolInfo info = new BufferPoolInfo();
			info.name = b.getName();
			info.count = b.getCount();
			info.used = b.getMemoryUsed();
			info.capacity = b.getTotalCapacity();
			snap.buffers[i] = info;
		}

		List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
		snap.gc = new GcInfo[gcBeans.size()];
		for(int i = 0; i < gcBeans.size(); i++) {
			GarbageCollectorMXBean g = gcBeans.get(i);
			GcInfo info = new GcInfo();
			info.name = g.getName();
			info.collections = g.getCollectionCount();
			info.timeMs = g.getCollectionTime();
			snap.gc[i] = info;
		}

		populateClassHistogram(snap, limit, allObjects);
		if(deep) {
			runDeepAnalysis(snap);
		}
		return snap;
	}

	private static void runDeepAnalysis(MemorySnapshot snap) {
		if(Core.app == null) {
			MemoryDeepAnalyzer.analyze(snap);
			return;
		}
		CountDownLatch latch = new CountDownLatch(1);
		AtomicReference<Throwable> errorRef = new AtomicReference<>();
		Core.app.post(() -> {
			try {
				MemoryDeepAnalyzer.analyze(snap);
			} catch(Throwable t) {
				errorRef.set(t);
			} finally {
				latch.countDown();
			}
		});
		try {
			if(!latch.await(15, TimeUnit.SECONDS)) {
				snap.deepError = "Таймаут расширенного анализа (15 с)";
				return;
			}
		} catch(InterruptedException e) {
			Thread.currentThread().interrupt();
			snap.deepError = "Прервано: " + e.getMessage();
			return;
		}
		if(errorRef.get() != null) {
			Throwable t = errorRef.get();
			snap.deepError = t.getClass().getSimpleName() + ": " + t.getMessage();
		}
	}

	public static String report(int topLimit, boolean allObjects) {
		int limit = topLimit <= 0 ? defaultTopLimit : Math.min(topLimit, maxTopLimit);
		MemorySnapshot snap = snapshot(limit, allObjects);
		StringBuilder sb = new StringBuilder(2048);

		sb.append("=== JVM Memory ===\n");
		appendUsage(sb, snap.heap);
		appendUsage(sb, snap.nonHeap);

		if(snap.pools.length > 0) {
			sb.append("\n=== Memory Pools ===\n");
			for(MemoryUsageInfo pool : snap.pools) {
				appendUsage(sb, pool);
			}
		}

		if(snap.buffers.length > 0) {
			sb.append("\n=== Buffer Pools ===\n");
			for(BufferPoolInfo b : snap.buffers) {
				sb.append(String.format(
						Locale.ROOT,
						"%s: count=%d, used=%.2f MB, capacity=%.2f MB%n",
						b.name, b.count, b.used / mb, b.capacity / mb));
			}
		}

		if(snap.gc.length > 0) {
			sb.append("\n=== Garbage Collectors ===\n");
			for(GcInfo g : snap.gc) {
				sb.append(String.format(
						Locale.ROOT,
						"%s: collections=%d, time=%d ms%n",
						g.name, g.collections, g.timeMs));
			}
		}

		sb.append("\n=== Class Histogram (top ").append(limit)
				.append(snap.allObjects ? ", all objects" : ", live objects")
				.append(") ===\n");
		if(snap.histogramError != null) {
			sb.append(snap.histogramError).append('\n');
		} else {
			for(ClassHistogramEntry e : snap.histogram) {
				sb.append(String.format(
						Locale.ROOT,
						"%4d: %10d %12d  %s%s%n",
						e.rank, e.instances, e.bytes, e.className,
						e.module != null ? " (" + e.module + ")" : ""));
			}
			sb.append(String.format(Locale.ROOT, "Total %10d %12d%n", snap.totalInstances, snap.totalBytes));
		}

		return sb.toString();
	}

	private static void populateClassHistogram(MemorySnapshot snap, int limit, boolean allObjects) {
		List<ClassHistogramEntry> entries = new ArrayList<>(limit);
		try {
			ObjectName dcmd = new ObjectName("com.sun.management:type=DiagnosticCommand");
			String[] args = allObjects ? new String[] { "-all" } : new String[0];
			String raw = (String) ManagementFactory.getPlatformMBeanServer().invoke(
					dcmd,
					"gcClassHistogram",
					new Object[] { args },
					new String[] { String[].class.getName() });

			if(raw == null || raw.isEmpty()) {
				snap.histogram = new ClassHistogramEntry[0];
				return;
			}

			for(String line : raw.split("\\R")) {
				String trimmed = line.trim();
				if(trimmed.isEmpty()) continue;

				Matcher row = histRowPattern.matcher(trimmed);
				if(row.matches()) {
					if(entries.size() < limit) {
						ClassHistogramEntry entry = new ClassHistogramEntry();
						entry.rank = Integer.parseInt(row.group(1));
						entry.instances = Long.parseLong(row.group(2));
						entry.bytes = Long.parseLong(row.group(3));
						entry.className = row.group(4);
						entry.module = row.group(5);
						entries.add(entry);
					}
					continue;
				}

				Matcher total = histTotalPattern.matcher(trimmed);
				if(total.matches()) {
					snap.totalInstances = Long.parseLong(total.group(1));
					snap.totalBytes = Long.parseLong(total.group(2));
				}
			}
			snap.histogram = entries.toArray(new ClassHistogramEntry[0]);
		} catch(JMException e) {
			snap.histogram = new ClassHistogramEntry[0];
			snap.histogramError = "Unavailable: " + e.getClass().getSimpleName() + " - " + e.getMessage();
		}
	}

	private static MemoryUsageInfo toUsageInfo(String name, String type, MemoryUsage usage) {
		MemoryUsageInfo info = new MemoryUsageInfo();
		info.name = name;
		info.type = type;
		if(usage != null) {
			info.used = usage.getUsed();
			info.committed = usage.getCommitted();
			info.max = usage.getMax();
		}
		return info;
	}

	private static void appendUsage(StringBuilder sb, MemoryUsageInfo usage) {
		if(usage == null) return;
		String maxStr = usage.max > 0
				? String.format(Locale.ROOT, "%.2f MB", usage.max / mb)
				: "unlimited";
		sb.append(String.format(
				Locale.ROOT,
				"%s: used=%.2f MB, committed=%.2f MB, max=%s%n",
				usage.name,
				usage.used / mb,
				usage.committed / mb,
				maxStr));
	}
}
