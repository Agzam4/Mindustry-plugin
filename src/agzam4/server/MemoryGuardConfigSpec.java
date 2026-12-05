package agzam4.server;

import agzam4proc.apt.config.ConfigAnnotations.Config;

@Config("memory-guard")
public class MemoryGuardConfigSpec {

	/** Enables automatic out-of-memory protection and emergency saving */
	public static boolean enabled = true;

	/** Heap/OldGen usage ratio (0.0 - 1.0) at which sustained pressure triggers emergency save */
	public static float warningThreshold = 0.90f;

	/** Heap usage ratio (0.0 - 1.0) at which emergency save triggers immediately */
	public static float criticalThreshold = 0.96f;

	/** Number of consecutive checks above warningThreshold before triggering */
	public static int consecutiveChecks = 3;

	/** Monitoring check interval in milliseconds */
	public static long checkIntervalMs = 2000L;

	/** Emergency memory ballast size in MB (freed right before saving on OOM) */
	public static int reserveMb = 8;

	/** GC CPU time ratio (0.0 - 1.0) combined with warningThreshold to detect GC thrashing */
	public static float gcThrashThreshold = 0.75f;

	/** Process exit code after emergency save (non-zero so systemd/docker restarts the server) */
	public static int exitCode = 1;

	/** Automatically restore the OOM recovery save on server startup */
	public static boolean autoRecover = true;
}
