package agzam4.arts;

import agzam4gen.config.ArtsConfig;
import arc.util.Nullable;
import arc.util.serialization.Jval;

public final class UnitHasher {

	private UnitHasher() {}

	public static @Nullable String hash(String code, int maxSides) {
		return hash(new ArtProgram(code, maxSides));
	}

	public static @Nullable String hash(ArtProgram program) {
		if(program == null || !program.parsed) return null;
		if(program.draws < Math.max(1, ArtsConfig.minDraws)) return null;
		var commands = program.commands;
		if(commands == null || !commands.isArray() || commands.asArray().isEmpty()) return null;
		return Arts.sha256(commands.toString(Jval.Jformat.plain));
	}
}
