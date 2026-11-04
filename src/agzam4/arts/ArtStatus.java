package agzam4.arts;

public enum ArtStatus {

	pending, approved, rejected;

	public static ArtStatus of(String name) {
		for (var status : values()) {
			if (status.name().equalsIgnoreCase(name)) return status;
		}
		return null;
	}
}
