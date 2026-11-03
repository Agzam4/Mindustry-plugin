package agzam4.geo;

import java.util.Locale;

import agzam4proc.lib.ConfigSerializable;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.serialization.Jval;

public class GeoRule implements ConfigSerializable {

	public String name = "";
	public boolean enabled = true;
	public GeoAction action = GeoAction.botlist;

	public Seq<String> countries = new Seq<>();
	public Seq<String> org = new Seq<>();
	public Seq<String> asn = new Seq<>();

	/** "any" or "all" matching within this rule */
	public String match = "any";

	private transient ObjectSet<String> countrySet;
	private transient Seq<String> orgSubstrings;
	private transient Seq<int[]> parsedAsnRanges;

	public GeoRule() {
	}

	public GeoRule(String name, GeoAction action) {
		this.name = name;
		this.action = action;
	}

	public void compile() {
		if (!countries.isEmpty()) {
			countrySet = new ObjectSet<>(countries.size);
			for (int i = 0; i < countries.size; i++) {
				countrySet.add(countries.get(i).trim().toUpperCase(Locale.ROOT));
			}
		} else {
			countrySet = null;
		}

		if (!org.isEmpty()) {
			orgSubstrings = new Seq<>(org.size);
			for (int i = 0; i < org.size; i++) {
				orgSubstrings.add(org.get(i).trim().toLowerCase(Locale.ROOT));
			}
		} else {
			orgSubstrings = null;
		}

		if (!asn.isEmpty()) {
			parsedAsnRanges = new Seq<>(asn.size);
			for (int i = 0; i < asn.size; i++) {
				String item = asn.get(i).trim();
				if (item.contains("..")) {
					String[] parts = item.split("\\.\\.");
					try {
						int min = Integer.parseInt(parts[0].trim());
						int max = Integer.parseInt(parts[1].trim());
						parsedAsnRanges.add(new int[]{Math.min(min, max), Math.max(min, max)});
					} catch (NumberFormatException ignored) {}
				} else {
					try {
						int val = Integer.parseInt(item);
						parsedAsnRanges.add(new int[]{val, val});
					} catch (NumberFormatException ignored) {}
				}
			}
		} else {
			parsedAsnRanges = null;
		}
	}

	public boolean matches(GeoInfo info) {
		if (info == null) return false;
		if (countrySet == null && orgSubstrings == null && parsedAsnRanges == null) {
			compile();
		}

		boolean hasCountries = countrySet != null && !countrySet.isEmpty();
		boolean hasOrg = orgSubstrings != null && !orgSubstrings.isEmpty();
		boolean hasAsn = parsedAsnRanges != null && !parsedAsnRanges.isEmpty();

		if (!hasCountries && !hasOrg && !hasAsn) return false;

		boolean matchAll = "all".equalsIgnoreCase(match);

		boolean countryMatched = false;
		if (hasCountries) {
			String code = info.countryCode != null ? info.countryCode.toUpperCase(Locale.ROOT) : null;
			countryMatched = code != null && countrySet.contains(code);
			if (matchAll && !countryMatched) return false;
			if (!matchAll && countryMatched) return true;
		}

		boolean asnMatched = false;
		if (hasAsn) {
			if (info.asn != null) {
				int target = info.asn;
				for (int i = 0; i < parsedAsnRanges.size; i++) {
					int[] range = parsedAsnRanges.get(i);
					if (target >= range[0] && target <= range[1]) {
						asnMatched = true;
						break;
					}
				}
			}
			if (matchAll && !asnMatched) return false;
			if (!matchAll && asnMatched) return true;
		}

		boolean orgMatched = false;
		if (hasOrg) {
			if (info.asnOrganization != null) {
				String targetOrg = info.asnOrganization.toLowerCase(Locale.ROOT);
				for (int i = 0; i < orgSubstrings.size; i++) {
					if (targetOrg.contains(orgSubstrings.get(i))) {
						orgMatched = true;
						break;
					}
				}
			}
			if (matchAll && !orgMatched) return false;
			if (!matchAll && orgMatched) return true;
		}

		return matchAll ? (countryMatched || !hasCountries) && (asnMatched || !hasAsn) && (orgMatched || !hasOrg) : false;
	}

	@Override
	public void read(Jval jval) {
		if (jval == null || !jval.isObject()) return;
		name = jval.getString("name", "");
		enabled = jval.getBool("enabled", true);
		String actionStr = jval.getString("action", "botlist");
		try {
			action = GeoAction.valueOf(actionStr.toLowerCase(Locale.ROOT));
		} catch (Exception e) {
			action = GeoAction.botlist;
		}
		match = jval.getString("match", "any");

		countries.clear();
		if (jval.has("countries")) {
			for (var item : jval.get("countries").asArray()) {
				countries.add(item.asString());
			}
		}

		org.clear();
		if (jval.has("org")) {
			for (var item : jval.get("org").asArray()) {
				org.add(item.asString());
			}
		}

		asn.clear();
		if (jval.has("asn")) {
			for (var item : jval.get("asn").asArray()) {
				asn.add(item.isNumber() ? String.valueOf(item.asInt()) : item.asString());
			}
		}

		compile();
	}

	@Override
	public Jval write() {
		var j = Jval.newObject();
		j.put("name", name);
		j.put("enabled", enabled);
		j.put("action", action.name());
		if (!"any".equalsIgnoreCase(match)) {
			j.put("match", match);
		}

		if (!countries.isEmpty()) {
			var arr = Jval.newArray();
			for (int i = 0; i < countries.size; i++) arr.add(countries.get(i));
			j.put("countries", arr);
		}

		if (!org.isEmpty()) {
			var arr = Jval.newArray();
			for (int i = 0; i < org.size; i++) arr.add(org.get(i));
			j.put("org", arr);
		}

		if (!asn.isEmpty()) {
			var arr = Jval.newArray();
			for (int i = 0; i < asn.size; i++) {
				String s = asn.get(i);
				if (!s.contains("..")) {
					try {
						arr.add(Integer.parseInt(s));
						continue;
					} catch (NumberFormatException ignored) {}
				}
				arr.add(s);
			}
			j.put("asn", arr);
		}

		return j;
	}
}
