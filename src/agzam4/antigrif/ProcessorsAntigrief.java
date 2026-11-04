package agzam4.antigrif;

import static mindustry.Vars.charset;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;

import java.util.zip.InflaterInputStream;

import agzam4.managers.Players;
import agzam4gen.config.AntigriefConfig;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.logic.LAssembler;
import mindustry.logic.LExecutor;
import mindustry.net.Administration.ActionType;
import mindustry.world.blocks.logic.LogicBlock;

public class ProcessorsAntigrief {


	public static void init() {

		Vars.netServer.admins.addActionFilter(action -> {
			if (action.type != ActionType.placeBlock && action.type != ActionType.configure) return true;
			if (!(action.block instanceof LogicBlock)) return true;
			if (!(action.config instanceof byte[] data)) return true;

			if (Players.gamePlaytime(action.player) > AntigriefConfig.processorMaxDrawInstructuonsPlaytime) return true;

			String code = code(data);
			if (code == null) return false;

			int draws = draws(code);
			if (draws <= AntigriefConfig.processorMaxDrawInstructuons) return true;

			return false;
		});
	}

	private static @Nullable String code(byte[] data) {
		try (var stream = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(data)))) {
			int version = stream.read();

			int bytelen = stream.readInt();
			if (bytelen > 1024 * 100 || bytelen < 0) return null;

			byte[] bytes = new byte[bytelen];
			stream.readFully(bytes);

			int total = Math.min(stream.readInt(), 6000);
			if (version == 0) {
				for (int i = 0; i < total; i++) stream.readInt();
			} else {
				for (int i = 0; i < total; i++) {
					stream.readUTF();
					stream.readShort();
					stream.readShort();
				}
			}
			return new String(bytes, charset);
		} catch (Exception e) {
			return null;
		}
	}

	private static int draws(String code) {
		try {
			var assembler = LAssembler.assemble(code, false);
			var instructions = assembler.instructions;

			int amount = 0;
			for (int i = 0; i < instructions.length; i++) {
				if (instructions[i] instanceof LExecutor.DrawI) amount++;
			}
			return amount;
		} catch (Throwable t) {
			int amount = 0, index = -1;
			while ((index = code.indexOf("draw", index + 1)) != -1) amount++;
			return amount;
		}
	}

}