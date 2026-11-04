package agzam4.arts;

import agzam4.api.auth.SensitiveData;
import agzam4.api.auth.SensitiveData.SensitiveType;
import agzam4.arts.ArtSnapshot.Processor;
import agzam4gen.config.ArtsConfig;
import arc.Events;
import arc.struct.IntMap;
import arc.struct.IntSet;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.function.Predicate;
import mindustry.Vars;
import mindustry.game.EventType.BlockBuildEndEvent;
import mindustry.game.EventType.BlockDestroyEvent;
import mindustry.game.EventType.BuildTeamChangeEvent;
import mindustry.game.EventType.BuildingBulletDestroyEvent;
import mindustry.game.EventType.ConfigEvent;
import mindustry.game.EventType.TileChangeEvent;
import mindustry.game.EventType.TilePreChangeEvent;
import mindustry.game.EventType.WorldLoadEndEvent;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.world.Block;
import mindustry.world.blocks.ConstructBlock;
import mindustry.world.blocks.distribution.Sorter;
import mindustry.world.blocks.logic.CanvasBlock;
import mindustry.world.blocks.logic.CanvasBlock.CanvasBuild;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.logic.LogicBlock.LogicBuild;
import mindustry.world.blocks.logic.LogicDisplay;
import mindustry.world.blocks.logic.TileableLogicDisplay;
import mindustry.world.blocks.power.LightBlock;
import mindustry.world.blocks.power.LightBlock.LightBuild;

public class ArtsCollector {

	private static final int KIND_DISPLAY = 0, KIND_CANVAS = 1, KIND_PIXEL = 2, KIND_PROCESSOR = 3;
	static final int PROCESSOR_SEARCH_RADIUS = 10;
	private static final String UNKNOWN_AUTHOR = "";

	static final ObjectMap<Integer, Seq<LogicBuild>> attachments = ObjectMap.of();
	private static final IntMap<CanvasBuild> canvases = new IntMap<>();
	private static final IntMap<Integer> canvasHashes = new IntMap<>();

	private static final ObjectMap<Integer, String> authorsUuid = ObjectMap.of();
	private static final ObjectMap<Integer, String> authorsIp = ObjectMap.of();
	private static final ObjectMap<String, Integer> sensitiveIds = ObjectMap.of();

	private static final ObjectMap<String, Batch> batches = ObjectMap.of();
	private static Grouping grouping;
	private static long lastCanvasCheck = Long.MIN_VALUE;

	private static int preChangePos = -1;
	private static Building preChangeBuild;

	public static void init() {
		Events.on(BlockBuildEndEvent.class, event -> {
			if(!ArtsConfig.enabled || event.tile == null) return;
			var build = event.tile.build;
			if(build instanceof ConstructBlock.ConstructBuild constructing && constructing.prevBuild != null) {
				for (var prev : constructing.prevBuild) remove(prev);
			}
			if(event.breaking) {
				if(ArtsConfig.debug && build != null && isTracked(build)) {
					Log.info("Block broken: @ at (@, @)", build.block.name, build.tileX(), build.tileY());
				}
				remove(build);
			} else {
				Player player = event.unit == null ? null : event.unit.getPlayer();
				if(player == null && event.unit != null && event.unit.team != null) {
					player = Groups.player.find(p -> p.team() == event.unit.team);
				}
				if(ArtsConfig.debug && build != null && isTracked(build)) {
					Log.info("Block built: @ at (@, @) by @ (unit: @)",
							build.block.name, build.tileX(), build.tileY(),
							player == null ? "unknown" : player.name,
							event.unit == null ? "null" : event.unit.type.name);
				}
				create(build, player, true);
			}
		});

		Events.on(BlockDestroyEvent.class, event -> {
			if(ArtsConfig.enabled && event.tile != null) {
				if(ArtsConfig.debug && event.tile.build != null && isTracked(event.tile.build)) {
					Log.info("Block destroyed: @ at (@, @)", event.tile.build.block.name, event.tile.build.tileX(), event.tile.build.tileY());
				}
				remove(event.tile.build);
			}
		});

		Events.on(BuildingBulletDestroyEvent.class, event -> {
			if(ArtsConfig.enabled) {
				if(ArtsConfig.debug && event.build != null && isTracked(event.build)) {
					Log.info("Block bullet destroyed: @ at (@, @)", event.build.block.name, event.build.tileX(), event.build.tileY());
				}
				remove(event.build);
			}
		});

		Events.on(BuildTeamChangeEvent.class, event -> {
			if(!ArtsConfig.enabled) return;
			if(ArtsConfig.debug && event.build != null && isTracked(event.build)) {
				Log.info("Block team change: @ at (@, @)", event.build.block.name, event.build.tileX(), event.build.tileY());
			}
			remove(event.build);
			create(event.build, null, false);
		});

		Events.on(ConfigEvent.class, event -> {
			if(!ArtsConfig.enabled || event.tile == null) return;
			if(ArtsConfig.debug && isTracked(event.tile)) {
				Log.info("ConfigEvent: @ at (@, @) by @, value: @",
						event.tile.block.name, event.tile.tileX(), event.tile.tileY(),
						event.player == null ? "unknown" : event.player.name,
						event.value == null ? "null" : event.value.getClass().getSimpleName());
			}
			remove(event.tile);
			create(event.tile, event.player, true);
		});

		Events.on(TilePreChangeEvent.class, event -> {
			preChangePos = event.tile.pos();
			preChangeBuild = event.tile.build;
		});

		Events.on(TileChangeEvent.class, event -> {
			if(!ArtsConfig.enabled) return;
			var previous = preChangeBuild;
			boolean matches = event.tile.pos() == preChangePos;
			preChangePos = -1;
			preChangeBuild = null;
			if(!matches || previous == event.tile.build) return;
			remove(previous);
			create(event.tile.build, null, false);
		});

		Events.on(WorldLoadEndEvent.class, event -> load());
	}

	private static void load() {
		attachments.clear();
		canvases.clear();
		canvasHashes.clear();
		authorsUuid.clear();
		authorsIp.clear();
		batches.clear();
		grouping = null;
		preChangePos = -1;
		preChangeBuild = null;
		lastCanvasCheck = Long.MIN_VALUE;

		var seen = new ObjectSet<Integer>();
		int width = Vars.world.width(), height = Vars.world.height();
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				var tile = Vars.world.tile(x, y);
				if (tile == null || tile.build == null) continue;
				if (!seen.add(tile.build.id)) continue;
				create(tile.build, null, false);
			}
		}
	}

	private static void create(Building build, Player player, boolean queue) {
		if (build == null || !build.isAdded()) return;

		String uuid = null;
		if(player != null) {
			uuid = player.uuid();
			authorsUuid.put(build.id, uuid);
			authorsIp.put(build.id, player.ip());
			if(authorsUuid.size > 8192) {
				authorsUuid.clear();
				authorsIp.clear();
			}
		}

		if(ArtsConfig.debug && isTracked(build)) {
			Log.info("create: @ id=@ at (@, @), kind=@, player=@, queue=@",
					build.block.name, build.id, build.tileX(), build.tileY(), kindOf(build),
					player == null ? "null" : player.name, queue);
		}

		long tick = now();
		switch (kindOf(build)) {
			case KIND_DISPLAY -> {
				attachProcessorsTo(build);
				if(queue) enqueue(build, uuid, tick);
			}
			case KIND_CANVAS -> {
				canvases.put(build.id, (CanvasBuild) build);
				canvasHashes.put(build.id, canvasHash((CanvasBuild) build));
				attachProcessorsTo(build);
				if(queue) enqueue(build, uuid, tick);
			}
			case KIND_PIXEL -> {
				if(queue) enqueue(build, uuid, tick);
			}
			case KIND_PROCESSOR -> {
				var logic = (LogicBuild) build;
				if(ArtsConfig.debug) {
					Log.info("logic processor at (@, @): links=@, code length=@",
							logic.tileX(), logic.tileY(), logic.links.size, logic.code == null ? 0 : logic.code.length());
				}
				for(var link : logic.links) {
					var target = Vars.world.build(link.x, link.y);
					if(ArtsConfig.debug) {
						Log.info("   processor link -> (@, @): @ (tracked: @)",
								link.x, link.y, target == null ? "null" : target.block.name, isTracked(target));
					}
					if(!isTracked(target)) continue;
					attach(logic, target);
					enqueue(target, uuid, tick);
				}
			}
			default -> {}
		}
	}

	private static void remove(Building build) {
		if(build == null) return;

		switch (kindOf(build)) {
			case KIND_PROCESSOR -> {
				var logic = (LogicBuild) build;
				for (var link : logic.links) {
					var target = Vars.world.build(link.x, link.y);
					if(!isTracked(target)) continue;
					detach(logic, target);
					enqueue(target, authorsUuid.get(target.id), now());
				}
			}
			case KIND_DISPLAY, KIND_CANVAS, KIND_PIXEL -> {
				attachments.remove(build.id);
				canvases.remove(build.id);
				canvasHashes.remove(build.id);
				dequeue(build);
				for(var other : neighbors(build)) enqueue(other, null, now());
			}
			default -> {}
		}
	}

	private static void attachProcessorsTo(Building target) {
		int x = anchorX(target), y = anchorY(target), size = target.block.size;
		int radius = PROCESSOR_SEARCH_RADIUS;

		for (int i = x - radius; i <= x + size - 1 + radius; i++) {
			for (int j = y - radius; j <= y + size - 1 + radius; j++) {
				var other = Vars.world.build(i, j);
				if (!(other instanceof LogicBuild logic) || !logic.isAdded()) continue;
				if (!linksTo(logic, x, y, size)) continue;
				attach(logic, target);
			}
		}
	}

	private static boolean linksTo(LogicBuild logic, int x, int y, int size) {
		for (var link : logic.links) {
			if (link.x >= x && link.x < x + size && link.y >= y && link.y < y + size) return true;
		}
		return false;
	}

	private static boolean attach(LogicBuild logic, Building target) {
		var seq = attachments.get(target.id);
		if(seq == null) {
			seq = new Seq<>();
			attachments.put(target.id, seq);
		}
		for(var attached : seq) {
			if(attached.id == logic.id) return false;
		}
		seq.add(logic);
		if(ArtsConfig.debug) {
			Log.info(" Attached processor at (@, @) to target @ id=@ at (@, @). Total attached: @",
					logic.tileX(), logic.tileY(), target.block.name, target.id, target.tileX(), target.tileY(), seq.size);
		}
		return true;
	}

	private static void detach(LogicBuild logic, Building target) {
		var seq = attachments.get(target.id);
		if(seq == null) return;
		seq.remove(logic, true);
		if(ArtsConfig.debug) {
			Log.info(" Detached processor at (@, @) from target @ id=@ at (@, @). Remaining: @",
					logic.tileX(), logic.tileY(), target.block.name, target.id, target.tileX(), target.tileY(), seq.size);
		}
		if(seq.isEmpty()) attachments.remove(target.id);
	}

	private static void enqueue(Building build, String author, long tick) {
		if(build == null || !build.isAdded() || !isTracked(build)) return;
		if(grouping != null && grouping.visited.contains(build.id)) return;

		String key = author == null ? UNKNOWN_AUTHOR : author;
		var batch = batches.get(key);
		if(batch == null) {
			batch = new Batch(tick);
			batches.put(key, batch);
		}
		batch.anchors.putIfAbsent(new Anchor(kindOf(build), tileKey(anchorX(build), anchorY(build))), tick);
		batch.touchedAt = tick;
		if(ArtsConfig.debug) {
			Log.info(" Enqueued @ id=@ at (@, @), anchor=(@, @) for author '@'. Batch size: @",
					build.block.name, build.id, build.tileX(), build.tileY(), anchorX(build), anchorY(build), key, batch.anchors.size());
		}
	}

	private static void dequeue(Building build) {
		long pos = tileKey(anchorX(build), anchorY(build));
		if(ArtsConfig.debug && isTracked(build)) {
			Log.info(" Dequeuing @ at (@, @)", build.block.name, build.tileX(), build.tileY());
		}
		var drop = new Seq<String>();
		for(var entry : batches.entries()) {
			entry.value.anchors.keySet().removeIf(anchor -> anchor.pos() == pos);
			if(entry.value.anchors.isEmpty()) drop.add(entry.key);
		}
		for(var key : drop) batches.remove(key);
	}

	private static void tick(long tick) {
		if(grouping != null) {
			progressGrouping(tick);
			return;
		}
		if(batches.isEmpty()) return;

		var iterator = batches.entries().iterator();
		while (iterator.hasNext()) {
			var entry = iterator.next();
			if(!settled(entry.key, entry.value, tick)) continue;
			if(ArtsConfig.debug) {
				Log.info(" Batch '@' is settled at tick @ (anchors: @, touchedAt: @, elapsed: @)",
						entry.key, tick, entry.value.anchors.size(), entry.value.touchedAt, tick - entry.value.touchedAt);
			}
			var start = selectStart(entry.value);
			if(start == null) {
				if(ArtsConfig.debug) {
					Log.info(" Batch '@' settled but selectStart returned null (anchors remaining: @)",
							entry.key, entry.value.anchors.size());
				}
				if(entry.value.anchors.isEmpty()) iterator.remove();
				continue;
			}
			if(ArtsConfig.debug) {
				Log.info(" Batch '@' starting grouping with @ at (@, @)",
						entry.key, start.build.block.name, start.build.tileX(), start.build.tileY());
			}
			startGrouping(start);
			return;
		}
	}

	private static boolean settled(String author, Batch batch, long tick) {
		return tick - batch.touchedAt >= Math.max(0, ArtsConfig.quietTicks);
	}

	private static Start selectStart(Batch batch) {
		var iterator = batch.anchors.keySet().iterator();
		while (iterator.hasNext()) {
			var anchor = iterator.next();
			var build = Vars.world.build((int) (anchor.pos() >> 32), (int) anchor.pos());
			if(build == null || !build.isAdded()) {
				if(ArtsConfig.debug) {
					Log.info(" selectStart: anchor pos (@, @) build is null or not added -> removed",
							(int) (anchor.pos() >> 32), (int) anchor.pos());
				}
				iterator.remove();
				continue;
			}
			boolean isEligible = eligible(anchor.kind(), build);
			if(ArtsConfig.debug) {
				Log.info(" selectStart check: @ at (@, @), kind=@, eligible=@",
						build.block.name, build.tileX(), build.tileY(), anchor.kind(), isEligible);
			}
			if(isEligible) {
				return new Start(anchor.kind, build);
			}
		}
		return null;
	}

	private static boolean eligible(int kind, Building build) {
		return switch (kind) {
			case KIND_DISPLAY -> hasDrawingProcessor(build);
			case KIND_CANVAS -> build instanceof CanvasBuild;
			case KIND_PIXEL -> isPixel(build);
			default -> false;
		};
	}

	private static boolean hasDrawingProcessor(Building display) {
		var seq = attachments.get(display.id);
		if(seq == null) {
			if(ArtsConfig.debug) {
				Log.info(" hasDrawingProcessor: display id=@ at (@, @) has NO processor attachments",
						display.id, display.tileX(), display.tileY());
			}
			return false;
		}
		int min = Math.max(1, ArtsConfig.minDraws);
		int maxSides = display.block instanceof LogicDisplay logic ? logic.maxSides : 0;
		for(var logic : seq) {
			var program = new ArtProgram(logic.code, maxSides);
			if(ArtsConfig.debug) {
				Log.info(" hasDrawingProcessor: processor at (@, @) parsed=@, draws=@ (min=@)",
						logic.tileX(), logic.tileY(), program.parsed, program.draws, min);
			}
			if(program.draws >= min) return true;
		}
		return false;
	}

	public static boolean isPerfectAdjacent(Building b1, Building b2) {
		if (b1 == null || b2 == null || b1.block == null || b2.block == null) return false;
		float half1 = b1.block.size * Vars.tilesize * 0.5f;
		float half2 = b2.block.size * Vars.tilesize * 0.5f;
		float touchDist = half1 + half2;

		float dx = Math.abs(b1.x - b2.x);
		float dy = Math.abs(b1.y - b2.y);

		boolean adjacent = (dx < 0.1f && Math.abs(dy - touchDist) < 0.1f)
				|| (dy < 0.1f && Math.abs(dx - touchDist) < 0.1f);
		if(ArtsConfig.debug) {
			Log.info(" isPerfectAdjacent: @(@,@) vs @(@,@): dx=@, dy=@, touchDist=@ -> @",
					b1.block.name, b1.tileX(), b1.tileY(), b2.block.name, b2.tileX(), b2.tileY(),
					dx, dy, touchDist, adjacent);
		}
		return adjacent;
	}

	private static void startGrouping(Start start) {
		var grouping = new Grouping(start.kind, start.build);
		grouping.visited.add(start.build.id);
		grouping.queue.add(start.build);
		ArtsCollector.grouping = grouping;
		if(ArtsConfig.debug) {
			Log.info(" startGrouping: kind=@, start=@ at (@, @)",
					start.kind, start.build.block.name, start.build.tileX(), start.build.tileY());
		}
	}

	private static void progressGrouping(long tick) {
		var grouping = ArtsCollector.grouping;
		int budget = Math.max(1, ArtsConfig.groupingStepsPerTick);
		int max = Math.max(1, ArtsConfig.maxElements);

		int used = 0;
		while (!grouping.queue.isEmpty() && used < budget && grouping.members.size < max) {
			var build = grouping.queue.poll();
			if(!build.isAdded()) continue;
			grouping.members.add(build);
			used++;

			for(var point : build.block.getEdges()) {
				var other = Vars.world.build(build.tileX() + point.x, build.tileY() + point.y);
				if(other == null || !other.isAdded() || !grouping.same.test(other)) continue;
				if(grouping.kind == KIND_DISPLAY || grouping.kind == KIND_CANVAS) {
					if(!isPerfectAdjacent(build, other)) continue;
				}
				if(!grouping.visited.add(other.id)) continue;
				grouping.queue.add(other);
				if(ArtsConfig.debug) {
					Log.info(" Grouping added neighbor: @ id=@ at (@, @)", other.block.name, other.id, other.tileX(), other.tileY());
				}
			}
		}

		if(!grouping.queue.isEmpty() && grouping.members.size < max) return;

		ArtsCollector.grouping = null;
		if(ArtsConfig.debug) {
			Log.info(" Grouping finished: @ members collected across @ tiles. Visited: @",
					grouping.members.size, grouping.kind, grouping.visited.size);
		}
		var drop = new Seq<String>();
		for(var entry : batches.entries()) {
			entry.value.anchors.keySet().removeIf(anchor -> {
				var build = Vars.world.build((int) (anchor.pos() >> 32), (int) anchor.pos());
				return build == null || !build.isAdded() || grouping.visited.contains(build.id);
			});
			if(entry.value.anchors.isEmpty()) drop.add(entry.key);
		}
		for(var key : drop) batches.remove(key);
		collect(grouping, tick);
	}

	private static void collect(Grouping grouping, long tick) {
		var snapshot = switch (grouping.kind) {
			case KIND_DISPLAY -> collectDisplay(grouping);
			case KIND_CANVAS -> collectCanvas(grouping);
			case KIND_PIXEL -> collectPixel(grouping);
			default -> null;
		};
		if(snapshot == null) {
			if(ArtsConfig.debug) {
				Log.info(" collect: result is null for kind @ (members: @)", grouping.kind, grouping.members.size);
			}
			return;
		}

		int author = -1, authorIp = -1;
		for(var member : grouping.members) {
			String uuid = authorsUuid.get(member.id);
			if(uuid != null) {
				author = id(uuid, SensitiveType.uuid);
				authorIp = id(authorsIp.get(member.id), SensitiveType.ip);
				break;
			}
			var procs = attachments.get(member.id);
			if(procs != null) {
				for(var logic : procs) {
					String procUuid = authorsUuid.get(logic.id);
					if(procUuid != null) {
						author = id(procUuid, SensitiveType.uuid);
						authorIp = id(authorsIp.get(logic.id), SensitiveType.ip);
						break;
					}
				}
				if(author != -1) break;
			}
		}

		ArtsStore.submit(snapshot, author, authorIp);
	}

	private static ArtSnapshot collectDisplay(Grouping grouping) {
		boolean hasAnyDraws = false;
		for(var member : grouping.members) {
			if(hasDrawingProcessor(member)) {
				hasAnyDraws = true;
				break;
			}
		}
		if(ArtsConfig.debug) {
			Log.info(" collectDisplay: members=@, hasAnyDraws=@", grouping.members.size, hasAnyDraws);
		}
		if(!hasAnyDraws) return null;

		var builder = new ArtSnapshot.Builder("display");
		var cache = new ObjectMap<Integer, ArtProgram>();

		var members = new ObjectSet<Integer>();
		for(var member : grouping.members) members.add(member.id);
		var clustered = new ObjectSet<Integer>();

		for(var member : grouping.members) {
			if (!member.isAdded() || clustered.contains(member.id)) continue;
			var block = member.block;
			var logic = (LogicDisplay) block;

			if(block instanceof TileableLogicDisplay tileable) {
				var cluster = new Seq<Building>();
				var queue = new ArrayDeque<Building>();
				clustered.add(member.id);
				queue.add(member);

				int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
				int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, minId = Integer.MAX_VALUE;

				while(!queue.isEmpty() && cluster.size < Math.max(1, ArtsConfig.maxElements)) {
					var cell = queue.poll();
					cluster.add(cell);
					minX = Math.min(minX, cell.tileX());
					minY = Math.min(minY, cell.tileY());
					maxX = Math.max(maxX, cell.tileX());
					maxY = Math.max(maxY, cell.tileY());
					minId = Math.min(minId, cell.id);

					for (var point : cell.block.getEdges()) {
						var other = Vars.world.build(cell.tileX() + point.x, cell.tileY() + point.y);
						if (other == null || !other.isAdded() || other.block != block || other.team != member.team) continue;
						if (!members.contains(other.id) || !clustered.add(other.id)) continue;
						queue.add(other);
					}
				}

				var element = builder.display(minX, minY);
				element.w = maxX - minX + 1;
				element.h = maxY - minY + 1;
				element.minId = minId;
				element.frame = tileable.frameSize;
				element.resolutionW = 32 * element.w - 2 * element.frame;
				element.resolutionH = 32 * element.h - 2 * element.frame;
				element.background = ArtSnapshot.hex(logic.backgroundColor.rgb888());

				attachProcessors(element.processors, cluster, logic.maxSides, cache);
				element.skip = false;
			} else {
				clustered.add(member.id);

				var element = builder.display(anchorX(member), anchorY(member));
				element.w = block.size;
				element.h = block.size;
				element.minId = member.id;
				element.resolutionW = logic.displaySize;
				element.resolutionH = logic.displaySize;
				element.background = ArtSnapshot.hex(logic.backgroundColor.rgb888());

				attachProcessors(element.processors, Seq.with(member), logic.maxSides, cache);
				element.skip = false;
			}
		}

		var snapshot = builder.build();
		if(ArtsConfig.debug) {
			Log.info(" collectDisplay built snapshot: @", snapshot == null ? "null" : (snapshot.w + "x" + snapshot.h + ", blocks=" + snapshot.blocks + ", contentHash=" + snapshot.contentHash));
		}
		return snapshot;
	}

	private static ArtSnapshot collectCanvas(Grouping grouping) {
		var builder = new ArtSnapshot.Builder("canvas");
		var cache = new ObjectMap<Integer, ArtProgram>();

		for(var member : grouping.members) {
			if(!member.isAdded()) continue;
			var block = (CanvasBlock) member.block;

			var element = builder.canvas(anchorX(member), anchorY(member));
			element.w = block.size;
			element.h = block.size;
			element.minId = member.id;
			element.resolution = block.canvasSize;
			element.palette = block.palette;
			element.pixels = unpack(block, ((CanvasBuild) member).data);

			boolean drawn = attachProcessors(element.processors, Seq.with(member), 0, cache);
			element.skip = !drawn && isEmpty(element.pixels);
		}

		var snapshot = builder.build();
		if(ArtsConfig.debug) {
			Log.info(" collectCanvas built snapshot: @", snapshot == null ? "null" : (snapshot.w + "x" + snapshot.h + ", blocks=" + snapshot.blocks + ", contentHash=" + snapshot.contentHash));
		}
		return snapshot;
	}

	private static ArtSnapshot collectPixel(Grouping grouping) {
		if(grouping.members.size < Math.max(1, ArtsConfig.minPixelBlocks)) {
			if(ArtsConfig.debug) {
				Log.info(" collectPixel: size @ < min @", grouping.members.size, ArtsConfig.minPixelBlocks);
			}
			return null;
		}

		var builder = new ArtSnapshot.Builder("pixel");

		for(var member : grouping.members) {
			if(!member.isAdded()) continue;
			int color = color(member);
			if(color < 0) continue;

			var element = builder.pixel(member.tileX(), member.tileY());
			element.minId = member.id;
			element.color = color;
		}

		var snapshot = builder.build();
		if(ArtsConfig.debug) {
			Log.info(" collectPixel built snapshot: @", snapshot == null ? "null" : (snapshot.w + "x" + snapshot.h + ", blocks=" + snapshot.blocks + ", contentHash=" + snapshot.contentHash));
		}
		return snapshot;
	}

	private static boolean attachProcessors(Seq<Processor> processors, Seq<Building> buildings, int maxSides, ObjectMap<Integer, ArtProgram> cache) {
		boolean any = false;
		int min = Math.max(1, ArtsConfig.minDraws);

		for(var building : buildings) {
			var seq = attachments.get(building.id);
			if(seq == null) continue;
			for(var logic : seq) {
				var program = cache.get(logic.id);
				if(program == null) {
					program = new ArtProgram(logic.code, maxSides);
					cache.put(logic.id, program);
				}
				if(program.draws < min) continue;
				processors.add(new ArtSnapshot.Processor(logic.tileX(), logic.tileY(), program));
				any = true;
			}
		}
		return any;
	}

	public static void update() {
		if(!ArtsConfig.enabled) return;
		if(!Vars.state.isGame() || Vars.world == null) return;

		long tick = now();
		try {
			tick(tick);
			refreshCanvases(tick);
		} catch (Throwable t) {
			Log.err(t);
		}
	}

	private static void refreshCanvases(long tick) {
		long interval = Math.max(1, ArtsConfig.canvasRefreshTicks);
		if(lastCanvasCheck != Long.MIN_VALUE && tick - lastCanvasCheck < interval) return;
		lastCanvasCheck = tick;

		for(var entry : canvases.entries()) {
			var build = entry.value;
			if(!build.isAdded()) continue;
			int hash = canvasHash(build);
			var previous = canvasHashes.get(build.id);
			if (previous != null && previous == hash) continue;
			canvasHashes.put(build.id, hash);
			enqueue(build, authorsUuid.get(build.id), tick);
		}
	}

	private static boolean relevant(Block block) {
		return block instanceof LogicDisplay 
				|| block instanceof CanvasBlock 
				|| block instanceof LogicBlock
				|| block instanceof Sorter 
				|| block instanceof LightBlock;
	}

	private static boolean isTracked(Building build) {
		if(build == null || build.block == null) return false;
		return switch (kindOf(build)) {
			case KIND_DISPLAY, KIND_CANVAS, KIND_PIXEL -> true;
			case KIND_PROCESSOR -> build instanceof LogicBuild;
			default -> false;
		};
	}

	private static int kindOf(Building build) {
		if(build == null || build.block == null) return -1;
		if(build.block instanceof LogicDisplay) return KIND_DISPLAY;
		if(build.block instanceof CanvasBlock) return KIND_CANVAS;
		if(isPixel(build)) return KIND_PIXEL;
		if(build instanceof LogicBuild) return KIND_PROCESSOR;
		return -1;
	}

	private static boolean isPixel(Building build) {
		if(build instanceof Sorter.SorterBuild sorter) return sorter.sortItem != null;
		return build instanceof LightBuild;
	}

	private static Seq<Building> neighbors(Building build) {
		var result = Seq.<Building>with();
		for(var point : build.block.getEdges()) {
			var other = Vars.world.build(build.tileX() + point.x, build.tileY() + point.y);
			if(other == null || other == build || !other.isAdded()) continue;
			if(kindOf(other) == KIND_DISPLAY || kindOf(other) == KIND_CANVAS || kindOf(other) == KIND_PIXEL) {
				result.add(other);
			}
		}
		return result;
	}

	static int anchorX(Building build) {
		return build.tileX() - (build.block.size - 1) / 2;
	}

	static int anchorY(Building build) {
		return build.tileY() - (build.block.size - 1) / 2;
	}

	private static int color(Building build) {
		if(build instanceof Sorter.SorterBuild sorter) {
			return sorter.sortItem == null ? -1 : sorter.sortItem.color.rgb888();
		}
		if(build instanceof LightBuild light) {
			return light.color & 0xffffff;
		}
		return -1;
	}

	private static int canvasHash(CanvasBuild build) {
		return Arrays.hashCode(build.data);
	}

	static int[] unpack(CanvasBlock block, byte[] data) {
		int size = block.canvasSize * block.canvasSize;
		var pixels = new int[size];
		int bpp = block.bitsPerPixel;
		if(bpp <= 0 || data == null || data.length == 0) return pixels;

		int max = Math.max(0, block.palette.length - 1);
		for(int i = 0; i < size; i++) {
			int bitOffset = i * bpp;
			int value = 0;
			for(int b = 0; b < bpp; b++) {
				int word = (b + bitOffset) >>> 3;
				if(word >= data.length) break;
				if((data[word] & (1 << ((b + bitOffset) & 7))) != 0) value |= 1 << b;
			}
			pixels[i] = Math.min(value, max);
		}
		return pixels;
	}

	static boolean isEmpty(int[] pixels) {
		for(int pixel : pixels) {
			if(pixel != 0) return false;
		}
		return true;
	}

	private static long now() {
		return (long) Vars.state.tick;
	}

	private static long tileKey(int x, int y) {
		return ((long) x << 32) | (y & 0xffffffffL);
	}

	private static record Anchor(int kind, long pos) {}
	private static record Start(int kind, Building build) {}

	private static class Batch {
		final LinkedHashMap<Anchor, Long> anchors = new LinkedHashMap<>();
		long touchedAt;

		Batch(long now) {
			this.touchedAt = now;
		}
	}

	private static class Grouping {
		final int kind;
		final Predicate<Building> same;
		final Seq<Building> members = new Seq<>();
		final ObjectSet<Integer> visited = new ObjectSet<>();
		final ArrayDeque<Building> queue = new ArrayDeque<>();

		Grouping(int kind, Building start) {
			this.kind = kind;
			if(kind == KIND_DISPLAY) {
				this.same = other -> other.block instanceof LogicDisplay && other.team == start.team;
			}else if(kind == KIND_CANVAS) {
				this.same = other -> other.block == start.block && other.team == start.team;
			}else{
				this.same = other -> isPixel(other) && other.team == start.team;
			}
		}
	}

	private static int id(String value, SensitiveType type) {
		if(value == null) return -1;
		String key = type.name() + ":" + value;
		var cached = sensitiveIds.get(key);
		if(cached == null) {
			cached = SensitiveData.insertOrGet(value, type);
			sensitiveIds.put(key, cached);
			if(sensitiveIds.size > 8192) sensitiveIds.clear();
		}
		return cached;
	}
}
