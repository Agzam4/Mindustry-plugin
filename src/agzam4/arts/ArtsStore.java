package agzam4.arts;

import java.sql.SQLException;

import agzam4.api.auth.SensitiveData;
import agzam4.api.auth.SensitiveData.SensitiveType;
import agzam4.database.Database;
import agzam4.database.Table;
import agzam4.utils.Log;
import agzam4gen.config.ArtsConfig;
import agzam4proc.lib.PVars;
import arc.files.Fi;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.Time;
import mindustry.net.Administration.PlayerInfo;

public class ArtsStore {

	public static final Fi dir = PVars.dataDirectory.child("arts");

	public static Database database;
	public static Table<Art> table;
	private static int nextId = 1;

	/** non-superseded */
	public static final Seq<Art> arts = Seq.with();
	/** <contentHash, art> */
	private static final ObjectMap<String, Art> byHash = ObjectMap.of();

	private static volatile boolean unavailable;
	private static int unavailableReports;

	public static void init() {
		arts.clear();
		byHash.clear();
		nextId = 1;
		unavailable = false;
		unavailableReports = 0;

		try {
			var dbFile = dir.child(ArtsConfig.database);
			dbFile.parent().mkdirs();
			database = new Database(dbFile);
			table = database.createTable("arts", Art.class);
		} catch (Throwable t) {
			unavailable = true;
			Log.err(t);
			return;
		}

		try {
			database.queryCons("SELECT id, kind, artKey, x, y, w, h, blocks, contentHash, status, reason, moderator, author, authorIp, createdAt, reviewedAt, supersededBy, pHash, format FROM arts", r -> {
				try {
					while (r.next()) {
						var art = new Art();
						art.id = r.getInt("id");
						art.kind = r.getString("kind");
						art.artKey = r.getInt("artKey");
						art.x = r.getInt("x");
						art.y = r.getInt("y");
						art.w = r.getInt("w");
						art.h = r.getInt("h");
						art.blocks = r.getInt("blocks");
						art.contentHash = r.getString("contentHash");
						art.status = r.getString("status");
						art.reason = r.getString("reason");
						art.moderator = r.getInt("moderator");
						art.author = r.getInt("author");
						art.authorIp = r.getInt("authorIp");
						art.createdAt = r.getLong("createdAt");
						art.reviewedAt = r.getLong("reviewedAt");
						art.supersededBy = r.getInt("supersededBy");
						try {
							art.pHash = r.getLong("pHash");
						} catch (Throwable ignored) {}
						try {
							art.format = r.getInt("format");
						} catch (Throwable ignored) {}

						nextId = Math.max(nextId, art.id + 1);
						if (art.contentHash != null && !art.contentHash.isEmpty()) {
							byHash.put(art.contentHash, art);
						}
						if (art.superseded()) continue;
						arts.add(art);
						art.supersededBy = -1;
					}
				} catch (Throwable e) {
					Log.err(e);
				}
			});
			Log.info("[blue]@[] arts loaded", arts.size);
		} catch (Throwable t) {
			Log.err(t);
		}
	}

	private static void reportUnavailable() {
		if(unavailableReports == 0) {
			Log.err("storage inaccessible - skipped");
		}
		unavailableReports++;
	}

	public static boolean available() {
		return !unavailable;
	}

	public static void flush() {
		
	}

	public static @Nullable Art get(int id) {
		for(var art : arts) {
			if(art.id == id) return art;
		}
		return null;
	}

	public static ArtStatus status(@Nullable Art art) {
		return art == null ? ArtStatus.pending : ArtStatus.of(art.status);
	}

	public static @Nullable Art byHash(String contentHash) {
		if(contentHash == null || contentHash.isEmpty()) return null;
		var art = byHash.get(contentHash);
		return art != null && !art.superseded() ? art : null;
	}

	public static boolean known(String contentHash) {
		if(contentHash == null || contentHash.isEmpty()) return false;
		var art = byHash.get(contentHash);
		return art != null && !art.superseded();
	}

	public static int count(@Nullable ArtStatus status) {
		if(status == null) return arts.size;
		int count = 0;
		for(var art : arts) {
			if(ArtStatus.of(art.status) == status) count++;
		}
		return count;
	}

	public static int count() {
		return arts.size;
	}

	public static Seq<Art> page(@Nullable ArtStatus status, int offset, int limit) {
		var result = Seq.<Art>with();
		if(limit <= 0) return result;

		int step = 0;
		for(int i = arts.size - 1; i >= 0; i--) {
			var art = arts.get(i);
			if(status != null && ArtStatus.of(art.status) != status) continue;
			if(step++ < Math.max(0, offset)) continue;
			result.add(art);
			if(result.size >= limit) break;
		}
		return result;
	}

	public static @Nullable byte[] payload(int id) {
		if(database == null) return null;
		return database.query("SELECT payload FROM arts WHERE id = ?", r -> {
			try {
				if(r.next()) return r.getBytes(1);
			} catch (SQLException e) {
				Log.err(e);
			}
			return null;
		}, id);
	}

	public static ObjectMap<Integer, byte[]> payloads(Seq<Integer> ids) {
		var out = ObjectMap.<Integer, byte[]>of();
		if(database == null || ids.isEmpty()) return out;
		var sb = new StringBuilder("SELECT id, payload FROM arts WHERE id IN (");
		for(int i = 0; i < ids.size; i++) {
			if (i > 0) sb.append(',');
			sb.append('?');
		}
		sb.append(')');
		Object[] args = new Object[ids.size];
		for(int i = 0; i < ids.size; i++) args[i] = ids.get(i);
		database.queryCons(sb.toString(), r -> {
			try {
				while(r.next()) {
					int id = r.getInt(1);
					byte[] b = r.getBytes(2);
					if (b != null) out.put(id, b);
				}
			} catch (Throwable e) {
				Log.err(e);
			}
		}, args);
		return out;
	}

	public static @Nullable ArtSnapshot snapshotModel(@Nullable Art art) {
		if(art == null) return null;
		if(unavailable) {
			reportUnavailable();
			return null;
		}
		byte[] payload = payload(art.id);
		if(payload == null) return null;
		return ArtCodec.decode(payload);
	}

	public static @Nullable String snapshot(@Nullable Art art) {
		var model = snapshotModel(art);
		return model == null ? null : ArtCodec.toJson(model);
	}

	public static ObjectMap<Integer, ArtSnapshot> snapshotModels(Seq<Art> arts) {
		var out = ObjectMap.<Integer, ArtSnapshot>of();
		if(arts == null || arts.isEmpty()) return out;
		if(unavailable) {
			reportUnavailable();
			return out;
		}
		var ids = new Seq<Integer>(arts.size);
		for(var art : arts) ids.add(art.id);
		ObjectMap<Integer, byte[]> payloads = payloads(ids);
		for(var art : arts) {
			var payload = payloads.get(art.id);
			if (payload == null) continue;
			var model = ArtCodec.decode(payload);
			if (model != null) out.put(art.id, model);
		}
		return out;
	}

	public static boolean superseded(@Nullable Art art) {
		return art != null && art.superseded();
	}

	public static synchronized @Nullable Art submit(@Nullable ArtSnapshot snapshot, int author, int authorIp) {
		if(snapshot == null) {
			if(ArtsConfig.debug) Log.info("submit called with null snapshot");
			return null;
		}
		if(unavailable) {
			reportUnavailable();
			return null;
		}
		String hash = snapshot.contentHash;
		if(hash == null || hash.isEmpty()) {
			if(ArtsConfig.debug) Log.info("empty contentHash");
			return null;
		}

		if(ArtsConfig.debug) {
			Log.info("submit: kind=@, @x@, blocks=@, parts=@, hash=@, author=@", 
					snapshot.kind, snapshot.w, snapshot.h, snapshot.blocks, snapshot.parts.size, hash, author);
		}

		byte[] payload = ArtCodec.encode(snapshot);
		if (payload == null) {
			Log.err("snapshot (@ @x@, @ blocks) not encoded - art not accepted", snapshot.kind, snapshot.w, snapshot.h, snapshot.blocks);
			return null;
		}

		var existing = byHash.get(hash);
		if (existing != null && !existing.superseded()) {
			if (ArtsConfig.debug) {
				Log.info("snapshot already matches existing Art #@ (status: @)", existing.id, existing.status);
			}
			return existing;
		}

		Art touching = null;
		ArtSnapshot mergedSnapshot = null;
		for (int i = 0; i < arts.size; i++) {
			var candidate = arts.get(i);
			if (candidate.superseded()) continue;
			var oldModel = snapshotModel(candidate);
			if (oldModel == null) {
				if (ArtsConfig.debug) Log.info("candidate Art #@ payload failed to decode", candidate.id);
				continue;
			}
			var merged = ArtSnapshot.mergePuzzles(oldModel, snapshot);
			if (ArtsConfig.debug) {
				Log.info("merge with Art #@: @", candidate.id,
						merged == null ? "null" : (merged.w + "x" + merged.h + ", blocks=" + merged.blocks + ", hash=" + merged.contentHash));
			}
			if (merged != null) {
				touching = candidate;
				mergedSnapshot = merged;
				break;
			}
		}

		if (touching != null && mergedSnapshot != null) {
			byte[] mergedPayload = ArtCodec.encode(mergedSnapshot);
			if (mergedPayload != null) {
				if (touching.contentHash != null) {
					byHash.remove(touching.contentHash);
				}
				touching.x = 0;
				touching.y = 0;
				touching.w = mergedSnapshot.w;
				touching.h = mergedSnapshot.h;
				touching.blocks = mergedSnapshot.blocks;
				touching.contentHash = mergedSnapshot.contentHash;
				touching.pHash = ArtPHash.compute(mergedSnapshot);
				if (ArtStatus.of(touching.status) != ArtStatus.rejected) {
					touching.status = ArtStatus.pending.name();
					touching.reviewedAt = 0L;
				}
				touching.createdAt = Time.millis();
				touching.format = ArtCodec.format;
				touching.payload = mergedPayload;

				table.put(touching);
				touching.payload = null;

				byHash.put(touching.contentHash, touching);

				Log.info("Art #@ (@ @x@, @ blocks) merged puzzle piece, status: @",
						touching.id, touching.kind, touching.w, touching.h, touching.blocks, touching.status);
				return touching;
			}
		}

		if (existing != null && existing.superseded()) {
			var art = existing;
			art.kind = snapshot.kind;
			art.artKey = snapshot.key;
			art.x = 0;
			art.y = 0;
			art.w = snapshot.w;
			art.h = snapshot.h;
			art.blocks = snapshot.blocks;
			art.pHash = ArtPHash.compute(snapshot);
			art.createdAt = Time.millis();
			art.supersededBy = -1;
			art.format = ArtCodec.format;
			art.payload = payload;

			table.put(art);
			art.payload = null;

			arts.add(art);

			Log.info("Art #@ (@ @x@, @ blocks) restored, status: @", art.id, art.kind, art.w, art.h, art.blocks, art.status);
			return art;
		}

		var art = new Art();
		art.id = nextId++;
		art.kind = snapshot.kind;
		art.artKey = snapshot.key;
		art.x = 0;
		art.y = 0;
		art.w = snapshot.w;
		art.h = snapshot.h;
		art.blocks = snapshot.blocks;
		art.createdAt = Time.millis();
		art.author = author;
		art.authorIp = authorIp;
		art.contentHash = hash;
		art.pHash = ArtPHash.compute(snapshot);
		art.supersededBy = -1;
		art.format = ArtCodec.format;
		art.payload = payload;

		table.put(art);
		art.payload = null;

		arts.add(art);
		byHash.put(hash, art);

		Log.info("Art #@ (@ @x@, @ blocks) status: @", art.id, art.kind, art.w, art.h, art.blocks, art.status);
		return art;
	}

	public static synchronized boolean review(@Nullable Art art, ArtStatus status, @Nullable String reason, @Nullable PlayerInfo moderator) {
		if (unavailable) {
			reportUnavailable();
			return false;
		}
		if (art == null || art.superseded()) return false;

		var previous = ArtStatus.of(art.status);
		art.status = status.name();
		art.reason = reason == null ? "" : reason;
		art.reviewedAt = Time.millis();
		art.moderator = moderator == null ? -1 : SensitiveData.insertOrGet(moderator.id, SensitiveType.uuid);

		database.update("UPDATE arts SET status = ?, reason = ?, moderator = ?, reviewedAt = ? WHERE id = ?",
				art.status, art.reason, art.moderator, art.reviewedAt, art.id);

		if (previous == status) return true;

		if (status == ArtStatus.approved) ArtActions.onApproved(art, moderator);
		else if (status == ArtStatus.rejected) ArtActions.onRejected(art, moderator);
		else ArtActions.onReopened(art, moderator);

		return true;
	}

	private static void evict(Art art) {
		art.supersededBy = nextId;
		arts.remove(art, true);
	}
}
