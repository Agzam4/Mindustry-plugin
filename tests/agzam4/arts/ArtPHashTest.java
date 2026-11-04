package agzam4.arts;

import java.io.IOException;
import org.junit.Assert;
import org.junit.Test;

import agzam4.tests.utils.Assets;
import arc.util.Log;
import arc.util.Strings;

public class ArtPHashTest {

	@Test
	public void testCustomImageFiles() throws IOException {
		var f = Assets.forPackage(ArtPHashTest.class).child("images");
		for (var group : f.list()) {
			String name = group.name();
			Log.debug(name);
			int limit = 10;
			boolean inv = false;
			if(name.startsWith("-")) {
				inv = true;
				name = name.substring(1);
			}
			if(name.contains("-")) {
				var num = name.split("-")[1];
				limit = Strings.parseInt(num);
			}
			var images = group.list(fi -> fi.getName().endsWith(".png"));
			Assert.assertTrue(images.length > 1);
			
			long[] hashes = new long[images.length];
			for (int i = 0; i < hashes.length; i++) hashes[i] = ArtPHash.compute(Assets.image(images[i]));
			
			for (int a = 0; a < images.length; a++) {
				for (int b = a+1; b < images.length; b++) {
					int dist = ArtPHash.distance(hashes[a], hashes[b]);
					Log.debug("- dist: @/@", dist, limit);
					boolean similar10 = ArtPHash.isSimilar(hashes[a], hashes[b], limit);
					if(inv) {
						Assert.assertFalse(similar10);
						continue;
					}
					Assert.assertTrue(similar10);
				}
			}
			
		}
	}
}
