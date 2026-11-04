package agzam4.tests.utils;

import java.awt.image.BufferedImage;
import java.io.IOException;

import javax.imageio.ImageIO;

import arc.files.Fi;

public class Assets {

	
	public static Fi forPackage(Class<?> clz) {
		var fi = Fi.get("").child("tests-assets");
		for (var c : clz.getPackageName().substring("agzam4.".length()).split("\\.")) {
			fi = fi.child(c);
		}
		return fi;
	}

	public static BufferedImage image(Fi fi) throws IOException {
			return ImageIO.read(fi.file());
	}
	
}
