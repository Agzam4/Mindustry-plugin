package agzam4.moderation;

import agzam4proc.apt.config.ConfigAnnotations.Config;
import agzam4proc.apt.config.ConfigAnnotations.NotBlank;
import agzam4proc.apt.config.ConfigAnnotations.Range;
import agzam4proc.apt.config.ConfigAnnotations.Unit;

@Config("captcha")
public class CaptchaConfigSpec {

	/** Enable image captcha verification for bot-listed IPs (when false, bots are simply disabled and muted) */
	public static boolean enabled = true;

	/** Show captcha when player total playtime (minutes) is less than this value */
	@Range("0..100000")
	@Unit("minutes")
	public static int minPlaytimeMinutes = 30;

	/** Show captcha when player join count (timesJoined) is less than this value */
	@Range("0..10000")
	public static int minJoinTimes = 5;

	/** Number of characters in the generated captcha code */
	@Range("3..10")
	public static int codeLength = 5;

	/** Maximum failed attempts before kicking the player */
	@Range("1..20")
	public static int maxAttempts = 5;

	/** Minimum interval between captcha attempts in seconds */
	@Range("0..30")
	@Unit("seconds")
	public static int attemptCooldownSeconds = 2;

	/** Temporary ban duration in minutes when kicking after exhausting attempts (0 = kick without ban) */
	@Range("0..1440")
	@Unit("minutes")
	public static int kickBanMinutes = 0;

	/** Generated captcha image width in pixels */
	@Range("120..600")
	public static int imageWidth = 240;

	/** Generated captcha image height in pixels */
	@Range("50..300")
	public static int imageHeight = 90;

	/** Allowed characters for captcha generation */
	@NotBlank
	public static String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

	/** Whether captcha comparison is case-sensitive */
	public static boolean caseSensitive = false;
}
