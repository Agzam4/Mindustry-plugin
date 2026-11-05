package agzam4.config;

import org.junit.Assert;
import org.junit.Test;

import agzam4.geo.GeoAction;
import agzam4.geo.GeoRule;
import agzam4gen.config.GeoConfig;
import arc.util.serialization.Jval;

public class ConfigTest {

	@Test
	public void testRangeClamping() {
		// Test upper bound clamping
		GeoConfig.updateIntervalMinutes(99999);
		Assert.assertEquals(1440, GeoConfig.updateIntervalMinutes);

		// Test lower bound clamping
		GeoConfig.updateIntervalMinutes(-100);
		Assert.assertEquals(0, GeoConfig.updateIntervalMinutes);

		// Test valid value within range
		GeoConfig.updateIntervalMinutes(60);
		Assert.assertEquals(60, GeoConfig.updateIntervalMinutes);

		// Test downloadTimeoutSeconds [1..300]
		GeoConfig.downloadTimeoutSeconds(1000);
		Assert.assertEquals(300, GeoConfig.downloadTimeoutSeconds);

		GeoConfig.downloadTimeoutSeconds(0);
		Assert.assertEquals(1, GeoConfig.downloadTimeoutSeconds);
	}

	@Test
	public void testNotBlankValidation() {
		String original = GeoConfig.databaseUrls;
		Assert.assertNotNull(original);

		// Setting blank should be rejected and original value retained
		GeoConfig.databaseUrls("   ");
		Assert.assertEquals(original, GeoConfig.databaseUrls);

		GeoConfig.databaseUrls("");
		Assert.assertEquals(original, GeoConfig.databaseUrls);

		// Valid URL should succeed
		GeoConfig.databaseUrls("https://example.com/test.mmdb");
		Assert.assertEquals("https://example.com/test.mmdb", GeoConfig.databaseUrls);

		// Restore original
		GeoConfig.databaseUrls(original);
	}

	@Test
	public void testOneOfValidationInNestedClass() {
		// Valid options for match: "any", "all"
		var jvalValid = Jval.newObject();
		jvalValid.put("name", "Test");
		jvalValid.put("match", "ALL"); // uppercase - should normalize to "all"
		GeoRule rule1 = GeoConfig.readGeoRule(jvalValid);
		Assert.assertNotNull(rule1);
		Assert.assertEquals("all", rule1.match);

		// Invalid option
		var jvalInvalid = Jval.newObject();
		jvalInvalid.put("name", "Test");
		jvalInvalid.put("match", "unsupported_option");
		GeoRule rule2 = GeoConfig.readGeoRule(jvalInvalid);
		Assert.assertNotNull(rule2);
		// Invalid option should not overwrite default "any"
		Assert.assertEquals("any", rule2.match);
	}

	@Test
	public void testPojoSerializationAndDeserialization() {
		var rule = new GeoRule("Test Rule", GeoAction.botlist);
		rule.countries.addAll("US", "DE");
		rule.org.addAll("Cloudflare", "Amazon");
		rule.asn.addAll("13335", "16509");
		rule.match = "all";

		// Serialize to Jval
		Jval jval = GeoConfig.writeGeoRule(rule);
		Assert.assertNotNull(jval);
		Assert.assertEquals("Test Rule", jval.getString("name", ""));
		Assert.assertEquals("botlist", jval.getString("action", ""));
		Assert.assertEquals(2, jval.get("countries").asArray().size);
		Assert.assertEquals("all", jval.getString("match", ""));

		// Deserialize back
		GeoRule restored = GeoConfig.readGeoRule(jval);
		Assert.assertNotNull(restored);
		Assert.assertEquals("Test Rule", restored.name);
		Assert.assertEquals(GeoAction.botlist, restored.action);
		Assert.assertEquals(2, restored.countries.size);
		Assert.assertEquals("US", restored.countries.get(0));
		Assert.assertEquals("DE", restored.countries.get(1));
		Assert.assertEquals("all", restored.match);
	}

	@Test
	public void testEnumCaseInsensitivity() {
		var jval = Jval.newObject();
		jval.put("name", "Case Test");
		jval.put("action", "BOTLIST"); // Uppercase

		GeoRule rule = GeoConfig.readGeoRule(jval);
		Assert.assertNotNull(rule);
		Assert.assertEquals(GeoAction.botlist, rule.action);
	}
}
