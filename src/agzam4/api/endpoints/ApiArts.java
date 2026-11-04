package agzam4.api.endpoints;

import agzam4.admins.Admins;
import agzam4.api.auth.SensitiveData;
import agzam4.api.auth.SensitiveData.SensitiveType;
import agzam4.arts.Art;
import agzam4.arts.ArtStatus;
import agzam4.arts.ArtsStore;
import agzam4.commands.Permissions;
import agzam4gen.api.dependencies.Auth;
import agzam4gen.api.dependencies.BodyParm;
import agzam4proc.apt.api.ApiAnnotations.Post;
import agzam4proc.apt.api.ApiAnnotations.Router;
import agzam4proc.apt.api.ApiAnnotations.Type;
import agzam4proc.apt.api.lib.ApiResponse;
import arc.struct.Seq;
import mindustry.net.Administration.PlayerInfo;

@Router("/arts")
public class ApiArts {

	@Type
	public static class ArtInfo {

		public int id;
		/** display / canvas / pixel */
		public String kind = "";
		public int x, y, w, h;
		public long createdAt;
		/** pending / approved / rejected */
		public String status = "";
		public String reason = "";
		public int author = -1;
		public int elements;
		public String contentHash = "";
		public long pHash;

		public ArtInfo(Art art) {
			id = art.id;
			kind = art.kind;
			x = art.x;
			y = art.y;
			w = art.w;
			h = art.h;
			createdAt = art.createdAt;
			status = art.status;
			reason = art.reason;
			author = art.author;
			elements = art.blocks;
			contentHash = art.contentHash;
			pHash = art.pHash;
		}
	}

	@Type
	public static class ArtCounts {

		public int pending, approved, rejected, total;
	}

	@Post
	public static ArtInfo[] list(@Auth PlayerInfo info, @BodyParm String status, @BodyParm int offset, @BodyParm int limit) throws ApiResponse {
		if(!Admins.has(info, Permissions.manageArts)) throw ApiResponse.forbidden;
		ArtStatus wanted = ArtStatus.of(status);

		var found = Seq.<Art>with();
		for(var art : ArtsStore.arts) {
			if(wanted != null && ArtStatus.of(art.status) != wanted) continue;
			found.add(art);
		}
		found.sort((a, b) -> Integer.compare(b.id, a.id));

		int from = Math.max(0, offset);
		if(from >= found.size) return new ArtInfo[0];

		int count = Math.min(Math.min(Math.max(1, limit), 100), found.size - from);
		var result = new ArtInfo[count];
		for (int i = 0; i < count; i++) {
			result[i] = new ArtInfo(found.get(from + i));
		}
		return result;
	}

	@Post
	public static ArtCounts counts(@Auth PlayerInfo info) throws ApiResponse {
		if(!Admins.has(info, Permissions.manageArts)) throw ApiResponse.forbidden;
		
		var counts = new ArtCounts();
		for (var art : ArtsStore.arts) {
			counts.total++;
			switch (ArtStatus.of(art.status)) {
				case pending -> counts.pending++;
				case approved -> counts.approved++;
				case rejected -> counts.rejected++;
			}
		}
		return counts;
	}

	@Post
	public static String snapshot(@Auth PlayerInfo info, @BodyParm int id) throws ApiResponse {
		if(!Admins.has(info, Permissions.manageArts)) throw ApiResponse.forbidden;
		
		var art = ArtsStore.get(id);
		if (art == null) throw ApiResponse.notFound;

		if (!Admins.has(info, Permissions.manageArts)) {
			if (art.author != SensitiveData.insertOrGet(info.id, SensitiveType.uuid)) throw ApiResponse.forbidden;
		}

		String snapshot = ArtsStore.snapshot(art);
		if (snapshot == null) throw new ApiResponse("Snapshot of art #" + id + " is missing").serverError();
		return snapshot;
	}

	@Post
	public static ArtInfo review(@Auth PlayerInfo info, @BodyParm int id, @BodyParm String status, @BodyParm String reason) throws ApiResponse {
		if(!Admins.has(info, Permissions.manageArts)) throw ApiResponse.forbidden;

		var art = ArtsStore.get(id);
		if (art == null) throw ApiResponse.notFound;

		ArtStatus wanted = ArtStatus.of(status);
		if (wanted == null) throw new ApiResponse("Status is required").wrongParms();

		ArtsStore.review(art, wanted, reason, info);
		return new ArtInfo(art);
	}

}
