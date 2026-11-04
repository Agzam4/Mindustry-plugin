package agzam4.arts;

import java.util.Objects;

import agzam4.utils.Log;
import agzam4gen.config.ArtsConfig;
import arc.struct.ObjectIntMap;
import arc.struct.Seq;
import arc.util.serialization.Jval;

public class ArtSnapshot {

	public static final int format = 1;
	public static final int tileSize = 32;

	public final String kind;
	public final int x, y, w, h;
	public final int blocks;
	public final int key;

	public final String contentHash;
	public final String json;

	public final Seq<Element> elements;
	public final Seq<Part> parts;

	ArtSnapshot(String kind, int x, int y, int w, int h, int blocks, int key, String contentHash, Seq<Element> elements, Seq<Part> parts) {
		this.kind = kind;
		this.x = x;
		this.y = y;
		this.w = w;
		this.h = h;
		this.blocks = blocks;
		this.key = key;
		this.contentHash = contentHash;
		this.elements = elements;
		this.parts = parts;
		this.json = json(kind, x, y, w, h, contentHash, elements);
	}

	public static String hex(int rgb) {
		return String.format("#%06x", rgb & 0xffffff);
	}

	private static String json(String kind, int x, int y, int w, int h, String contentHash, Seq<Element> elements) {
		var array = Jval.newArray();
		for (var element : elements) element.write(array, x, y);

		var json = Jval.newObject();
		json.put("format", format);
		json.put("kind", kind);
		json.put("x", x);
		json.put("y", y);
		json.put("w", w);
		json.put("h", h);
		json.put("tile", tileSize);
		json.put("elements", array);

		var hashes = Jval.newObject();
		hashes.put("content", contentHash);
		json.put("hashes", hashes);

		return json.toString(Jval.Jformat.plain);
	}

	public static class Builder {

		private final String kind;
		private final Seq<Element> elements = Seq.with();

		public Builder(String kind) {
			this.kind = kind;
		}

		public Display display(int x, int y) {
			var element = new Display(x, y);
			elements.add(element);
			return element;
		}

		public Canvas canvas(int x, int y) {
			var element = new Canvas(x, y);
			elements.add(element);
			return element;
		}

		public Pixel pixel(int x, int y) {
			var element = new Pixel(x, y);
			elements.add(element);
			return element;
		}

		public ArtSnapshot build() {
			var included = elements.select(element -> !element.skip);
			if(included.isEmpty()) return null;

			var unique = new Seq<Element>();
			var byPos = new arc.struct.ObjectMap<Long, Element>();
			for (var elem : included) {
				long pos = (((long) elem.x) << 32) | (elem.y & 0xffffffffL);
				var prev = byPos.get(pos);
				if (prev == null) {
					byPos.put(pos, elem);
					unique.add(elem);
				} else if (prev instanceof Display pd && elem instanceof Display ed) {
					for (var ep : ed.processors) {
						boolean exists = false;
						String eh = UnitHasher.hash(ep.program);
						for (var pp : pd.processors) {
							if (java.util.Objects.equals(eh, UnitHasher.hash(pp.program))) {
								exists = true;
								break;
							}
						}
						if (!exists) pd.processors.add(ep);
					}
				}
			}
			included = unique;

			int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
			int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
			int blocks = 0, key = Integer.MAX_VALUE;

			for(var element : included) {
				minX = Math.min(minX, element.x);
				minY = Math.min(minY, element.y);
				maxX = Math.max(maxX, element.x + element.w);
				maxY = Math.max(maxY, element.y + element.h);
				blocks += element.blocks();
				key = Math.min(key, element.key());
				element.sort();
			}

			for(var element : included) {
				element.x -= minX;
				element.y -= minY;
				if (element instanceof Display d) {
					for (var p : d.processors) {
						p.x -= minX;
						p.y -= minY;
					}
				} else if (element instanceof Canvas c) {
					for (var p : c.processors) {
						p.x -= minX;
						p.y -= minY;
					}
				}
			}

			var sorted = included.copy().sort((a, b) -> a.y != b.y
					? Integer.compare(a.y, b.y)
					: a.x != b.x ? Integer.compare(a.x, b.x) : Integer.compare(a.order(), b.order()));

			var content = new StringBuilder();
			content.append(kind).append('\n');
			var parts = new Seq<Part>();
			for(var element : sorted) {
				element.content(content, 0, 0);
				parts.add(new Part(element.x, element.y, element.partHash()));
			}

			String contentHash = Arts.sha256(content.toString());
			return new ArtSnapshot(kind, 0, 0, maxX - minX, maxY - minY, blocks, key, contentHash, sorted, parts);
		}
	}

	public static ArtSnapshot mergePuzzles(ArtSnapshot existing, ArtSnapshot addition) {
		if (existing == null) return addition;
		if (addition == null) return existing;
		if (!Objects.equals(existing.kind, addition.kind)) return null;

		var shiftCounts = new ObjectIntMap<Long>();
		for (var ep : existing.parts) {
			for (var ap : addition.parts) {
				if (ep.hash.equals(ap.hash)) {
					int dx = ep.x - ap.x;
					int dy = ep.y - ap.y;
					long shiftKey = (((long) dx) << 32) | (dy & 0xffffffffL);
					shiftCounts.put(shiftKey, shiftCounts.get(shiftKey, 0) + 1);
				}
			}
		}

		if (shiftCounts.isEmpty()) {
			if (ArtsConfig.debug) {
				Log.info("no matching parts between existing (@ parts) and addition (@ parts)", existing.parts.size, addition.parts.size);
			}
			return null;
		}

		long bestShift = 0;
		int bestMatches = 0;

		var existingPartMap = new arc.struct.ObjectMap<Long, String>();
		for (var ep : existing.parts) {
			long pos = (((long) ep.x) << 32) | (ep.y & 0xffffffffL);
			existingPartMap.put(pos, ep.hash);
		}

		for (var entry : shiftCounts.entries()) {
			int dx = (int) (entry.key >> 32);
			int dy = (int) (long) entry.key;
			boolean conflict = false;

			for (var ap : addition.parts) {
				int targetX = ap.x + dx;
				int targetY = ap.y + dy;
				long targetPos = (((long) targetX) << 32) | (targetY & 0xffffffffL);
				String existingHash = existingPartMap.get(targetPos);
				if (existingHash != null && !existingHash.equals(ap.hash)) {
					conflict = true;
					if (ArtsConfig.debug) {
						Log.info("conflict at shift (@, @): pos (@, @) hash @ vs @", dx, dy, targetX, targetY, existingHash, ap.hash);
					}
					break;
				}
			}

			if (!conflict && entry.value > bestMatches) {
				bestMatches = entry.value;
				bestShift = entry.key;
			}
		}

		if (bestMatches == 0) {
			if (ArtsConfig.debug) {
				Log.info("all candidate shifts had conflicts");
			}
			return null;
		}

		int shiftX = (int) (bestShift >> 32);
		int shiftY = (int) bestShift;
		if (ArtsConfig.debug) {
			Log.info("best shift (@, @) with @ matches", shiftX, shiftY, bestMatches);
		}

		var builder = new Builder(existing.kind);
		copyElements(builder, existing.elements, 0, 0);
		copyElements(builder, addition.elements, shiftX, shiftY);

		var merged = builder.build();
		if (merged == null) return null;
		if (merged.contentHash.equals(existing.contentHash)) {
			if (ArtsConfig.debug) {
				Log.info("merged hash equals existing (@), no new content", existing.contentHash);
			}
			return null;
		}
		return merged;
	}

	private static void copyElements(Builder builder, Seq<Element> elements, int dx, int dy) {
		if (elements == null) return;
		for (var elem : elements) {
			if (elem instanceof Display d) {
				var nd = builder.display(d.x + dx, d.y + dy);
				nd.w = d.w;
				nd.h = d.h;
				nd.resolutionW = d.resolutionW;
				nd.resolutionH = d.resolutionH;
				nd.frame = d.frame;
				nd.background = d.background;
				nd.minId = d.minId;
				for (var p : d.processors) {
					nd.processors.add(new Processor(p.x + dx, p.y + dy, p.program));
				}
			} else if (elem instanceof Canvas c) {
				var nc = builder.canvas(c.x + dx, c.y + dy);
				nc.w = c.w;
				nc.h = c.h;
				nc.resolution = c.resolution;
				nc.palette = c.palette == null ? new int[0] : c.palette.clone();
				nc.pixels = c.pixels == null ? new int[0] : c.pixels.clone();
				nc.minId = c.minId;
				for (var p : c.processors) {
					nc.processors.add(new Processor(p.x + dx, p.y + dy, p.program));
				}
			} else if (elem instanceof Pixel px) {
				var npx = builder.pixel(px.x + dx, px.y + dy);
				npx.w = px.w;
				npx.h = px.h;
				npx.color = px.color;
				npx.minId = px.minId;
			}
		}
	}

	public static ArtSnapshot merge(ArtSnapshot existing, ArtSnapshot addition) {
		return mergePuzzles(existing, addition);
	}

	public static class Part {

		public final int x, y;
		public final String hash;

		public Part(int x, int y, String hash) {
			this.x = x;
			this.y = y;
			this.hash = hash;
		}
	}

	public static abstract class Element {

		public int x, y;
		public int w = 1, h = 1;
		public boolean skip;

		Element(int x, int y) {
			this.x = x;
			this.y = y;
		}

		abstract String name();

		abstract int order();

		abstract int blocks();

		abstract int key();

		abstract void fields(StringBuilder out);

		abstract void write(Jval into, int ox, int oy);

		void sort() {
		}

		final void content(StringBuilder out, int ox, int oy) {
			out.append(name()).append('|').append(x - ox).append(',').append(y - oy).append('|');
			fields(out);
			out.append('\n');
		}

		final String partHash() {
			var out = new StringBuilder();
			out.append(name()).append('|');
			fields(out);
			String digest = Arts.sha256(out.toString());
			return digest.length() >= 16 ? digest.substring(0, 16) : digest;
		}

		static void writeProcessors(Jval json, Seq<Processor> processors, int ox, int oy) {
			var list = Jval.newArray();
			for (var processor : processors) {
				var entry = Jval.newObject();
				entry.put("x", processor.x - ox);
				entry.put("y", processor.y - oy);
				entry.put("parsed", processor.program.parsed);
				entry.put("draws", processor.program.draws);
				entry.put("instructions", processor.program.instructions);
				entry.put("code", processor.program.code);
				entry.put("program", processor.program.commands);
				list.add(entry);
			}
			json.put("processors", list);
		}

		static void unitHashes(StringBuilder out, Seq<Processor> processors) {
			var hashes = new Seq<String>();
			for (var processor : processors) {
				String hash = UnitHasher.hash(processor.program);
				hashes.add(hash == null ? "" : hash);
			}
			hashes.sort();
			for (int i = 0; i < hashes.size; i++) {
				if (i > 0) out.append(',');
				out.append(hashes.get(i));
			}
		}
	}

	public static class Display extends Element {

		public int resolutionW = 32, resolutionH = 32;
		public int frame;
		public String background = "#565666";
		public int minId = Integer.MAX_VALUE;

		public final Seq<Processor> processors = Seq.with();

		public Display(int x, int y) {
			super(x, y);
		}

		@Override
		String name() {
			return "display";
		}

		@Override
		int order() {
			return 0;
		}

		@Override
		int blocks() {
			return 1 + processors.size;
		}

		@Override
		int key() {
			return minId;
		}

		@Override
		void sort() {
			processors.sort((a, b) -> {
				String ca = a.program != null && a.program.code != null ? a.program.code : "";
				String cb = b.program != null && b.program.code != null ? b.program.code : "";
				int cmp = ca.compareTo(cb);
				if (cmp != 0) return cmp;
				return a.y != b.y ? Integer.compare(a.y, b.y) : Integer.compare(a.x, b.x);
			});
		}

		@Override
		void fields(StringBuilder out) {
			out.append(w).append('x').append(h).append('|')
					.append(resolutionW).append('x').append(resolutionH).append('|')
					.append(frame).append('|').append(background).append('|');
			unitHashes(out, processors);
		}

		@Override
		void write(Jval into, int ox, int oy) {
			var json = Jval.newObject();
			json.put("type", "display");
			json.put("x", x - ox);
			json.put("y", y - oy);
			json.put("w", w);
			json.put("h", h);

			var resolution = Jval.newArray();
			resolution.add(resolutionW);
			resolution.add(resolutionH);
			json.put("resolution", resolution);

			json.put("frame", frame);
			json.put("background", background);
			writeProcessors(json, processors, ox, oy);

			into.add(json);
		}
	}

	public static class Processor {

		public int x, y;
		public final int maxSides;
		public final ArtProgram program;

		public Processor(int x, int y, ArtProgram program) {
			this.x = x;
			this.y = y;
			this.program = program;
			this.maxSides = program == null ? 0 : program.maxSides;
		}
	}

	public static class Canvas extends Element {

		public int resolution = 8;
		public int[] palette = {};
		public int[] pixels = {};
		public int minId = Integer.MAX_VALUE;

		public final Seq<Processor> processors = Seq.with();

		public Canvas(int x, int y) {
			super(x, y);
		}

		@Override
		String name() {
			return "canvas";
		}

		@Override
		int order() {
			return 1;
		}

		@Override
		int blocks() {
			return 1 + processors.size;
		}

		@Override
		int key() {
			return minId;
		}

		@Override
		void sort() {
			processors.sort((a, b) -> {
				String ca = a.program != null && a.program.code != null ? a.program.code : "";
				String cb = b.program != null && b.program.code != null ? b.program.code : "";
				int cmp = ca.compareTo(cb);
				if (cmp != 0) return cmp;
				return a.y != b.y ? Integer.compare(a.y, b.y) : Integer.compare(a.x, b.x);
			});
		}

		@Override
		void fields(StringBuilder out) {
			out.append(w).append('x').append(h).append('|').append(resolution).append('|');
			for (int color : palette) out.append(hex(color)).append(',');
			out.append('|');
			for (int pixel : pixels) out.append(pixel).append(',');
			out.append('|');
			unitHashes(out, processors);
		}

		@Override
		void write(Jval into, int ox, int oy) {
			var json = Jval.newObject();
			json.put("type", "canvas");
			json.put("x", x - ox);
			json.put("y", y - oy);
			json.put("w", w);
			json.put("h", h);
			json.put("resolution", resolution);

			var palette = Jval.newArray();
			for (int color : this.palette) palette.add(hex(color));
			json.put("palette", palette);

			var pixels = Jval.newArray();
			for (int pixel : this.pixels) pixels.add(pixel);
			json.put("pixels", pixels);

			writeProcessors(json, processors, ox, oy);

			into.add(json);
		}
	}

	public static class Pixel extends Element {

		public int color;
		public int minId = Integer.MAX_VALUE;

		public Pixel(int x, int y) {
			super(x, y);
		}

		@Override
		String name() {
			return "pixel";
		}

		@Override
		int order() {
			return 2;
		}

		@Override
		int blocks() {
			return 1;
		}

		@Override
		int key() {
			return minId;
		}

		@Override
		void fields(StringBuilder out) {
			out.append(hex(color));
		}

		@Override
		void write(Jval into, int ox, int oy) {
			var json = Jval.newObject();
			json.put("type", "pixel");
			json.put("x", x - ox);
			json.put("y", y - oy);
			json.put("w", 1);
			json.put("h", 1);
			json.put("color", hex(color));
			into.add(json);
		}
	}
}
