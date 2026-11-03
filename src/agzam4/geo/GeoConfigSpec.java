package agzam4.geo;

import agzam4proc.apt.config.ConfigAnnotations.Config;
import arc.struct.Seq;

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

	/** Treat an IP that matches the bot rules as botlisted (join restrictions, kicks) */
	public static boolean botCriterionInBotlist = true;

	/** Download timeout in seconds */
	public static int downloadTimeoutSeconds = 90;

	/** Ordered chain of geo rules (first match wins: pass or botlist) */
	public static Seq<GeoRule> rules = Seq.with(
			new GeoRule("Datacenter & Cloud Hosting", GeoAction.botlist) {{
				asn.addAll("13335", "15169", "16509");
				org.addAll("DigitalOcean", "Hetzner", "OVH", "Amazon");
				compile();
			}},
			new GeoRule("Anonymous Proxies", GeoAction.botlist) {{
				countries.addAll("A1", "A2");
				compile();
			}}
	);

}
