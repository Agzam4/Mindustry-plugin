package agzam4.arts;

import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class ArtCodec {

	public static final int format = 2;
	private static final byte[] magic = {'A', 'G', 'A', 'R'};
	private static final int sectionPrograms = 1;
	private static final int sectionElements = 2;
	private static final int sectionParts = 3;
	private static final int elementDisplay = 0;
	private static final int elementCanvas = 1;
	private static final int elementPixel = 2;

	private ArtCodec() {}

	public static @Nullable byte[] encode(ArtSnapshot snapshot) {
		if(snapshot == null || snapshot.elements == null || snapshot.parts == null) return null;

		var dictionary = new Dictionary();
		var elements = new Writer(64 + snapshot.elements.size * 48);

		elements.i32(snapshot.elements.size);
		for (var element : snapshot.elements) {
			if(element instanceof ArtSnapshot.Display display) {
				elements.i32(elementDisplay);
				coordinates(elements, display, snapshot);
				elements.i32(display.w);
				elements.i32(display.h);
				elements.i32(display.resolutionW);
				elements.i32(display.resolutionH);
				elements.i32(display.frame);
				elements.str(display.background);
				if(!writeProcessors(elements, display.processors, snapshot, dictionary)) return null;
			} else if(element instanceof ArtSnapshot.Canvas canvas) {
				elements.i32(elementCanvas);
				coordinates(elements, canvas, snapshot);
				elements.i32(canvas.w);
				elements.i32(canvas.h);
				elements.i32(canvas.resolution);
				elements.ints(canvas.palette);
				elements.ints(canvas.pixels);
				if(!writeProcessors(elements, canvas.processors, snapshot, dictionary)) return null;
			} else if(element instanceof ArtSnapshot.Pixel pixel) {
				elements.i32(elementPixel);
				coordinates(elements, pixel, snapshot);
				elements.i32(pixel.w);
				elements.i32(pixel.h);
				elements.i32(pixel.color);
			} else {
				return null;
			}
		}

		var programs = new Writer(32 + dictionary.programs.size * 64);
		programs.i32(dictionary.programs.size);
		for (var program : dictionary.programs) {
			programs.i32(program.maxSides());
			programs.str(program.unitHash());
			programs.str(program.code());
		}

		var parts = new Writer(32 + snapshot.parts.size * 16);
		parts.i32(snapshot.parts.size);
		for (var part : snapshot.parts) {
			var prefix = prefixBytes(part.hash);
			if(prefix == null) return null;
			parts.i32(part.x);
			parts.i32(part.y);
			parts.bytes(prefix);
		}

		var out = new Writer(64 + elements.size() + programs.size() + parts.size() + snapshot.kind.length());
		out.bytes(magic);
		out.i32(format);
		out.str(snapshot.kind);
		out.i32(snapshot.x);
		out.i32(snapshot.y);
		out.i32(snapshot.w);
		out.i32(snapshot.h);
		out.i32(snapshot.blocks);
		out.i32(snapshot.key);
		out.str(snapshot.contentHash == null ? "" : snapshot.contentHash);
		out.section(sectionPrograms, programs);
		out.section(sectionElements, elements);
		out.section(sectionParts, parts);
		return out.toArray();
	}

	public static @Nullable ArtSnapshot decode(byte[] payload) {
		if(payload == null) return null;
		try {
			var in = new Reader(payload);
			if(!magic(in)) return null;
			if(in.i32() != format) return null;
			String kind = in.str();
			if(kind == null || kind.isEmpty()) return null;
			int x = in.i32(), y = in.i32(), w = in.i32(), h = in.i32(), blocks = in.i32(), key = in.i32();
			String contentHash = in.str();
			if(in.bad() || contentHash == null || w <= 0 || h <= 0) return null;

			Seq<Program> programs = null;
			Seq<ArtSnapshot.Element> elements = null;
			Seq<ArtSnapshot.Part> parts = null;

			int expected = sectionPrograms;
			while (in.remaining() > 0) {
				int id = in.i32();
				int length = in.i32();
				if(in.bad() || id != expected) return null;
				var body = in.sub(length);
				if(body == null) return null;

				switch (id) {
					case sectionPrograms -> programs = readPrograms(body);
					case sectionElements -> elements = readElements(body, x, y, w, h, programs);
					case sectionParts -> parts = readParts(body);
					default -> {
						return null;
					}
				}
				expected++;
			}

			if(programs == null || elements == null || parts == null) return null;
			if(parts.size != elements.size) return null;

			for (int i = 0; i < elements.size; i++) {
				var element = elements.get(i);
				var part = parts.get(i);
				if(part.x != element.x - x || part.y != element.y - y) return null;
			}

			return new ArtSnapshot(kind, x, y, w, h, blocks, key, contentHash, elements, parts);
		} catch (Throwable t) {
			return null;
		}
	}

	public static String toJson(ArtSnapshot snapshot) {
		return snapshot == null ? null : snapshot.json;
	}

	private static void coordinates(Writer out, ArtSnapshot.Element element, ArtSnapshot snapshot) {
		out.i32(element.x - snapshot.x);
		out.i32(element.y - snapshot.y);
	}

	private static boolean writeProcessors(Writer out, Seq<ArtSnapshot.Processor> processors, ArtSnapshot snapshot, Dictionary dictionary) {
		out.i32(processors.size);
		for (var processor : processors) {
			int index = dictionary.add(processor);
			if(index < 0) return false;
			out.i32(index);
			out.i32(processor.x - snapshot.x);
			out.i32(processor.y - snapshot.y);
		}
		return true;
	}

	private static @Nullable Seq<Program> readPrograms(Reader in) {
		int count = in.i32();
		if(in.bad() || count < 0 || count > in.remaining() / 12) return null;

		var programs = new Seq<Program>();
		for (int i = 0; i < count; i++) {
			int maxSides = in.i32();
			String unitHash = in.str();
			String code = in.str();
			if(in.bad() || unitHash == null || code == null) return null;
			programs.add(new Program(code, maxSides, unitHash));
		}
		if(in.remaining() != 0) return null;
		return programs;
	}

	private static @Nullable Seq<ArtSnapshot.Element> readElements(Reader in, int ox, int oy, int width, int height, @Nullable Seq<Program> programs) {
		if(programs == null) return null;
		int count = in.i32();
		if(in.bad() || count < 0 || count > in.remaining() / 21) return null;

		var elements = new Seq<ArtSnapshot.Element>();
		for (int i = 0; i < count; i++) {
			int type = in.i32();
			int x = in.i32(), y = in.i32(), w = in.i32(), h = in.i32();
			if(in.bad()) return null;
			if(x < 0 || y < 0 || w <= 0 || h <= 0 || x + w > width || y + h > height) return null;

			switch (type) {
				case elementDisplay -> {
					var element = new ArtSnapshot.Display(x + ox, y + oy);
					element.w = w;
					element.h = h;
					element.resolutionW = in.i32();
					element.resolutionH = in.i32();
					element.frame = in.i32();
					String background = in.str();
					if(in.bad() || background == null) return null;
					element.background = background;
					if(!readProcessors(in, programs, element.processors, ox, oy)) return null;
					elements.add(element);
				}
				case elementCanvas -> {
					var element = new ArtSnapshot.Canvas(x + ox, y + oy);
					element.w = w;
					element.h = h;
					element.resolution = in.i32();
					var palette = ints(in);
					var pixels = ints(in);
					if(in.bad() || palette == null || pixels == null) return null;
					element.palette = palette;
					element.pixels = pixels;
					if(!readProcessors(in, programs, element.processors, ox, oy)) return null;
					elements.add(element);
				}
				case elementPixel -> {
					var element = new ArtSnapshot.Pixel(x + ox, y + oy);
					element.w = w;
					element.h = h;
					element.color = in.i32();
					if(in.bad()) return null;
					elements.add(element);
				}
				default -> {
					return null;
				}
			}
		}
		if(in.remaining() != 0) return null;
		return elements;
	}

	private static boolean readProcessors(Reader in, Seq<Program> programs, Seq<ArtSnapshot.Processor> into, int ox, int oy) {
		int count = in.i32();
		if(in.bad() || count < 0 || count > in.remaining() / 12) return false;

		for (int i = 0; i < count; i++) {
			int index = in.i32();
			int x = in.i32(), y = in.i32();
			if(in.bad() || index < 0 || index >= programs.size) return false;
			var program = programs.get(index);
			into.add(new ArtSnapshot.Processor(x + ox, y + oy, new ArtProgram(program.code(), program.maxSides())));
		}
		return true;
	}

	private static @Nullable Seq<ArtSnapshot.Part> readParts(Reader in) {
		int count = in.i32();
		if(in.bad() || count < 0 || count > in.remaining() / 16) return null;

		var parts = new Seq<ArtSnapshot.Part>();
		for (int i = 0; i < count; i++) {
			int x = in.i32();
			int y = in.i32();
			var prefix = in.bytes(8);
			if(in.bad() || prefix == null) return null;
			parts.add(new ArtSnapshot.Part(x, y, hex(prefix)));
		}
		if(in.remaining() != 0) return null;
		return parts;
	}

	private static @Nullable int[] ints(Reader in) {
		int count = in.i32();
		if(in.bad() || count < 0 || count > in.remaining() / 4) return null;
		var values = new int[count];
		for (int i = 0; i < count; i++) values[i] = in.i32();
		if(in.bad()) return null;
		return values;
	}

	private static boolean magic(Reader in) {
		if(in.remaining() < magic.length) return false;
		for (byte value : magic) {
			if(in.i8() != (value & 0xff)) return false;
		}
		return true;
	}

	private static String hex(byte[] bytes) {
		var out = new StringBuilder(bytes.length * 2);
		for (byte value : bytes) {
			out.append(Character.forDigit((value >> 4) & 0xf, 16)).append(Character.forDigit(value & 0xf, 16));
		}
		return out.toString();
	}

	private static @Nullable byte[] prefixBytes(String hash) {
		if(hash == null || hash.length() < 16) return null;
		var bytes = new byte[8];
		for (int i = 0; i < bytes.length; i++) {
			int hi = Character.digit(hash.charAt(i * 2), 16);
			int lo = Character.digit(hash.charAt(i * 2 + 1), 16);
			if(hi < 0 || lo < 0) return null;
			bytes[i] = (byte) ((hi << 4) | lo);
		}
		return bytes;
	}

	private record Program(String code, int maxSides, String unitHash) {}
	private record Key(String code, int maxSides) {}

	private static final class Dictionary {

		final Seq<Program> programs = new Seq<>();
		private final ObjectMap<Key, Integer> index = ObjectMap.of();

		int add(ArtSnapshot.Processor processor) {
			var program = processor.program;
			String code = program == null ? "" : program.code;
			var key = new Key(code, processor.maxSides);
			var existing = index.get(key);
			if(existing != null) return existing;

			String unitHash = UnitHasher.hash(program);
			int id = programs.size;
			programs.add(new Program(code, processor.maxSides, unitHash == null ? "" : unitHash));
			index.put(key, id);
			return id;
		}
	}

	private static final class Writer {

		private byte[] data;
		private int size;

		Writer(int capacity) {
			this.data = new byte[Math.max(16, capacity)];
		}

		int size() {
			return size;
		}

		void i32(int value) {
			ensure(4);
			data[size++] = (byte) (value >>> 24);
			data[size++] = (byte) (value >>> 16);
			data[size++] = (byte) (value >>> 8);
			data[size++] = (byte) value;
		}

		void bytes(byte[] value) {
			ensure(value.length);
			System.arraycopy(value, 0, data, size, value.length);
			size += value.length;
		}

		void str(String value) {
			byte[] utf8 = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
			i32(utf8.length);
			bytes(utf8);
		}

		void ints(int[] values) {
			i32(values == null ? 0 : values.length);
			if(values == null) return;
			ensure(values.length * 4);
			for (int value : values) {
				data[size++] = (byte) (value >>> 24);
				data[size++] = (byte) (value >>> 16);
				data[size++] = (byte) (value >>> 8);
				data[size++] = (byte) value;
			}
		}

		void section(int id, Writer body) {
			i32(id);
			i32(body.size);
			bytes(body.toArray());
		}

		byte[] toArray() {
			return Arrays.copyOf(data, size);
		}

		private void ensure(int extra) {
			if(size + extra <= data.length) return;
			data = Arrays.copyOf(data, Math.max(data.length * 2, size + extra));
		}
	}

	private static final class Reader {

		private final byte[] data;
		private final int end;
		private int pos;
		private boolean bad;

		Reader(byte[] data) {
			this(data, 0, data.length);
		}

		private Reader(byte[] data, int from, int to) {
			this.data = data;
			this.pos = from;
			this.end = to;
		}

		int remaining() {
			return end - pos;
		}

		boolean bad() {
			return bad;
		}

		int i8() {
			if(remaining() < 1) {
				bad = true;
				return 0;
			}
			return data[pos++] & 0xff;
		}

		int i32() {
			if(remaining() < 4) {
				bad = true;
				return 0;
			}
			int value = ((data[pos] & 0xff) << 24) | ((data[pos + 1] & 0xff) << 16)
					| ((data[pos + 2] & 0xff) << 8) | (data[pos + 3] & 0xff);
			pos += 4;
			return value;
		}

		@Nullable byte[] bytes(int count) {
			if(count < 0 || count > remaining()) {
				bad = true;
				return null;
			}
			var value = Arrays.copyOfRange(data, pos, pos + count);
			pos += count;
			return value;
		}

		@Nullable String str() {
			int length = i32();
			if(bad || length < 0 || length > remaining()) {
				bad = true;
				return null;
			}
			String value = new String(data, pos, length, StandardCharsets.UTF_8);
			pos += length;
			return value;
		}

		@Nullable Reader sub(int length) {
			if(length < 0 || length > remaining()) {
				bad = true;
				return null;
			}
			var reader = new Reader(data, pos, pos + length);
			pos += length;
			return reader;
		}
	}
}
