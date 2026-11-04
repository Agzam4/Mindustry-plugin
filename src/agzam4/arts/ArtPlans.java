package agzam4.arts;

import agzam4gen.config.ArtsConfig;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.world.Block;
import mindustry.world.blocks.logic.CanvasBlock;
import mindustry.world.blocks.logic.CanvasBlock.CanvasBuild;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.logic.LogicDisplay;
import mindustry.world.blocks.logic.TileableLogicDisplay;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.ArrayDeque;
import java.util.zip.InflaterInputStream;

import agzam4.arts.ArtSnapshot.Processor;

class ArtPlans {

	private static final int maxCodeBytes = 1024 * 100;
	private static final int maxLinks = 6000;

	static Seq<ArtSnapshot> assemble(Seq<BuildPlan> plans, Team team) {
		var result = Seq.<ArtSnapshot>with();
		if(plans == null || plans.isEmpty() || Vars.world == null) return result;

		var logics = Seq.<LogicPlan>with();
		var displays = Seq.<Cell>with();
		var canvases = Seq.<Cell>with();

		int logicCount = 0, displayCount = 0, canvasCount = 0;
		for(var plan : plans) {
			if(plan == null || plan.breaking || plan.block == null) continue;
			if(plan.block instanceof LogicBlock) logicCount++;
			else if(plan.block instanceof LogicDisplay) displayCount++;
			else if(plan.block instanceof CanvasBlock) canvasCount++;
		}

		int max = Math.max(1, ArtsConfig.maxElements);
		if(logicCount > max || displayCount > max || canvasCount > max) return result;

		for(var plan : plans) {
			if(plan == null || plan.breaking || plan.block == null) continue;
			if(plan.block instanceof LogicBlock) {
				var config = parseConfig(plan.config);
				if(config != null && !config.code.isEmpty()) {
					logics.add(new LogicPlan(plan.x, plan.y, config));
				}
			} else if(plan.block instanceof LogicDisplay) {
				displays.add(new Cell(plan.x, plan.y, plan.block, null));
			} else if(plan.block instanceof CanvasBlock) {
				canvases.add(new Cell(plan.x, plan.y, plan.block, null, plan.config instanceof byte[] data ? data : null));
			}
		}

		if(!displays.isEmpty()) {
			for(var component : components(displays, team, false)) {
				var snapshot = buildDisplay(component, logics);
				if(snapshot != null) result.add(snapshot);
			}
		}
		if(!canvases.isEmpty()) {
			for(var component : components(canvases, team, true)) {
				var snapshot = buildCanvas(component, logics);
				if(snapshot != null) result.add(snapshot);
			}
		}
		return result;
	}

	record LogicConfig(String code, Seq<int[]> links) {}

	static @Nullable LogicConfig parseConfig(Object config) {
		if(config instanceof String code) return new LogicConfig(code, Seq.with());
		if(!(config instanceof byte[] data)) return null;

		try(var stream = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(data)))) {
			int version = stream.read();
			int length = stream.readInt();
			if(length < 0 || length > maxCodeBytes) return null;
			byte[] bytes = new byte[length];
			stream.readFully(bytes);
			String code = new String(bytes, Vars.charset);

			int total = Math.min(Math.max(0, stream.readInt()), maxLinks);
			var links = Seq.<int[]>with();
			for(int i = 0; i < total; i++) {
				if(version == 0) {
					stream.readInt();
					continue;
				}
				stream.readUTF();
				links.add(new int[] { stream.readShort(), stream.readShort() });
			}
			return new LogicConfig(code, links);
		} catch (Throwable ignored) {
			try {
				String raw = new String(data, Vars.charset);
				if (raw.contains("draw") || raw.contains("print") || raw.contains("read") || raw.contains("write")) {
					return new LogicConfig(raw, Seq.with());
				}
			} catch (Throwable ignored2) {}
			return null;
		}
	}

	private static Seq<Seq<Cell>> components(Seq<Cell> seeds, Team team, boolean exactBlock) {
		var components = new Seq<Seq<Cell>>();
		var planAt = footprint(seeds);
		var visited = new ObjectSet<Long>();

		for(var seed : seeds) {
			if(!visited.add(pos(seed.x, seed.y))) continue;

			var component = Seq.<Cell>with();
			var queue = new ArrayDeque<Cell>();
			queue.add(seed);

			while(!queue.isEmpty() && component.size < Math.max(1, ArtsConfig.maxElements)) {
				var cell = queue.poll();
				component.add(cell);

				for(var point : cell.block.getEdges()) {
					int nx = cell.x + point.x, ny = cell.y + point.y;

					var planCell = planAt.get(pos(nx, ny));
					if(planCell != null) {
						if(exactBlock && planCell.block != seed.block) continue;
						if(visited.add(pos(planCell.x, planCell.y))) queue.add(planCell);
						continue;
					}

					var build = Vars.world.build(nx, ny);
					if(build == null || !build.isAdded() || build.team != team) continue;
					if(exactBlock ? build.block != seed.block : !(build.block instanceof LogicDisplay)) continue;
					if(!visited.add(pos(build.tileX(), build.tileY()))) continue;
					queue.add(new Cell(build.tileX(), build.tileY(), build.block, build));
				}
			}
			components.add(component);
		}
		return components;
	}

	private static ObjectMap<Long, Cell> footprint(Seq<Cell> cells) {
		var map = ObjectMap.<Long, Cell>of();
		for(var cell : cells) {
			int size = cell.block.size;
			int ax = cell.anchorX(), ay = cell.anchorY();
			for(int dx = 0; dx < size; dx++) {
				for(int dy = 0; dy < size; dy++) {
					map.put(pos(ax + dx, ay + dy), cell);
				}
			}
		}
		return map;
	}

	private static @Nullable ArtSnapshot buildDisplay(Seq<Cell> component, Seq<LogicPlan> logics) {
		var builder = new ArtSnapshot.Builder("display");
		var cache = new ObjectMap<Object, ArtProgram>();
		var clustered = new ObjectSet<Long>();
		var componentAt = footprint(component);

		for(var cell : component) {
			if(!clustered.add(pos(cell.x, cell.y))) continue;
			var logic = (LogicDisplay) cell.block;

			if(cell.block instanceof TileableLogicDisplay tileable) {
				var cluster = Seq.<Cell>with();
				var queue = new ArrayDeque<Cell>();
				queue.add(cell);

				int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
				int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;

				while(!queue.isEmpty() && cluster.size < Math.max(1, ArtsConfig.maxElements)) {
					var c = queue.poll();
					cluster.add(c);
					minX = Math.min(minX, c.x);
					minY = Math.min(minY, c.y);
					maxX = Math.max(maxX, c.x);
					maxY = Math.max(maxY, c.y);

					for(var point : c.block.getEdges()) {
						var other = componentAt.get(pos(c.x + point.x, c.y + point.y));
						if(other == null || other.block != cell.block) continue;
						if(!clustered.add(pos(other.x, other.y))) continue;
						queue.add(other);
					}
				}

				var element = builder.display(minX, minY);
				element.w = maxX - minX + 1;
				element.h = maxY - minY + 1;
				element.frame = tileable.frameSize;
				element.resolutionW = 32 * element.w - 2 * element.frame;
				element.resolutionH = 32 * element.h - 2 * element.frame;
				element.background = ArtSnapshot.hex(logic.backgroundColor.rgb888());
				element.skip = !attach(element.processors, cluster, logic.maxSides, logics, cache);
			} else {
				var element = builder.display(cell.anchorX(), cell.anchorY());
				element.w = cell.block.size;
				element.h = cell.block.size;
				element.resolutionW = logic.displaySize;
				element.resolutionH = logic.displaySize;
				element.background = ArtSnapshot.hex(logic.backgroundColor.rgb888());
				element.skip = !attach(element.processors, Seq.with(cell), logic.maxSides, logics, cache);
			}
		}
		return builder.build();
	}

	private static @Nullable ArtSnapshot buildCanvas(Seq<Cell> component, Seq<LogicPlan> logics) {
		var builder = new ArtSnapshot.Builder("canvas");
		var cache = new ObjectMap<Object, ArtProgram>();

		for(var cell : component) {
			var block = (CanvasBlock) cell.block;

			var element = builder.canvas(cell.anchorX(), cell.anchorY());
			element.w = block.size;
			element.h = block.size;
			element.resolution = block.canvasSize;
			element.palette = block.palette;
			byte[] data = cell.data;
			if(data == null && cell.build instanceof CanvasBuild build) data = build.data;
			element.pixels = ArtsCollector.unpack(block, data);

			boolean drawn = attach(element.processors, Seq.with(cell), 0, logics, cache);
			element.skip = !drawn && ArtsCollector.isEmpty(element.pixels);
		}
		return builder.build();
	}

	private static boolean attach(Seq<Processor> into, Seq<Cell> cells, int maxSides, Seq<LogicPlan> logics, ObjectMap<Object, ArtProgram> cache) {
		boolean any = false;
		int min = Math.max(1, ArtsConfig.minDraws);

		for (var cell : cells) {
			if (cell.build == null) continue;
			var seq = ArtsCollector.attachments.get(cell.build.id);
			if (seq == null) continue;
			for (var logic : seq) {
				var key = "b" + logic.id;
				var program = cache.get(key);
				if (program == null) {
					program = new ArtProgram(logic.code, maxSides);
					cache.put(key, program);
				}
				if (program.draws < min) continue;
				into.add(new Processor(logic.tileX(), logic.tileY(), program));
				any = true;
			}
		}

		ObjectMap<Long, Cell> area = null;
		int minX = 0, maxX = 0, minY = 0, maxY = 0;
		int radius = ArtsCollector.PROCESSOR_SEARCH_RADIUS;
		for(int i = 0; i < logics.size; i++) {
			var planLogic = logics.get(i);
			if(area == null) {
				area = footprint(cells);
				minX = Integer.MAX_VALUE; minY = Integer.MAX_VALUE;
				maxX = Integer.MIN_VALUE; maxY = Integer.MIN_VALUE;
				for(long tile : area.keys()) {
					int tx = (int) (tile >> 32), ty = (int) tile;
					minX = Math.min(minX, tx); maxX = Math.max(maxX, tx);
					minY = Math.min(minY, ty); maxY = Math.max(maxY, ty);
				}
			}
			if(planLogic.x < minX - radius || planLogic.x > maxX + radius || planLogic.y < minY - radius || planLogic.y > maxY + radius) continue;
			if(!linksTo(planLogic, area)) continue;

			var program = cache.get("p" + i);
			if(program == null) {
				program = new ArtProgram(planLogic.config.code(), maxSides);
				cache.put("p" + i, program);
			}
			if(program.draws < min) continue;
			into.add(new Processor(planLogic.x, planLogic.y, program));
			any = true;
		}
		return any;
	}

	private static boolean linksTo(LogicPlan logic, ObjectMap<Long, Cell> area) {
		for(var link : logic.config.links()) {
			if(area.containsKey(pos(logic.x + link[0], logic.y + link[1]))) return true;
		}
		return false;
	}

	record LogicPlan(int x, int y, LogicConfig config) {}

	private static class Cell {
		final int x, y;
		final Block block;
		final @Nullable Building build;
		final byte[] data;

		Cell(int x, int y, Block block, @Nullable Building build) {
			this(x, y, block, build, null);
		}

		Cell(int x, int y, Block block, @Nullable Building build, byte[] data) {
			this.x = x;
			this.y = y;
			this.block = block;
			this.build = build;
			this.data = data;
		}

		int anchorX() {
			return x - (block.size - 1) / 2;
		}

		int anchorY() {
			return y - (block.size - 1) / 2;
		}
	}

	private static long pos(int x, int y) {
		return ((long) x << 32) | (y & 0xffffffffL);
	}
}
