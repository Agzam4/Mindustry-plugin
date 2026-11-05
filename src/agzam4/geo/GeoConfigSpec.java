package agzam4.geo;

import agzam4proc.apt.config.ConfigAnnotations.Config;
import agzam4proc.apt.config.ConfigAnnotations.NotBlank;
import agzam4proc.apt.config.ConfigAnnotations.NotEmpty;
import agzam4proc.apt.config.ConfigAnnotations.Range;
import agzam4proc.apt.config.ConfigAnnotations.Unit;
import arc.struct.Seq;

@Config("geo")
public class GeoConfigSpec {

	/**
	 * MMDB database URLs, one URL per line.
	 * Supports templates in {} or @ form: yyyy, yy, mm, dd, HH, MM, ss, epoch, timestamp (UTC),
	 * offsets are allowed, for example {yyyy-1}. Example provider:
	 * https://github.com/sapics/ip-location-db
	 */
	@NotBlank
	public static String databaseUrls = "https://github.com/sapics/ip-location-db/releases/download/latest/origin-asn-ipv4.mmdb";

	/** Database update interval in minutes, 0 disables periodic updates */
	@Range("0..1440")
	@Unit("minutes")
	public static int updateIntervalMinutes = 24*60;

	/** Download the database again even if the resolved URL did not change (uses ETag/Last-Modified when possible) */
	public static boolean updateSameUrl = false;

	/** Treat an IP that matches the bot rules as botlisted (join restrictions, kicks) */
	public static boolean botCriterionInBotlist = true;

	/** Download timeout in seconds */
	@Range("1..300")
	@Unit("seconds")
	public static int downloadTimeoutSeconds = 90;

	/** Ordered chain of geo rules (first match wins: pass or botlist) */
	@NotEmpty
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
