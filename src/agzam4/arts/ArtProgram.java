package agzam4.arts;

import agzam4gen.config.ArtsConfig;
import arc.util.serialization.Jval;
import mindustry.ctype.Content;
import mindustry.ctype.MappableContent;
import mindustry.ctype.UnlockableContent;
import mindustry.gen.Building;
import mindustry.gen.Unit;
import mindustry.game.Team;
import mindustry.logic.LAssembler;
import mindustry.logic.LExecutor.DrawI;
import mindustry.logic.LExecutor.PrintCharI;
import mindustry.logic.LExecutor.PrintFlushI;
import mindustry.logic.LExecutor.PrintI;
import mindustry.logic.LVar;
import mindustry.world.blocks.logic.LogicDisplay;

public class ArtProgram {

	public final String code;
	public final String canonical;
	public final Jval commands;
	public final int instructions;
	public final int draws;
	public final boolean parsed;

	public final int maxSides;

	public ArtProgram(String code, int maxSides) {
		this.maxSides = maxSides;
		this.code = code == null ? "" : code;

		var commands = Jval.newArray();
		var canonical = "";
		int instructions = 0, draws = 0;
		var parsed = false;

		try {
			canonical = LAssembler.write(LAssembler.read(this.code, false));

			var assembler = LAssembler.assemble(this.code, false);
			parsed = true;

			var text = new StringBuilder();
			int limit = Math.min(assembler.instructions.length, Math.max(0, ArtsConfig.maxProgramInstructions));

			for(int i = 0; i < limit; i++) {
				var instruction = assembler.instructions[i];
				instructions++;

				if(instruction instanceof DrawI draw) {
					draws++;
					write(commands, text, draw);
				}else if(instruction instanceof PrintI print) {
					print(text, print.value);
				}else if(instruction instanceof PrintCharI print) {
					printChar(text, print.value);
				}else if(instruction instanceof PrintFlushI) {
					text.setLength(0);
				}
			}
		} catch (Throwable t) {
			if (ArtsConfig.debug) {
				arc.util.Log.info("[arts] ArtProgram parse error: @", t.getMessage());
			}
			canonical = this.code;
		}

		this.commands = commands;
		this.canonical = canonical;
		this.instructions = instructions;
		this.draws = draws;
		this.parsed = parsed;
	}

	private void write(Jval out, StringBuilder text, DrawI draw) {
		switch (draw.type) {
			case LogicDisplay.commandColorPack -> {
				int packed = (int) Double.doubleToRawLongBits(draw.x.num());
				var json = Jval.newObject();
				json.put("op", "color");
				args(json, (packed & 0xff000000) >>> 24, (packed & 0xff0000) >>> 16, (packed & 0xff00) >>> 8, packed & 0xff);
				out.add(json);
			}
			case LogicDisplay.commandPrint -> {
				if (text.length() == 0) return;
				var json = Jval.newObject();
				json.put("op", "print");
				json.put("text", text.toString());
				var args = Jval.newArray();
				args.add(sign(draw.x));
				args.add(sign(draw.y));
				args.add((int) draw.p1.num());
				json.put("a", args);
				out.add(json);
				text.setLength(0);
			}
			case LogicDisplay.commandClear -> {
				var json = Jval.newObject();
				json.put("op", "clear");
				args(json, sign(draw.x), sign(draw.y), sign(draw.p1));
				out.add(json);
			}
			case LogicDisplay.commandColor -> {
				var json = Jval.newObject();
				json.put("op", "color");
				args(json, pack(draw.x), pack(draw.y), pack(draw.p1), pack(draw.p2));
				out.add(json);
			}
			case LogicDisplay.commandStroke -> {
				var json = Jval.newObject();
				json.put("op", "stroke");
				args(json, sign(draw.x));
				out.add(json);
			}
			case LogicDisplay.commandLine -> {
				var json = Jval.newObject();
				json.put("op", "line");
				args(json, sign(draw.x), sign(draw.y), sign(draw.p1), sign(draw.p2));
				out.add(json);
			}
			case LogicDisplay.commandRect -> {
				var json = Jval.newObject();
				json.put("op", "rect");
				args(json, sign(draw.x), sign(draw.y), sign(draw.p1), sign(draw.p2));
				out.add(json);
			}
			case LogicDisplay.commandLineRect -> {
				var json = Jval.newObject();
				json.put("op", "lineRect");
				args(json, sign(draw.x), sign(draw.y), sign(draw.p1), sign(draw.p2));
				out.add(json);
			}
			case LogicDisplay.commandPoly -> {
				var json = Jval.newObject();
				json.put("op", "poly");
				args(json, sign(draw.x), sign(draw.y), Math.min(sign(draw.p1), maxSides), sign(draw.p2), sign(draw.p3));
				out.add(json);
			}
			case LogicDisplay.commandLinePoly -> {
				var json = Jval.newObject();
				json.put("op", "linePoly");
				args(json, sign(draw.x), sign(draw.y), Math.min(sign(draw.p1), maxSides), sign(draw.p2), sign(draw.p3));
				out.add(json);
			}
			case LogicDisplay.commandTriangle -> {
				var json = Jval.newObject();
				json.put("op", "triangle");
				args(json, sign(draw.x), sign(draw.y), sign(draw.p1), sign(draw.p2), sign(draw.p3), sign(draw.p4));
				out.add(json);
			}
			case LogicDisplay.commandImage -> {
				var json = Jval.newObject();
				json.put("op", "image");
				var args = Jval.newArray();
				args.add(sign(draw.x));
				args.add(sign(draw.y));
				args.add(sign(draw.p2));
				args.add(sign(draw.p3));
				Object target = draw.p1.obj();
				if (target instanceof UnlockableContent content) {
					args.add(content.name);
				} else if (target != null) {
					args.add("#display");
				} else {
					args.add("#none");
				}
				json.put("a", args);
				out.add(json);
			}
			case LogicDisplay.commandTranslate -> {
				var json = Jval.newObject();
				json.put("op", "translate");
				args(json, sign(draw.x), sign(draw.y));
				out.add(json);
			}
			case LogicDisplay.commandScale -> {
				var json = Jval.newObject();
				json.put("op", "scale");
				float step = LogicDisplay.scaleStep;
				args(json, scale(draw.x) * step, scale(draw.y) * step);
				out.add(json);
			}
			case LogicDisplay.commandRotate -> {
				var json = Jval.newObject();
				json.put("op", "rotate");
				args(json, sign(draw.p1));
				out.add(json);
			}
			case LogicDisplay.commandResetTransform -> {
				var json = Jval.newObject();
				json.put("op", "reset");
				json.put("a", Jval.newArray());
				out.add(json);
			}
			default -> {
			}
		}
	}

	private static void print(StringBuilder text, LVar value) {
		if(text.length() >= 400) return;
		if(value.isobj) {
			text.append(string(value.objval));
			return;
		}
		double num = value.numval;
		if(Math.abs(num - Math.round(num)) < 0.00001) {
			text.append(Math.round(num));
		} else {
			text.append(num);
		}
	}

	private static void printChar(StringBuilder text, LVar value) {
		if(text.length() >= 400) return;
		if(value.isobj) {
			if(value.objval instanceof UnlockableContent content) text.append((char) content.emojiChar());
			return;
		}
		text.append((char) Math.floor(value.numval));
	}

	private static String string(Object obj) {
		return obj == null ? "null"
				: obj instanceof String s ? s
				: obj instanceof MappableContent content ? content.name
				: obj instanceof Content ? "[content]"
				: obj instanceof Building build ? build.block.name
				: obj instanceof Unit unit ? unit.type.name
				: obj instanceof Enum<?> e ? e.name()
				: obj instanceof Team team ? team.name
				: "[object]";
	}

	private static void args(Jval json, int... values) {
		var args = Jval.newArray();
		for(int value : values) args.add(value);
		json.put("a", args);
	}

	private static void args(Jval json, float... values) {
		var args = Jval.newArray();
		for(float value : values) args.add(value);
		json.put("a", args);
	}

	static int pack(LVar value) {
		return (int) value.numi() & 0b0111111111;
	}

	static int packSign(int value) {
		return (Math.abs(value) & 0b0111111111) | (value < 0 ? 0b1000000000 : 0);
	}

	static int unpackSign(int value) {
		return (value & 0b0111111111) * ((value & 0b1000000000) != 0 ? -1 : 1);
	}

	static int sign(LVar value) {
		return unpackSign(packSign((int) value.numi()));
	}

	static int scale(LVar value) {
		return unpackSign(packSign((int) (value.numf() / LogicDisplay.scaleStep)));
	}
}
