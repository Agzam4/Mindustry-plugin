package agzam4.maps;

import java.util.LinkedHashMap;
import java.util.Map.Entry;

import agzam4.utils.Log;
import arc.files.Fi;
import arc.graphics.Color;
import arc.graphics.Pixmap;
import arc.graphics.PixmapIO;
import arc.util.Nullable;
import arc.util.Strings;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.io.MapIO;
import mindustry.maps.Map;
import mindustry.world.Block;
import mindustry.world.blocks.environment.Floor;

/**
 * Generates and disk-caches small PNG previews for maps without retaining textures or Pixmaps in RAM.
 */
public class MapPreviews {

	public static final int maxPreviwSize = 112;
	public static final int maxLRU = 12;

	private static final LinkedHashMap<String, byte[]> lruCache = new LinkedHashMap<>(32, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Entry<String, byte[]> eldest) {
			return size() > maxLRU;
		}
	};

	private static @Nullable Fi cacheDir() {
		return MapsManager.dir == null ? null : MapsManager.dir.child("preview-cache");
	}

	public static @Nullable byte[] getPreviewPng(@Nullable MapSlot slot) {
		if(slot == null) return null;
		return getPreviewPng(slot.map(), slot.id);
	}

	private static boolean colorsInitialized = false;

	public static @Nullable byte[] getPreviewPng(@Nullable Map map, int slotId) {
		if(map == null) return null;

		String memKey = memoryKey(map, slotId);
		synchronized(lruCache) {
			byte[] cachedMem = lruCache.get(memKey);
			if(cachedMem != null) return cachedMem;
		}

		Fi cached = cacheFile(map, slotId);
		if(cached != null && cached.exists()) {
			try {
				byte[] diskBytes = cached.readBytes();
				synchronized(lruCache) {
					lruCache.put(memKey, diskBytes);
				}
				return diskBytes;
			} catch (Exception e) {
				Log.err("Failed to read cached map preview: " + cached.path(), e);
			}
		}

		ensureBlockColors();

		Pixmap raw = null;
		try {
			if(map == Vars.state.map && Vars.world != null && Vars.world.tiles != null && Vars.world.width() > 0) {
				raw = MapIO.generatePreview(Vars.world.tiles);
			} else if(map.file != null) {
				raw = MapIO.generatePreview(map);
			}
			if(raw == null || raw.width <= 0 || raw.height <= 0) return null;

			byte[] png = encodePreviewPng(raw);
			if(png != null) {
				synchronized(lruCache) {
					lruCache.put(memKey, png);
				}
				Fi dir = cacheDir();
				if(cached != null && dir != null) {
					try {
						dir.mkdirs();
						cached.writeBytes(png);
					} catch (Exception e) {
						Log.err("Failed to write cached map preview: " + cached.path(), e);
					}
				}
			}
			return png;
		} catch (Exception e) {
			Log.err("Failed to generate map preview for " + map.plainName(), e);
			return null;
		} finally {
			if(raw != null) raw.dispose();
		}
	}

	static @Nullable byte[] encodePreviewPng(Pixmap raw) throws Exception {
		if(raw == null || raw.width <= 0 || raw.height <= 0) return null;
		Pixmap scaled = null;
		try {
			Pixmap target = raw;
			int maxDim = Math.max(raw.width, raw.height);
			if(maxDim > maxPreviwSize) {
				float scale = (float) maxPreviwSize / maxDim;
				int w = Math.max(1, Math.round(raw.width * scale));
				int h = Math.max(1, Math.round(raw.height * scale));
				scaled = downscaleNearest(raw, w, h);
				target = scaled;
			}
			return PixmapIO.writePngBytes(target);
		} finally {
			if(scaled != null) scaled.dispose();
		}
	}

	private static Pixmap downscaleNearest(Pixmap src, int targetW, int targetH) {
		Pixmap dst = new Pixmap(targetW, targetH);
		for(int y = 0; y < targetH; y++) {
			int sy = Math.min(src.height - 1, (y * src.height) / targetH);
			for(int x = 0; x < targetW; x++) {
				int sx = Math.min(src.width - 1, (x * src.width) / targetW);
				dst.setRaw(x, y, src.getRaw(sx, sy));
			}
		}
		return dst;
	}

	private static String memoryKey(Map map, int slotId) {
		if(map.file != null) {
			return map.file.path() + ":" + map.file.length() + ":" + map.file.lastModified();
		}
		return "slot:" + slotId + ":" + Strings.stripColors(map.name() == null ? "" : map.name());
	}

	private static @Nullable Fi cacheFile(Map map, int slotId) {
		Fi dir = cacheDir();
		if(dir == null) return null;
		if(map.file != null) {
			String safeName = map.file.nameWithoutExtension().replaceAll("[^a-zA-Z0-9._-]", "_");
			if(safeName.length() > 48) safeName = safeName.substring(0, 48);
			String key = "v2_" + safeName + "_" + Integer.toHexString(map.file.path().hashCode())
					+ "_" + map.file.length() + "_" + map.file.lastModified();
			return dir.child(key + ".png");
		}
		if(slotId >= 0) {
			return dir.child("v2_slot_" + slotId + ".png");
		}
		return null;
	}

	/**
	 * On a headless server {@code Block.load()} is never called, leaving non-synthetic
	 * block {@code mapColor} fields at black (0,0,0,1). Populate reasonable terrain/ore/liquid
	 * colors once so {@link MapIO#generatePreview} renders readable previews.
	 */
	private static void ensureBlockColors() {
		if(colorsInitialized || Vars.content == null) return;
		colorsInitialized = true;
		if(Blocks.stone != null && Blocks.stone.mapColor.rgb888() != 0) return;

		for(Block b : Vars.content.blocks()) {
			if(b == null || b == Blocks.air || b.synthetic() || b.mapColor.rgb888() != 0) continue;

			if(b.itemDrop != null) {
				b.mapColor.set(b.itemDrop.color);
				b.hasColor = true;
				continue;
			}
			if(b instanceof Floor f && f.isLiquid && f.liquidDrop != null) {
				b.mapColor.set(f.liquidDrop.color);
				b.hasColor = true;
				continue;
			}
			String name = b.name.toLowerCase();
			if(b instanceof Floor f) {
				if(f.liquidDrop != null) {
					b.mapColor.set(f.liquidDrop.color);
					if(name.contains("deep")) b.mapColor.mul(0.75f);
				} else {
					b.mapColor.set(guessTerrainColor(name, false));
				}
				b.hasColor = true;
			} else if(b.solid) {
				b.mapColor.set(guessTerrainColor(name, true));
				b.hasColor = true;
			}
		}
	}

	private static Color guessTerrainColor(String name, boolean wall) {
		Color c;
		if(name.contains("water")) c = Color.valueOf("4a6b9e");
		else if(name.contains("slag") || name.contains("magma")) c = Color.valueOf("e86a24");
		else if(name.contains("tar") || name.contains("oil")) c = Color.valueOf("2a2a2e");
		else if(name.contains("cryo")) c = Color.valueOf("6ecdec");
		else if(name.contains("sand") || name.contains("dune")) c = name.contains("dark") ? Color.valueOf("544e4a") : Color.valueOf("d6b27c");
		else if(name.contains("ice") || name.contains("snow")) c = Color.valueOf("c9e4f5");
		else if(name.contains("salt")) c = Color.valueOf("dce1e6");
		else if(name.contains("moss") || name.contains("grass") || name.contains("spore")) c = name.contains("spore") ? Color.valueOf("6b5578") : Color.valueOf("55734a");
		else if(name.contains("basalt") || name.contains("shale") || name.contains("carbon")) c = Color.valueOf("3f424a");
		else if(name.contains("ferric") || name.contains("red") || name.contains("rhyolite")) c = Color.valueOf("7c5346");
		else if(name.contains("beryl") || name.contains("arky")) c = Color.valueOf("557363");
		else if(name.contains("metal") || name.contains("panel")) c = Color.valueOf("5c626e");
		else if(name.contains("hot") || name.contains("char")) c = Color.valueOf("5e3a30");
		else c = Color.valueOf("6c6e75");

		if(wall) c.mul(0.65f);
		return c;
	}
}
