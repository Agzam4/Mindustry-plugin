package agzam4.arts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public class Arts {

	public static void init() {
		ArtsStore.init();
		ArtsCollector.init();
		ArtActions.init();
	}

	public static void update() {
		ArtsCollector.update();
	}

	public static String sha256(String value) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
			var out = new StringBuilder(digest.length * 2);
			for (byte b : digest) {
				out.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
			}
			return out.toString();
		} catch (Exception e) {
			throw new IllegalStateException("Cannot compute SHA-256 digest", e);
		}
	}
}
