package agzam4.moderation;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import javax.imageio.ImageIO;

import agzam4gen.config.CaptchaConfig;

/**
 * Generates distorted PNG captcha images with alphanumeric codes.
 */
public class CaptchaGenerator {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String DEFAULT_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

	public record CaptchaImage(String code, byte[] pngBytes) {}

	/** Generates a captcha image using current {@link CaptchaConfig} settings. */
	public static CaptchaImage generate() {
		return generate(
				CaptchaConfig.imageWidth,
				CaptchaConfig.imageHeight,
				CaptchaConfig.codeLength,
				CaptchaConfig.alphabet
		);
	}

	/** Generates a captcha image with explicit dimensions, length, and alphabet. */
	public static CaptchaImage generate(int width, int height, int codeLength, String alphabet) {
		int w = Math.max(120, Math.min(width, 600));
		int h = Math.max(50, Math.min(height, 300));
		int len = Math.max(1, Math.min(codeLength, 16));
		String chars = (alphabet == null || alphabet.isBlank()) ? DEFAULT_ALPHABET : alphabet.trim();

		StringBuilder codeBuilder = new StringBuilder(len);
		for(int i = 0; i < len; i++) {
			codeBuilder.append(chars.charAt(RANDOM.nextInt(chars.length())));
		}
		String code = codeBuilder.toString();

		BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

			// Dark contrast background
			g.setColor(new Color(24 + RANDOM.nextInt(16), 26 + RANDOM.nextInt(16), 34 + RANDOM.nextInt(16)));
			g.fillRect(0, 0, w, h);

			// Background noise dots
			for(int i = 0; i < (w * h) / 45; i++) {
				g.setColor(new Color(70 + RANDOM.nextInt(80), 70 + RANDOM.nextInt(80), 80 + RANDOM.nextInt(80)));
				int x = RANDOM.nextInt(w);
				int y = RANDOM.nextInt(h);
				g.fillRect(x, y, 2, 2);
			}

			// Background interference lines
			for(int i = 0; i < 6; i++) {
				g.setColor(new Color(80 + RANDOM.nextInt(90), 80 + RANDOM.nextInt(90), 100 + RANDOM.nextInt(90)));
				g.setStroke(new BasicStroke(1.2f + RANDOM.nextFloat()));
				g.drawLine(RANDOM.nextInt(w), RANDOM.nextInt(h), RANDOM.nextInt(w), RANDOM.nextInt(h));
			}

			// Draw each character with slight rotation and vertical jitter
			int fontSize = Math.max(24, (int) (h * 0.56f));
			Font baseFont = new Font(Font.MONOSPACED, Font.BOLD, fontSize);
			g.setFont(baseFont);
			FontMetrics fm = g.getFontMetrics();

			int padX = Math.max(14, w / 10);
			int stepX = Math.max(12, (w - padX * 2) / len);
			int centerY = h / 2 + fm.getAscent() / 3;

			for(int i = 0; i < len; i++) {
				String ch = String.valueOf(code.charAt(i));
				int charWidth = fm.stringWidth(ch);
				int cx = padX + i * stepX + Math.max(0, (stepX - charWidth) / 2);
				int cy = centerY + RANDOM.nextInt(13) - 6;

				double angle = (RANDOM.nextDouble() - 0.5) * 0.55; // ~[-16, +16] deg
				AffineTransform old = g.getTransform();
				g.rotate(angle, cx + charWidth / 2.0, cy - fm.getAscent() / 3.0);
				g.setColor(new Color(
						185 + RANDOM.nextInt(70),
						185 + RANDOM.nextInt(70),
						185 + RANDOM.nextInt(70)
				));
				g.drawString(ch, cx, cy);
				g.setTransform(old);
			}

			// Foreground thin interference arcs
			for(int i = 0; i < 3; i++) {
				g.setColor(new Color(140 + RANDOM.nextInt(80), 140 + RANDOM.nextInt(80), 140 + RANDOM.nextInt(80), 140));
				g.setStroke(new BasicStroke(1.4f));
				g.drawArc(RANDOM.nextInt(w / 2), RANDOM.nextInt(h / 2), w / 2 + RANDOM.nextInt(w / 2), h / 2 + RANDOM.nextInt(h / 2), RANDOM.nextInt(360), 90 + RANDOM.nextInt(150));
			}
		} finally {
			g.dispose();
		}

		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		try {
			ImageIO.write(image, "png", baos);
		} catch (IOException e) {
			throw new RuntimeException("Failed to encode captcha PNG", e);
		}
		return new CaptchaImage(code, baos.toByteArray());
	}
}
