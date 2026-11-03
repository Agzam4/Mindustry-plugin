package agzam4.geo;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import com.maxmind.db.Reader;

import agzam4.utils.Log;
import agzam4gen.config.GeoConfig;
import agzam4proc.lib.PVars;
import arc.Events;
import arc.files.Fi;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Http;
import arc.util.Nullable;
import arc.util.Threads;
import arc.util.Time;
import arc.util.Timer;
import arc.util.io.Streams;
import arc.util.serialization.Jval;
import arc.util.serialization.Jval.Jformat;
import mindustry.game.EventType.DisposeEvent;

/**
 * Downloads, updates and queries local MMDB databases
 */
public final class GeoIp {

	public static final Fi dir = PVars.dataDirectory.child("geo");

	private static final Pattern ipv4Pattern = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
	private static final Pattern bracePattern = Pattern.compile("\\{([^{}]+)\\}");
	private static final Pattern atPattern = Pattern.compile("@(yyyy|yy|mm|dd|HH|MM|ss|epoch|timestamp)([+-]\\d+)?");
	private static final Pattern tokenPattern = Pattern.compile("^(yyyy|yy|mm|dd|HH|MM|ss|epoch|timestamp)([+-]\\d+)?$");

	private static final AtomicBoolean updating = new AtomicBoolean();
	private static volatile Seq<UrlSource> sources = new Seq<>();
	private static volatile Seq<Database> databases = new Seq<>();
	private static volatile BotCriterion criterion = BotCriterion.empty;
	private static volatile String criterionKey = "";

	private GeoIp() {}

	public static void init() {
		try {
			dir.mkdirs();
			refreshCriterion(true);

			Seq<UrlSource> parsed = parseSources();
			ObjectSet<String> expected = new ObjectSet<>();
			for (int i = 0; i < parsed.size; i++) expected.add(parsed.get(i).fileName);
			cleanup(expected);

			Seq<Database> loaded = new Seq<>();
			int opened = 0;
			for (int i = 0; i < parsed.size; i++) {
				UrlSource source = parsed.get(i);
				if (open(source.database)) opened++;
				loaded.add(source.database);
			}
			for (Fi file : dir.list()) {
				String name = file.name();
				if (!name.toLowerCase(Locale.ROOT).endsWith(".mmdb")) continue;
				if (isManaged(name)) continue;
				Database database = new Database(file);
				if (open(database)) opened++;
				loaded.add(database);
			}

			sources = parsed;
			databases = loaded;

			Log.info("[geo] @ database file(s), @ loaded", loaded.size, opened);
			if (opened == 0) Log.warn("[geo] No MMDB databases loaded, IP geo lookup is disabled");

			schedule(parsed);

			Events.on(DisposeEvent.class, e -> dispose());
		} catch (Throwable t) {
			Log.err("[geo] Initialization failed: @", message(t));
		}
	}

	public static void dispose() {
		for (int i = 0; i < databases.size; i++) {
			databases.get(i).close();
		}
		databases.clear();
		sources.clear();
	}

	public static BotCriterion criterion() {
		refreshCriterion(false);
		return criterion;
	}

	public static boolean isBot(String ip) {
		BotCriterion criterion = criterion();
		if (criterion.isEmpty()) return false;
		return criterion.matches(lookup(ip));
	}

	public static @Nullable GeoInfo lookup(String ip) {
		InetAddress address = parseAddress(ip);
		if (address == null) return null;

		GeoInfo result = null;
		for (int i = 0; i < databases.size; i++) {
			Database database = databases.get(i);
			Map<?, ?> map = database.lookup(address);
			if (map == null || map.isEmpty()) continue;
			if (result == null) result = new GeoInfo();
			merge(result, map);
		}
		return result == null || result.isEmpty() ? null : result;
	}

	public static @Nullable GeoInfo[] lookupAll(String[] ips) {
		if (ips == null) return null;
		GeoInfo[] result = new GeoInfo[ips.length];
		for (int i = 0; i < ips.length; i++) result[i] = lookup(ips[i]);
		return result;
	}

	private static void schedule(Seq<UrlSource> parsed) {
		if (parsed.isEmpty()) return;

		boolean missing = false;
		for (int i = 0; i < parsed.size; i++) {
			if (!parsed.get(i).database.file.exists()) missing = true;
		}

		int minutes = GeoConfig.updateIntervalMinutes;
		if (minutes <= 0) {
			if (missing) {
				Log.warn("[geo] Databases are not downloaded yet, but updateIntervalMinutes = 0 (auto updates disabled)");
			}
			return;
		}

		float interval = Math.max(1, minutes) * 60f;
		float delay = missing ? 2f : 10f;
		Timer.schedule(new Timer.Task() {
			@Override
			public void run() {
				triggerUpdate();
			}
		}, delay, interval);
		Log.info("[geo] Update scheduler started: every @ minute(s)", minutes);
	}

	private static void triggerUpdate() {
		if (!updating.compareAndSet(false, true)) return;
		Threads.daemon("geo-update", () -> {
			try {
				updateAll();
			} finally {
				updating.set(false);
			}
		});
	}

	private static void updateAll() {
		for (int i = 0; i < sources.size; i++) {
			UrlSource source = sources.get(i);
			try {
				update(source);
			} catch (Throwable t) {
				Log.err("[geo] Failed to update @: @", source.template, message(t));
			}
		}
	}

	private static void update(UrlSource source) throws Exception {
		long now = Time.millis();
		String url = resolveTemplate(source.template, now);
		if (url == null) throw new IOException("Cannot resolve URL template: " + source.template);

		Fi target = source.database.file;
		Fi stateFile = dir.child(target.name() + ".state");
		Jval state = readState(stateFile);

		boolean exists = target.exists() && source.database.reader != null;
		String prevResolved = state.getString("resolved", "");
		boolean same = url.equals(prevResolved);

		if (exists && same && !GeoConfig.updateSameUrl) {
			state.put("lastCheck", now);
			writeState(stateFile, state);
			return;
		}

		boolean conditional = exists && same && GeoConfig.updateSameUrl;
		Fi download = dir.child(target.name() + ".download");
		Fi unpacked = dir.child(target.name() + ".unpacked");

		int timeout = Math.max(5, GeoConfig.downloadTimeoutSeconds) * 1000;
		Http.HttpRequest request = Http.get(url)
				.timeout(timeout)
				.redirects(true)
				.header("Accept", "*/*");

		if (conditional) {
			String etag = state.getString("etag", null);
			String modified = state.getString("lastModified", null);
			if (etag != null && !etag.isEmpty()) request.header("If-None-Match", etag);
			if (modified != null && !modified.isEmpty()) request.header("If-Modified-Since", modified);
		}

		Throwable[] errorHolder = new Throwable[1];
		request.error(err -> errorHolder[0] = err);

		request.block(res -> {
			if (res.getStatus() == Http.HttpStatus.NOT_MODIFIED) {
				state.put("resolved", url);
				state.put("lastCheck", now);
				writeState(stateFile, state);
				return;
			}

			if (res.getStatus() != Http.HttpStatus.OK) {
				throw new IOException("HTTP " + res.getStatus().code + " for " + url);
			}

			download.delete();
			unpacked.delete();
			try {
				try (var in = res.getResultAsStream(); var out = download.write(false)) {
					Streams.copy(in, out);
				}

				Fi candidate = download;
				if (!isValid(download)) candidate = unpack(download, unpacked);
				if (!isValid(candidate)) throw new IOException("Downloaded file is not a valid MMDB: " + url);

				replace(candidate, target);
				if (!open(source.database)) throw new IOException("Cannot open downloaded database: " + target.name());

				state.put("urlTemplate", source.template);
				state.put("resolved", url);
				state.put("lastCheck", now);
				state.put("lastUpdate", now);
				String etag = res.getHeader("ETag");
				if (etag != null) state.put("etag", etag);
				String lastMod = res.getHeader("Last-Modified");
				if (lastMod != null) state.put("lastModified", lastMod);
				writeState(stateFile, state);

				Log.info("[geo] Updated @ (@ MB) from @", target.name(), target.length() / (1024 * 1024), url);
			} finally {
				download.delete();
				unpacked.delete();
			}
		});

		if (errorHolder[0] != null) {
			if (errorHolder[0] instanceof Exception e) throw e;
			throw new RuntimeException(errorHolder[0]);
		}
	}

	private static boolean open(Database database) {
		if (!database.file.exists()) return false;
		Reader reader = null;
		try {
			reader = new Reader(database.file.file());
			String type = reader.getMetadata().getDatabaseType();
			database.lock.writeLock().lock();
			try {
				Reader previous = database.reader;
				database.reader = reader;
				database.type = type;
				if (previous != null) {
					try {
						previous.close();
					} catch (IOException ignored) {}
				}
				reader = null;
			} finally {
				database.lock.writeLock().unlock();
			}
			return true;
		} catch (Exception e) {
			if (reader != null) {
				try {
					reader.close();
				} catch (IOException ignored) {}
			}
			Log.err("[geo] Cannot read database @: @", database.file.name(), message(e));
			return false;
		}
	}

	static String resolveTemplate(String template, long millis) {
		ZonedDateTime time = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC);
		return replaceAt(replaceBrace(template, time, millis), time, millis);
	}

	private static String replaceBrace(String input, ZonedDateTime time, long millis) {
		Matcher matcher = bracePattern.matcher(input);
		StringBuilder result = new StringBuilder();
		while (matcher.find()) {
			String inner = matcher.group(1).trim();
			Matcher token = tokenPattern.matcher(inner);
			String value = token.matches() ? formatToken(token.group(1), token.group(2), time, millis) : null;
			matcher.appendReplacement(result, Matcher.quoteReplacement(value == null ? matcher.group() : value));
		}
		matcher.appendTail(result);
		return result.toString();
	}

	private static String replaceAt(String input, ZonedDateTime time, long millis) {
		Matcher matcher = atPattern.matcher(input);
		StringBuilder result = new StringBuilder();
		while (matcher.find()) {
			String value = formatToken(matcher.group(1), matcher.group(2), time, millis);
			matcher.appendReplacement(result, Matcher.quoteReplacement(value == null ? matcher.group() : value));
		}
		matcher.appendTail(result);
		return result.toString();
	}

	private static String formatToken(String name, String offsetText, ZonedDateTime time, long millis) {
		int offset = 0;
		if (offsetText != null && !offsetText.isEmpty()) {
			try {
				offset = Integer.parseInt(offsetText);
			} catch (NumberFormatException e) {
				return null;
			}
		}
		return switch (name) {
			case "yyyy" -> String.format(Locale.ROOT, "%04d", time.plusYears(offset).getYear());
			case "yy" -> String.format(Locale.ROOT, "%02d", Math.floorMod(time.plusYears(offset).getYear(), 100));
			case "mm" -> String.format(Locale.ROOT, "%02d", time.plusMonths(offset).getMonthValue());
			case "dd" -> String.format(Locale.ROOT, "%02d", time.plusDays(offset).getDayOfMonth());
			case "HH" -> String.format(Locale.ROOT, "%02d", time.plusHours(offset).getHour());
			case "MM" -> String.format(Locale.ROOT, "%02d", time.plusMinutes(offset).getMinute());
			case "ss" -> String.format(Locale.ROOT, "%02d", time.plusSeconds(offset).getSecond());
			case "epoch" -> Long.toString(time.toEpochSecond() + offset);
			case "timestamp" -> Long.toString(millis + offset);
			default -> null;
		};
	}

	private static boolean isValid(Fi file) {
		if (!file.exists() || file.length() == 0) return false;
		try (Reader reader = new Reader(file.file())) {
			return reader.getMetadata() != null;
		} catch (Exception e) {
			return false;
		}
	}

	private static Fi unpack(Fi source, Fi unpacked) throws IOException {
		byte[] magic = magic(source, 4);
		if (magic.length == 4 && magic[0] == 'P' && magic[1] == 'K' && magic[2] == 3 && magic[3] == 4) {
			unzip(source, unpacked);
			return unpacked;
		}

		if (magic.length >= 2 && (magic[0] & 0xFF) == 0x1F && (magic[1] & 0xFF) == 0x8B) {
			unpacked.delete();
			try (var in = new GZIPInputStream(new BufferedInputStream(source.read()));
					var out = unpacked.write(false)) {
				Streams.copy(in, out);
			}
			if (isTar(unpacked)) {
				Fi extracted = dir.child(unpacked.name() + ".mmdb");
				untar(unpacked, extracted);
				unpacked.delete();
				extracted.moveTo(unpacked);
			}
			return unpacked;
		}

		if (isTar(source)) {
			untar(source, unpacked);
			return unpacked;
		}
		return source;
	}

	private static void unzip(Fi source, Fi target) throws IOException {
		if (extractZipEntry(source, target, true)) return;
		if (extractZipEntry(source, target, false)) return;
		throw new IOException("Zip archive contains no files: " + source.name());
	}

	private static boolean extractZipEntry(Fi source, Fi target, boolean requireMmdb) throws IOException {
		try (var zip = new ZipInputStream(new BufferedInputStream(source.read()))) {
			ZipEntry entry;
			while ((entry = zip.getNextEntry()) != null) {
				if (entry.isDirectory()) continue;
				if (requireMmdb && !entry.getName().toLowerCase(Locale.ROOT).endsWith(".mmdb")) continue;
				target.delete();
				try (var out = target.write(false)) {
					Streams.copy(zip, out);
				}
				return true;
			}
		}
		return false;
	}

	private static boolean isTar(Fi file) throws IOException {
		try (var in = file.read()) {
			byte[] header = new byte[512];
			if (!readFully(in, header)) return false;
			return header[257] == 'u' && header[258] == 's' && header[259] == 't' && header[260] == 'a' && header[261] == 'r';
		}
	}

	private static void untar(Fi source, Fi target) throws IOException {
		target.delete();
		try (var in = new BufferedInputStream(source.read())) {
			byte[] header = new byte[512];
			while (readFully(in, header)) {
				if (header[0] == 0) break;
				String name = nulString(header, 0, 100);
				long size = octal(header, 124, 12);
				boolean directory = header[156] == '5' || name.endsWith("/");

				if (!directory && name.toLowerCase(Locale.ROOT).endsWith(".mmdb")) {
					try (var out = target.write(false)) {
						copyFixed(in, out, size);
					}
					skipFully(in, padding(size));
					return;
				}
				skipFully(in, size + padding(size));
			}
		}
		throw new IOException("Tar archive contains no MMDB file: " + source.name());
	}

	private static long padding(long size) {
		return (512 - (size % 512)) % 512;
	}

	private static String nulString(byte[] bytes, int offset, int length) {
		int end = offset;
		while (end < offset + length && bytes[end] != 0) end++;
		return new String(bytes, offset, end - offset, StandardCharsets.UTF_8).trim();
	}

	private static long octal(byte[] bytes, int offset, int length) {
		String value = new String(bytes, offset, length, StandardCharsets.US_ASCII).trim();
		int end = 0;
		while (end < value.length() && value.charAt(end) >= '0' && value.charAt(end) <= '7') end++;
		if (end == 0) return 0;
		try {
			return Long.parseLong(value.substring(0, end), 8);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static void copyFixed(InputStream in, OutputStream out, long length) throws IOException {
		byte[] buffer = new byte[8192];
		long left = length;
		while (left > 0) {
			int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
			if (read < 0) throw new IOException("Unexpected end of archive");
			out.write(buffer, 0, read);
			left -= read;
		}
	}

	private static void skipFully(InputStream in, long length) throws IOException {
		long left = length;
		while (left > 0) {
			long skipped = in.skip(left);
			if (skipped <= 0) {
				if (in.read() < 0) return;
				skipped = 1;
			}
			left -= skipped;
		}
	}

	private static boolean readFully(InputStream in, byte[] buffer) throws IOException {
		int offset = 0;
		while (offset < buffer.length) {
			int read = in.read(buffer, offset, buffer.length - offset);
			if (read < 0) return false;
			offset += read;
		}
		return true;
	}

	private static byte[] magic(Fi file, int length) throws IOException {
		byte[] result = new byte[length];
		int offset = 0;
		try (var in = file.read()) {
			while (offset < length) {
				int read = in.read(result, offset, length - offset);
				if (read < 0) break;
				offset += read;
			}
		}
		if (offset == length) return result;
		byte[] shorter = new byte[offset];
		System.arraycopy(result, 0, shorter, 0, offset);
		return shorter;
	}

	private static void replace(Fi source, Fi target) {
		target.delete();
		source.moveTo(target);
	}

	private static Jval readState(Fi file) {
		if (!file.exists()) return Jval.newObject();
		try {
			return Jval.read(file.readString());
		} catch (Throwable e) {
			Log.warn("[geo] Cannot read state @: @", file.name(), message(e));
			return Jval.newObject();
		}
	}

	private static void writeState(Fi file, Jval state) {
		try {
			file.writeString(state.toString(Jformat.hjson));
		} catch (Throwable e) {
			Log.warn("[geo] Cannot save state @: @", file.name(), message(e));
		}
	}

	private static Seq<UrlSource> parseSources() {
		Seq<UrlSource> result = new Seq<>();
		String raw = GeoConfig.databaseUrls;
		if (raw == null) return result;

		int index = 0;
		for (String line : raw.split("[\\r\\n]+")) {
			String template = line.trim();
			if (template.isEmpty() || template.startsWith("#")) continue;
			result.add(new UrlSource(template, "auto-" + (index++) + "-" + slug(template) + ".mmdb"));
		}
		return result;
	}

	private static String slug(String template) {
		String value = template;
		int query = value.indexOf('?');
		if (query >= 0) value = value.substring(0, query);
		int hash = value.indexOf('#');
		if (hash >= 0) value = value.substring(0, hash);
		int slash = value.lastIndexOf('/');
		if (slash >= 0) value = value.substring(slash + 1);

		value = value.replaceAll("\\{([^{}]*)\\}", "$1").replace("@", "-");
		value = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-").replaceAll("-+", "-");
		while (value.startsWith("-")) value = value.substring(1);
		while (value.endsWith("-")) value = value.substring(0, value.length() - 1);
		if (value.endsWith(".mmdb")) value = value.substring(0, value.length() - 5);
		if (value.isEmpty()) value = "db";
		if (value.length() > 80) value = value.substring(0, 80);
		return value;
	}

	private static void cleanup(ObjectSet<String> expected) {
		for (Fi file : dir.list()) {
			String name = file.name();
			if (name.endsWith(".mmdb") && isManaged(name) && !expected.contains(name)) {
				Log.warn("[geo] Removing stale database @", name);
				file.delete();
				dir.child(name + ".state").delete();
			}
			if (name.endsWith(".mmdb.state") && isManaged(name.substring(0, name.length() - ".state".length()))
					&& !expected.contains(name.substring(0, name.length() - ".state".length()))) {
				file.delete();
			}
		}
	}

	private static boolean isManaged(String name) {
		return name.startsWith("auto-") && name.endsWith(".mmdb");
	}

	private static void refreshCriterion(boolean force) {
		String key = String.valueOf(GeoConfig.botCriterion) + "\u0000" + String.valueOf(GeoConfig.botCriterionMode);
		if (!force && key.equals(criterionKey)) return;
		synchronized (GeoIp.class) {
			if (!force && key.equals(criterionKey)) return;
			criterion = BotCriterion.parse(GeoConfig.botCriterion, GeoConfig.botCriterionMode);
			criterionKey = key;
		}
	}

	private static InetAddress parseAddress(String ip) {
		if (ip == null) return null;
		ip = ip.trim();
		if (ip.isEmpty() || ip.startsWith("steam:")) return null;

		Matcher ipv4 = ipv4Pattern.matcher(ip);
		if (ipv4.matches()) {
			for (int i = 1; i <= 4; i++) {
				if (Integer.parseInt(ipv4.group(i)) > 255) return null;
			}
		} else if (ip.indexOf(':') < 0) {
			return null;
		}

		try {
			return InetAddress.getByName(ip);
		} catch (UnknownHostException e) {
			return null;
		}
	}

	private static void merge(GeoInfo info, Map<?, ?> map) {
		info.raw = map;
		for (Map.Entry<?, ?> entry : map.entrySet()) {
			if (entry.getKey() == null || entry.getValue() == null) continue;
			String key = entry.getKey().toString();
			Object value = entry.getValue();
			if (value instanceof String string && string.isEmpty()) continue;

			switch (key.toLowerCase(Locale.ROOT)) {
				case "country_code", "country_iso_code", "countrycode" -> info.countryCode = text(value);
				case "country_name", "country", "countryname" -> info.country = text(value);
				case "state1", "region", "subdivision_1_name", "state" -> info.region = text(value);
				case "state2", "district", "subdivision_2_name" -> info.district = text(value);
				case "city", "city_name", "cityname" -> info.city = text(value);
				case "timezone" -> info.timezone = text(value);
				case "postcode", "postal_code", "postalcode" -> info.postcode = text(value);
				case "autonomous_system_number", "asn" -> info.asn = integer(value);
				case "autonomous_system_organization", "asn_organization", "organization" -> info.asnOrganization = text(value);
				case "latitude", "lat" -> info.latitude = decimal(value);
				case "longitude", "lon", "lng" -> info.longitude = decimal(value);
			}
		}
	}

	private static String text(Object value) {
		return value instanceof String string ? string : String.valueOf(value);
	}

	private static Integer integer(Object value) {
		if (value instanceof Number number) return number.intValue();
		try {
			return Integer.valueOf(String.valueOf(value).trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static Float decimal(Object value) {
		if (value instanceof Number number) return number.floatValue();
		try {
			return Float.valueOf(String.valueOf(value).trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static String message(Throwable throwable) {
		return throwable.getMessage() == null ? throwable.getClass().getSimpleName() : throwable.getMessage();
	}

	private static final class UrlSource {
		final String template;
		final String fileName;
		final Database database;

		UrlSource(String template, String fileName) {
			this.template = template;
			this.fileName = fileName;
			this.database = new Database(dir.child(fileName));
		}
	}

	private static final class Database {
		final Fi file;
		final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
		volatile Reader reader;
		volatile String type;

		Database(Fi file) {
			this.file = file;
		}

		void close() {
			lock.writeLock().lock();
			try {
				if (reader != null) {
					try {
						reader.close();
					} catch (IOException ignored) {}
					reader = null;
				}
			} finally {
				lock.writeLock().unlock();
			}
		}

		Map<?, ?> lookup(InetAddress address) {
			Reader current = reader;
			if (current == null) return null;
			lock.readLock().lock();
			try {
				return current.get(address, Map.class);
			} catch (IOException | RuntimeException e) {
				Log.warn("[geo] Lookup failed in @: @", file.name(), message(e));
				return null;
			} finally {
				lock.readLock().unlock();
			}
		}
	}
}
