package agzam4.geo;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import agzam4.utils.Log;
import arc.struct.Seq;

/**
 * Simple "field operator value" bot criterion.
 * Examples: {@code country == RU; asn in 13335,15169; org ~= "(?i)google|amazon"}
 */
public final class BotCriterion {

	private static final Pattern linePattern = Pattern.compile(
			"^\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*(!~=|not\\s+in|!~|~=|>=|<=|==|!=|>|<|=|~|in)\\s*(.*?)\\s*$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern numberPattern = Pattern.compile("^[+-]?(\\d+(\\.\\d*)?|\\.\\d+)$");

	public static final BotCriterion empty = new BotCriterion(new Seq<>(), false);

	private final Seq<Condition> conditions;
	private final boolean all;

	private BotCriterion(Seq<Condition> conditions, boolean all) {
		this.conditions = conditions;
		this.all = all;
	}

	public static BotCriterion parse(String text, String mode) {
		Seq<Condition> conditions = new Seq<>();
		if (text != null) {
			for (String part : text.split("[;\\r\\n]+")) {
				String line = part.trim();
				if (line.isEmpty() || line.startsWith("#")) continue;

				Matcher matcher = linePattern.matcher(line);
				if (!matcher.matches()) {
					Log.warn("[geo] Invalid bot criterion line: @", line);
					continue;
				}
				Condition condition = Condition.of(matcher.group(1), matcher.group(2), unquote(matcher.group(3).trim()), line);
				if (condition != null) conditions.add(condition);
			}
		}
		boolean all = mode != null && "all".equalsIgnoreCase(mode.trim());
		return new BotCriterion(conditions, all);
	}

	public boolean isEmpty() {
		return conditions.isEmpty();
	}

	public boolean matches(GeoInfo info) {
		if (info == null || conditions.isEmpty()) return false;
		for (int i = 0; i < conditions.size; i++) {
			boolean matched = conditions.get(i).matches(info);
			if (all && !matched) return false;
			if (!all && matched) return true;
		}
		return all;
	}

	private static String unquote(String value) {
		if (value.length() < 2) return value;
		char first = value.charAt(0);
		char last = value.charAt(value.length() - 1);
		if (first == last && (first == '"' || first == '\'')) {
			return value.substring(1, value.length() - 1);
		}
		return value;
	}

	private static String normalize(String field) {
		return field.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
	}

	private static Object resolve(GeoInfo info, String field) {
		Object value = switch (normalize(field)) {
			case "asn", "asnumber", "autonomoussystemnumber" -> info.asn;
			case "org", "organization", "asnorg", "asnorganization", "autonomoussystemorganization" -> info.asnOrganization;
			case "country", "isocode" -> info.countryCode != null ? info.countryCode : info.country;
			case "countryname" -> info.country != null ? info.country : info.countryCode;
			case "countrycode", "countryiso", "iso" -> info.countryCode;
			case "region", "state", "state1", "regionname", "subdivision1name" -> info.region;
			case "district", "state2" -> info.district;
			case "city", "cityname" -> info.city;
			case "timezone", "tz" -> info.timezone;
			case "postcode", "postalcode", "zip", "zipcode" -> info.postcode;
			case "lat", "latitude" -> info.latitude;
			case "lon", "lng", "long", "longitude" -> info.longitude;
			default -> null;
		};
		if (value != null) return value;
		if (info.raw == null) return null;
		Object raw = info.raw.get(field);
		if (raw != null) return raw;
		String norm = normalize(field);
		for (var entry : info.raw.entrySet()) {
			if (entry.getKey() != null && normalize(entry.getKey().toString()).equals(norm)) {
				return entry.getValue();
			}
		}
		return null;
	}

	private enum Op {
		eq, neq, match, notMatch, gt, lt, gte, lte, in, notIn;

		static Op of(String raw) {
			String op = raw.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
			return switch (op) {
				case "=", "==" -> eq;
				case "!=" -> neq;
				case "~", "~=" -> match;
				case "!~", "!~=" -> notMatch;
				case ">" -> gt;
				case "<" -> lt;
				case ">=" -> gte;
				case "<=" -> lte;
				case "in" -> in;
				case "not in" -> notIn;
				default -> throw new IllegalArgumentException("Unknown operator: " + raw);
			};
		}
	}

	private static final class Condition {

		final String field;
		final Op op;
		final String value;
		final double number;
		final boolean hasNumber;
		final Seq<String> list;
		final Pattern pattern;

		private Condition(String field, Op op, String value, double number, boolean hasNumber, Seq<String> list, Pattern pattern) {
			this.field = field;
			this.op = op;
			this.value = value;
			this.number = number;
			this.hasNumber = hasNumber;
			this.list = list;
			this.pattern = pattern;
		}

		static Condition of(String field, String rawOp, String value, String line) {
			Op op = Op.of(rawOp);
			boolean hasNumber = numberPattern.matcher(value).matches();
			double number = hasNumber ? Double.parseDouble(value) : Double.NaN;
			Seq<String> list = null;
			Pattern pattern = null;

			if (op == Op.in || op == Op.notIn) {
				String[] parts = value.split(",");
				list = new Seq<>(parts.length);
				for (String part : parts) list.add(unquote(part.trim()));
			}
			if (op == Op.match || op == Op.notMatch) {
				try {
					pattern = Pattern.compile(value);
				} catch (PatternSyntaxException e) {
					Log.warn("[geo] Invalid bot criterion regex: @", line);
					return null;
				}
			}
			return new Condition(field, op, value, number, hasNumber, list, pattern);
		}

		boolean matches(GeoInfo info) {
			Object resolved = resolve(info, field);
			if (resolved == null) return false;

			if (op == Op.eq || op == Op.neq || op == Op.in || op == Op.notIn) {
				boolean equal;
				if (op == Op.in || op == Op.notIn) {
					equal = false;
					for (int i = 0; i < list.size; i++) {
						if (equalsValue(resolved, list.get(i))) {
							equal = true;
							break;
						}
					}
					return op == Op.in ? equal : !equal;
				}
				equal = equalsValue(resolved, value);
				return op == Op.eq ? equal : !equal;
			}

			if (op == Op.match || op == Op.notMatch) {
				if (pattern == null) return false;
				String text = String.valueOf(resolved);
				boolean found = pattern.matcher(text).find();
				return op == Op.match ? found : !found;
			}

			if (!hasNumber || !(resolved instanceof Number numberValue)) return false;
			double actual = numberValue.doubleValue();
			return switch (op) {
				case gt -> actual > number;
				case lt -> actual < number;
				case gte -> actual >= number;
				case lte -> actual <= number;
				default -> false;
			};
		}

		private static boolean equalsValue(Object resolved, String expected) {
			if (resolved instanceof Number numberValue && numberPattern.matcher(expected).matches()) {
				return Double.compare(numberValue.doubleValue(), Double.parseDouble(expected)) == 0;
			}
			return String.valueOf(resolved).trim().equalsIgnoreCase(expected.trim());
		}
	}
}
