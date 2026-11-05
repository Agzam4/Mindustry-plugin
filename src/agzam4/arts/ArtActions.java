package agzam4.arts;

import java.util.Arrays;

import agzam4.api.auth.SensitiveData;
import agzam4.utils.Log;
import agzam4gen.config.ArtsConfig;
import arc.Core;
import arc.Events;
import arc.struct.IntSet;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.Time;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.ConfigEvent;
import mindustry.gen.Player;
import mindustry.net.Administration.ActionType;
import mindustry.net.Administration.PlayerAction;
import mindustry.net.Administration.PlayerInfo;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.Sorter;
import mindustry.world.blocks.logic.CanvasBlock;
import mindustry.world.blocks.logic.CanvasBlock.CanvasBuild;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.logic.LogicBlock.LogicBuild;
import mindustry.world.blocks.logic.LogicDisplay;
import mindustry.world.blocks.power.LightBlock;

public class ArtActions {

	private static final long warnCooldown = 5000;

	private static final ObjectMap<String, Art> blocked = ObjectMap.of();
	private static final ObjectSet<String> blockedCodes = new ObjectSet<>();
	private static final IntSet blockedCanvases = new IntSet();
	private static final Seq<Art> blockedArts = new Seq<>();
	private static final ObjectMap<String, Long> warned = ObjectMap.of();

	private static Player cachedPlayer;
	private static long cachedAt;
	private static boolean cachedDenied;
	private static Seq<ArtSnapshot> cachedSnapshots;

	private static final long checkCacheMs = 50L;

	public static void init() {
		rebuild();
		Events.on(ConfigEvent.class, ArtActions::onConfig);
		Vars.netServer.admins.addActionFilter(ArtActions::filter);
	}

	public static void onApproved(Art art, PlayerInfo moderator) {
		rebuild();
	}

	public static void onRejected(Art art, PlayerInfo moderator) {
		index(art);
		notifyAuthor(art);
		if (Core.app != null) {
			Core.app.post(ArtActions::wipeRejectedFromWorld);
		} else {
			wipeRejectedFromWorld();
		}
	}

	public static void onReopened(Art art, PlayerInfo moderator) {
		rebuild();
	}

	private static boolean filter(PlayerAction action) {
		if(!ArtsConfig.enabled || !ArtsConfig.blockRejected) return true;
		if(action.type != ActionType.placeBlock && action.type != ActionType.configure) return true;

		var block = action.type == ActionType.configure ? (action.tile == null ? null : action.tile.block()) : action.block;
		if(!relevant(block)) return true;

		if(rejectedConfig(action.config)) {
			warn(action.player);
			return false;
		}

		if(action.type == ActionType.configure) return true;

		var plans = action.player.getPreviewPlans();
		if(plans == null || plans.isEmpty()) return true;

		if(cachedPlayer != action.player || Time.millis() - cachedAt > checkCacheMs) {
			cachedPlayer = action.player;
			cachedAt = Time.millis();
			cachedDenied = fastDenied(plans);
			cachedSnapshots = ArtsConfig.groupCheck ? ArtPlans.assemble(plans, action.player.team()) : null;

			if(!cachedDenied && cachedSnapshots != null) {
				for(var snapshot : cachedSnapshots) {
					if(denied(snapshot)) {
						cachedDenied = true;
						break;
					}
				}
			}
		}

		if(cachedDenied) {
			warn(action.player);
			return false;
		}
		return true;
	}

	private static boolean relevant(Block block) {
		if(block == null) return false;
		return block instanceof LogicBlock 
				|| block instanceof LogicDisplay 
				|| block instanceof CanvasBlock 
				|| block instanceof Sorter 
				|| block instanceof LightBlock;
	}

	private static boolean fastDenied(Seq<BuildPlan> plans) {
		for(var plan : plans) {
			if(plan == null || plan.breaking) continue;
			if(plan.block instanceof LogicBlock) {
				if(rejectedCode(plan.config)) return true;
			} else if(plan.block instanceof CanvasBlock) {
				if(rejectedCanvas(plan.config)) return true;
			}
		}
		return false;
	}

	private static void onConfig(ConfigEvent event) {
		if(!ArtsConfig.blockRejected) return;
		if(event.tile instanceof LogicBuild build) {
			if(!rejectedCode(event.value)) return;
			Time.run(0f, () -> {
				if (build.isAdded()) build.updateCode("");
			});
			if(event.player != null) warn(event.player);
		} else if(event.tile instanceof CanvasBuild canvas) {
			if(!rejectedCanvas(event.value)) return;
			Time.run(0f, () -> {
				if (canvas.isAdded()) canvas.data = new byte[0];
			});
			if(event.player != null) warn(event.player);
		}
	}

	private static boolean denied(ArtSnapshot snapshot) {
		var exact = ArtsStore.byHash(snapshot.contentHash);
		if (exact != null && ArtStatus.of(exact.status) == ArtStatus.rejected) return true;

		for (int i = 0; i < blockedArts.size; i++) {
			var rejected = blockedArts.get(i);
			var rejectedModel = ArtsStore.snapshotModel(rejected);
			if (rejectedModel != null && ArtSnapshot.mergePuzzles(rejectedModel, snapshot) != null) {
				return true;
			}
		}

		long phash = ArtPHash.compute(snapshot);
		if (phash != 0L) {
			int threshold = ArtsConfig.pHashThreshold;
			for (int i = 0; i < blockedArts.size; i++) {
				var rejected = blockedArts.get(i);
				if (ArtPHash.isSimilar(phash, rejected.pHash, threshold)) {
					return true;
				}
			}
		}

		return false;
	}

	private static void prune(ObjectMap<String, Long> map, long cooldownMs) {
		long now = Time.millis();
		var iterator = map.entries().iterator();
		while(iterator.hasNext()) {
			var entry = iterator.next();
			if(now - entry.value >= cooldownMs) iterator.remove();
		}
	}

	private static boolean rejectedConfig(Object config) {
		if(config == null) return false;
		return rejectedCode(config) || rejectedCanvas(config);
	}

	private static boolean rejectedCode(Object config) {
		if(blocked.isEmpty() && blockedCodes.isEmpty()) return false;
		var parsed = ArtPlans.parseConfig(config);
		if(parsed == null || parsed.code() == null || parsed.code().isEmpty()) return false;

		String trimmed = parsed.code().trim();
		if(blockedCodes.contains(trimmed)) return true;

		int[] sides = {0, 80, 176};
		for(int ms : sides) {
			String hash = UnitHasher.hash(parsed.code(), ms);
			if(hash != null && blocked.containsKey(hash)) return true;
		}
		return false;
	}

	private static boolean rejectedCanvas(Object config) {
		if(blockedCanvases.isEmpty()) return false;
		if(config instanceof byte[] data) {
			if(blockedCanvases.contains(Arrays.hashCode(data))) return true;
		}
		return false;
	}

	private static void rebuild() {
		blocked.clear();
		blockedCodes.clear();
		blockedCanvases.clear();
		blockedArts.clear();

		var rejected = new Seq<Art>();
		for(var art : ArtsStore.arts) {
			if(ArtStatus.of(art.status) == ArtStatus.rejected) rejected.add(art);
		}
		if(rejected.isEmpty()) return;
		var models = ArtsStore.snapshotModels(rejected);
		for(var art : rejected) index(art, models.get(art.id));
	}

	private static void index(Art art) {
		if(ArtStatus.of(art.status) != ArtStatus.rejected) return;
		index(art, ArtsStore.snapshotModel(art));
	}

	private static void index(Art art, @Nullable ArtSnapshot model) {
		if(ArtStatus.of(art.status) != ArtStatus.rejected) return;
		if(!blockedArts.contains(art)) blockedArts.add(art);

		if(model == null) {
			Log.warn("No art (#@) snapshot - program not blocked", art.id);
			return;
		}

		int indexed = 0;
		for(var element : model.elements) {
			if (element instanceof ArtSnapshot.Display display) {
				for(var processor : display.processors) {
					if (processor.program != null && processor.program.code != null) {
						String trimmed = processor.program.code.trim();
						if (!trimmed.isEmpty()) blockedCodes.add(trimmed);
						int[] sides = {0, 80, 176, processor.maxSides};
						for (int ms : sides) {
							String h = UnitHasher.hash(processor.program.code, ms);
							if (h != null) {
								blocked.put(h, art);
								indexed++;
							}
						}
					}
				}
			} else if (element instanceof ArtSnapshot.Canvas canvas) {
				if (canvas.pixels != null && canvas.pixels.length > 0) {
					blockedCanvases.add(Arrays.hashCode(canvas.pixels));
				}
				for(var processor : canvas.processors) {
					if (processor.program != null && processor.program.code != null) {
						String trimmed = processor.program.code.trim();
						if (!trimmed.isEmpty()) blockedCodes.add(trimmed);
						int[] sides = {0, 80, 176, processor.maxSides};
						for (int ms : sides) {
							String h = UnitHasher.hash(processor.program.code, ms);
							if (h != null) {
								blocked.put(h, art);
								indexed++;
							}
						}
					}
				}
			}
		}
	}

	private static void wipeRejectedFromWorld() {
		if(Vars.world == null) return;
		for(var entry : ArtsCollector.attachments.entries()) {
			var logicSeq = entry.value;
			if(logicSeq != null) {
				for(var logic : logicSeq) {
					if(logic.isAdded() && rejectedCode(logic.code)) {
						logic.updateCode("");
					}
				}
			}
		}
	}

	private static void warn(Player player) {
		long now = Time.millis();
		Long last = warned.get(player.uuid());
		if (last != null && now - last < warnCooldown) return;
		if (warned.size >= 64) prune(warned, warnCooldown);
		warned.put(player.uuid(), now);
//		player.sendMessage("[orange]This art was rejected by moderators - building it is blocked.");
	}

	private static void notifyAuthor(Art art) {
		String uuid = SensitiveData.resolve(art.author);
		if(uuid == null || uuid.isEmpty()) return;

//		String reason = art.reason == null || art.reason.isEmpty() ? "" : "\n[white]Reason: [orange]" + art.reason + "[]";
//		for(var player : Groups.player) {
//			if(!uuid.equals(player.uuid())) continue;
//			player.sendMessage("[orange]Your art #" + art.id + " was rejected by moderators and can no longer be built" + reason);
//		}
	}
}
