package agzam4.arts;

import agzam4proc.apt.config.ConfigAnnotations.Config;

@Config("arts")
public class ArtsConfigSpec {

	/** Enable art moderation*/
	public static boolean enabled = true;

	/** Maximum number of blocks in a single group (protection against gigantic structures) */
	public static int maxElements = 512;

	/** Maximum number of instructions processed by the processor program */
	public static int maxProgramInstructions = 1000;

	/** Minimize draw calls in the program so that the processor can be considered the source of the art */
	public static int minDraws = 1;

	/** Minimum number of blocks (sorters/lamps) in pixel art */
	public static int minPixelBlocks = 20;

	/** Ticks of silence following the last change, before the art enters the queue */
	public static int quietTicks = 90;

	/** Maximum wait ticks (while the player continues to change the same piece of art) */
	public static int maxWaitTicks = 15 * 60;

	/** Incremental grouping steps per tick (group processing is spread across ticks) */
	public static int groupingStepsPerTick = 50;

	/** Ticks occurring between data verifications for known canvases (the canvas changes without triggering events—it is rendered by processors) */
	public static int canvasRefreshTicks = 60;

	/** Maximum number of items queued per tick */
	public static int maxArtsPerTick = 8;

	/** SQLite file with art metadata and snapshots (inside the arts directory) */
	public static String database = "arts.db";

	/** Hamming distance threshold for pHash (0..64): <= threshold is considered visually similar */
	public static int pHashThreshold = 10;

	/** Block the re-creation of rejected artifacts (processor routines for rejected artifacts) */
	public static boolean blockRejected = true;

	/** Verify the entire group of preview plans as a single piece of art */
	public static boolean groupCheck = true;

	/** Debug logging for arts */
	public static boolean debug = false;
}
