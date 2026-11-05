package agzam4.geo;

import java.util.Locale;

import agzam4proc.apt.config.ConfigAnnotations.NotBlank;
import agzam4proc.apt.config.ConfigAnnotations.OneOf;
import arc.struct.ObjectSet;
import arc.struct.Seq;

public class GeoRule {

	public @NotBlank String name = "";
	public boolean enabled = true;
	public GeoAction action = GeoAction.botlist;

	public Seq<String> countries = new Seq<>();
	public Seq<String> org = new Seq<>();
	public Seq<String> asn = new Seq<>();

	/** "any" or "all" matching within this rule */
	public @OneOf({"any", "all"}) String match = "any";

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
}
