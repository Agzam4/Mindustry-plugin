package agzam4.arts;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import javax.imageio.ImageIO;

/**
 * 64-bit perceptual hash (based on 2D DCT)
 * TODO: non-singletone class with single <code>BufferedImage resized</code>
 */
public final class ArtPHash {

	private static final int size = 32;
	private static final int hSize = 8;
	private static final double[][] cos = new double[size][hSize];

	static {
		for (int x = 0; x < size; x++) {
			for (int u = 0; u < hSize; u++) {
				cos[x][u] = Math.cos((2.0 * x + 1.0) * u * Math.PI / (2.0 * size));
			}
		}
	}

	private ArtPHash() {}

	public static int distance(long h1, long h2) {
		return Long.bitCount(h1 ^ h2);
	}

	public static boolean isSimilar(long h1, long h2, int maxDistance) {
		return h1 != 0L && h2 != 0L && Long.bitCount(h1 ^ h2) <= maxDistance;
	}

	public static String toHexString(long hash) {
		return String.format("%016x", hash);
	}

	public static String toBinaryString(long hash) {
		return String.format("%64s", Long.toBinaryString(hash)).replace(' ', '0');
	}

	public static long compute(File file) throws IOException {
		if(file == null || !file.exists()) return 0L;
		BufferedImage img = ImageIO.read(file);
		return compute(img);
	}

	public static long compute(BufferedImage img) {
		if(img == null) return 0L;
		float[][] raster = new float[size][size];
		BufferedImage resized = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = resized.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(img, 0, 0, size, size, null);
		} finally {
			g.dispose();
		}
		for (int x = 0; x < size; x++) {
			for (int y = 0; y < size; y++) {
				int rgb = resized.getRGB(x, y);
				float r = (rgb >> 16) & 0xff;
				float gClr = (rgb >> 8) & 0xff;
				float b = rgb & 0xff;
				raster[x][y] = 0.299f * r + 0.587f * gClr + 0.114f * b;
			}
		}
		return compute(raster);
	}

	/** pHash for a 32x32 matrix of brightness values ​​[0,255] */
	public static long compute(float[][] img) {
		if (img == null || img.length < size || img[0].length < size) return 0L;

		// 1D DCT along rows
		double[][] rowDct = new double[hSize][size];
		for (int y = 0; y < size; y++) {
			for (int u = 0; u < hSize; u++) {
				double sum = 0;
				for (int x = 0; x < size; x++) {
					sum += img[x][y] * cos[x][u];
				}
				rowDct[u][y] = sum;
			}
		}

		// 1D DCT along columns
		double[][] dct = new double[hSize][hSize];
		for (int u = 0; u < hSize; u++) {
			for (int v = 0; v < hSize; v++) {
				double sum = 0;
				for (int y = 0; y < size; y++) {
					sum += rowDct[u][y] * cos[y][v];
				}
				dct[u][v] = sum;
			}
		}

		// 63 AC coefficients (excluding DC component[0][0])
		double[] ac = new double[hSize * hSize - 1];
		int idx = 0;
		for (int u = 0; u < hSize; u++) {
			for (int v = 0; v < hSize; v++) {
				if (u == 0 && v == 0) continue;
				ac[idx++] = dct[u][v];
			}
		}

		Arrays.sort(ac);
		double median = (ac[31] + ac[32]) / 2.0;

		long hash = 0L;
		int bitPos = 0;
		for (int u = 0; u < hSize; u++) {
			for (int v = 0; v < hSize; v++) {
				if (dct[u][v] > median) {
					hash |= (1L << bitPos);
				}
				bitPos++;
			}
		}

		return hash;
	}

	public static long compute(ArtSnapshot snapshot) {
		if(snapshot == null || snapshot.elements == null || snapshot.elements.isEmpty()) return 0L;

		float[][] raster = new float[size][size];
		for(int x = 0; x < size; x++) Arrays.fill(raster[x], 40f);

		int snapW = Math.max(1, snapshot.w);
		int snapH = Math.max(1, snapshot.h);

		for(var element : snapshot.elements) {
			if(element instanceof ArtSnapshot.Display display) {
				renderDisplay(display, raster, snapshot.x, snapshot.y, snapW, snapH);
			}else if (element instanceof ArtSnapshot.Canvas canvas) {
				renderCanvas(canvas, raster, snapshot.x, snapshot.y, snapW, snapH);
			}else if (element instanceof ArtSnapshot.Pixel pixel) {
				renderPixel(pixel, raster, snapshot.x, snapshot.y, snapW, snapH);
			}
		}
		return compute(raster);
	}

	private static void renderDisplay(ArtSnapshot.Display display, float[][] raster, int ox, int oy, int sw, int sh) {
		int elemX = display.x - ox;
		int elemY = display.y - oy;
		int resW = Math.max(1, display.resolutionW);
		int resH = Math.max(1, display.resolutionH);

		float currentColor = 255f;

		for (var processor : display.processors) {
			if (processor.program == null || processor.program.commands == null) continue;
			for (var cmd : processor.program.commands.asArray()) {
				String op = cmd.getString("op", "");
				if ("color".equals(op)) {
					var args = cmd.get("a");
					if (args != null && args.isArray() && args.asArray().size >= 3) {
						float r = args.asArray().get(0).asFloat();
						float g = args.asArray().get(1).asFloat();
						float b = args.asArray().get(2).asFloat();
						currentColor = 0.299f * r + 0.587f * g + 0.114f * b;
					}
				} else if ("rect".equals(op)) {
					var args = cmd.get("a");
					if (args != null && args.isArray() && args.asArray().size >= 4) {
						float lx = args.asArray().get(0).asFloat();
						float ly = args.asArray().get(1).asFloat();
						float lw = args.asArray().get(2).asFloat();
						float lh = args.asArray().get(3).asFloat();

						float wx = elemX + (lx / resW) * display.w;
						float wy = elemY + (ly / resH) * display.h;
						float ww = (lw / resW) * display.w;
						float wh = (lh / resH) * display.h;

						fillBox(raster, wx / sw, wy / sh, ww / sw, wh / sh, currentColor);
					}
				} else if ("clear".equals(op)) {
					var args = cmd.get("a");
					if (args != null && args.isArray() && args.asArray().size >= 3) {
						float r = args.asArray().get(0).asFloat();
						float g = args.asArray().get(1).asFloat();
						float b = args.asArray().get(2).asFloat();
						float clr = 0.299f * r + 0.587f * g + 0.114f * b;
						fillBox(raster, (float) elemX / sw, (float) elemY / sh, (float) display.w / sw, (float) display.h / sh, clr);
					}
				}
			}
		}
	}

	private static void renderCanvas(ArtSnapshot.Canvas canvas, float[][] raster, int ox, int oy, int sw, int sh) {
		int elemX = canvas.x - ox;
		int elemY = canvas.y - oy;
		if(canvas.pixels == null || canvas.pixels.length == 0) return;

		int res = Math.max(1, canvas.resolution);
		for(int py = 0; py < res; py++) {
			for(int px = 0; px < res; px++) {
				int idx = py * res + px;
				if (idx >= canvas.pixels.length) break;
				int rgb = canvas.pixels[idx];
				float gray = 0.299f * ((rgb >> 16) & 0xff) + 0.587f * ((rgb >> 8) & 0xff) + 0.114f * (rgb & 0xff);
				float wx = elemX + ((float) px / res) * canvas.w;
				float wy = elemY + ((float) py / res) * canvas.h;
				fillBox(raster, wx / sw, wy / sh, (float) canvas.w / (res * sw), (float) canvas.h / (res * sh), gray);
			}
		}
	}

	private static void renderPixel(ArtSnapshot.Pixel pixel, float[][] raster, int ox, int oy, int sw, int sh) {
		int elemX = pixel.x - ox;
		int elemY = pixel.y - oy;
		int rgb = pixel.color;
		float gray = 0.299f * ((rgb >> 16) & 0xff) + 0.587f * ((rgb >> 8) & 0xff) + 0.114f * (rgb & 0xff);
		fillBox(raster, (float) elemX / sw, (float) elemY / sh, (float) pixel.w / sw, (float) pixel.h / sh, gray);
	}

	private static void fillBox(float[][] raster, float normX, float normY, float normW, float normH, float color) {
		int x0 = Math.max(0, Math.min(size - 1, (int) (normX * size)));
		int y0 = Math.max(0, Math.min(size - 1, (int) (normY * size)));
		int x1 = Math.max(0, Math.min(size - 1, (int) ((normX + normW) * size)));
		int y1 = Math.max(0, Math.min(size - 1, (int) ((normY + normH) * size)));

		for (int x = x0; x <= x1; x++) {
			for (int y = y0; y <= y1; y++) {
				raster[x][y] = color;
			}
		}
	}
}
