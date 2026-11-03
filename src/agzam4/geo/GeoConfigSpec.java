package agzam4.geo;

import agzam4proc.apt.config.ConfigAnnotations.Config;

@Config("geo")
public class GeoConfigSpec {

	/**
	 * MMDB database URLs, one URL per line.
	 * Supports templates in {} or @ form: yyyy, yy, mm, dd, HH, MM, ss, epoch, timestamp (UTC),
	 * offsets are allowed, for example {yyyy-1}.
	 */
	public static String databaseUrls = "";

	/** Database update interval in minutes, 0 disables periodic updates */
	public static int updateIntervalMinutes = 24*60;

	/** Download the database again even if the resolved URL did not change (uses ETag/Last-Modified when possible) */
	public static boolean updateSameUrl = false;

	/**
	 * Bot criterion: simple conditions "field operator value", separated by ';' or new lines.
	 * Operators: = == != ~= ~ !~ !~= > < >= <= in "not in". Example: country == RU; asn in 13335,15169
	 */
	public static String botCriterion = "";

	/** How to combine bot criterion conditions: "any" or "all" */
	public static String botCriterionMode = "any";

	/** Treat an IP that matches the bot criterion as botlisted (join restrictions, kicks) */
	public static boolean botCriterionInBotlist = true;

	/** Download timeout in seconds */
	public static int downloadTimeoutSeconds = 90;

}
