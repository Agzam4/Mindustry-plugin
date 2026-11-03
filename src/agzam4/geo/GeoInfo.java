package agzam4.geo;

import java.util.Map;

import agzam4proc.apt.api.ApiAnnotations.Type;

/**
 * Geo/ASN information resolved from a local MMDB database
 */
@Type
public class GeoInfo {

	public String countryCode;
	public String country;
	public String region;
	public String district;
	public String city;
	public String timezone;
	public String postcode;

	public Integer asn;
	public String asnOrganization;

	public Float latitude;
	public Float longitude;

	/** Raw normalized fields from database, used by the bot criterion */
	public transient Map<?, ?> raw;

	public boolean isEmpty() {
		return countryCode == null && country == null && region == null && district == null && city == null
				&& timezone == null && postcode == null && asn == null && asnOrganization == null
				&& latitude == null && longitude == null;
	}

	@Override
	public String toString() {
		StringBuilder sb = new StringBuilder();
		if (asn != null) {
			sb.append("AS").append(asn);
			if (asnOrganization != null) sb.append(' ').append(asnOrganization);
		}
		if (countryCode != null) {
			if (sb.length() > 0) sb.append(", ");
			sb.append(countryCode);
			if (country != null) sb.append(" (").append(country).append(')');
		}
		if (city != null || region != null) {
			if (sb.length() > 0) sb.append(", ");
			if (region != null) sb.append(region);
			if (region != null && city != null) sb.append(", ");
			if (city != null) sb.append(city);
		}
		return sb.toString();
	}
}
