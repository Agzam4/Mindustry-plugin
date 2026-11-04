package agzam4.arts;

import agzam4.database.DBFields.DEFAULT;
import agzam4.database.DBFields.FIELD;
import agzam4.database.DBFields.PRIMARY_KEY;
import agzam4.database.Entity;

public class Art extends Entity {

	public @FIELD @PRIMARY_KEY Integer id;
	/** display / canvas / pixel */
	public @FIELD @DEFAULT(value="") String kind = "";
	/** snapshot.key */
	public @FIELD @DEFAULT(value="0") Integer artKey = 0;
	public @FIELD @DEFAULT(value="0") Integer x = 0;
	public @FIELD @DEFAULT(value="0") Integer y = 0;
	public @FIELD @DEFAULT(value="0") Integer w = 0;
	public @FIELD @DEFAULT(value="0") Integer h = 0;
	/** snapshot blocks */
	public @FIELD @DEFAULT(value="0") Integer blocks = 0;
	public @FIELD @DEFAULT(value="") String contentHash = "";
	public @FIELD @DEFAULT(value="pending") String status = "pending";
	public @FIELD @DEFAULT(value="") String reason = "";
	public @FIELD @DEFAULT(value="-1") Integer moderator = -1;
	public @FIELD @DEFAULT(value="-1") Integer author = -1;
	public @FIELD @DEFAULT(value="-1") Integer authorIp = -1;
	public @FIELD @DEFAULT(value="0") Long createdAt = 0L;
	public @FIELD @DEFAULT(value="0") Long reviewedAt = 0L;
	public @FIELD @DEFAULT(value="-1") Integer supersededBy = -1;
	public @FIELD @DEFAULT(value="0") Long pHash = 0L;
	public @FIELD @DEFAULT(value="2") Integer format = 2;
	public @FIELD byte[] payload;

	public Art() {}

	public boolean superseded() {
		return supersededBy != null && supersededBy > 0;
	}
}
