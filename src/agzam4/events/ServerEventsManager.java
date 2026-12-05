package agzam4.events;

import agzam4.Game;
import agzam4.maps.MapsManager;
import agzam4.utils.Log;
import arc.Events;
import arc.files.Fi;
import arc.func.Boolf;
import arc.func.Cons2;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.game.EventType.*;
import mindustry.gen.Player;

import static mindustry.Vars.*;

public class ServerEventsManager {

	public static Fi eventsPath = Fi.get(Vars.saveDirectory + "/active-events.txt");
	
	private ServerEventsManager() {};
	
	public static final Seq<ServerEvent> events = Seq.with();
	public static final Seq<ServerEvent> activeEvents = Seq.with();
	public static final Seq<ServerEvent> targetEvents = Seq.with();
	
	private static Boolf<ServerEvent> runningFilter = e -> e.isRunning();

	public static long eventsTPS = 1_000 / 60;

	public static boolean[] isEventsOn;

	private static boolean isLoaded = false;
	private static @Nullable RecoveryEventsState pendingRecovery;
	boolean isRunning = false;

	private static class RecoveryEventsState {
		final Seq<String> activeNames = new Seq<>();
		final Seq<String> runningNames = new Seq<>();
		final ObjectMap<String, Jval> states = new ObjectMap<>();
	}
	
	public static void init() {
		EventsLabels.init();
		
		for (var child : Vars.dataDirectory.child("events").list()) {
			if(!child.extension().equals("jar") && !child.extension().equals("zip")) continue;
			try {
				events.addAll(EventsLoader.load(child));
			} catch (Exception e) {
				e.printStackTrace();
			}
		}
		
		if(eventsPath.exists()) {
			try {
				for (String name : eventsPath.readString().split("\n")) {
					ServerEvent e = find(name);
					if(e == null) return;
					targetEvents.add(e);
				}
			} catch (Exception exception) {
				Log.err(exception);
			}
		}
		
		Events.on(WorldLoadBeginEvent.class, e -> {
			events.each(event -> event.stop());
			EventsBlocks.reset();
			EventsLabels.reset();
			applyMapEvents();
			isLoaded = false;
			world.setGenerating(true);
        });
		
		registerEvent(UnitDestroyEvent.class, 	(se,e) -> se.unitDestroy(e));
		registerEvent(DepositEvent.class, 		(se,e) -> se.deposit(e));
		registerEvent(WithdrawEvent.class, 		(se,e) -> se.withdraw(e));
		registerEvent(TapEvent.class, 			(se,e) -> se.tap(e));
		registerEvent(ConfigEvent.class, 		(se,e) -> se.config(e));
		registerEvent(BlockBuildEndEvent.class, (se,e) -> se.blockBuildEnd(e));
		registerEvent(BlockDestroyEvent.class, 	(se,e) -> se.blockDestroy(e));
		
    	Log.info("[blue]@[] events loaded", events.size);
	}

	
	private static <T> void registerEvent(Class<T> type, Cons2<ServerEvent, T> listener) {
		Events.on(type, e -> {
			if(!isLoaded) return;
			activeEvents.each(se -> {
				if(runningFilter.get(se)) listener.get(se, e);
			});
		});
	}

	private static boolean firstUpdate = false;
	
	public static void worldLoadEnd(WorldLoadEndEvent e) {
		RecoveryEventsState recovery = pendingRecovery;
		pendingRecovery = null;

		if(MapsManager.current == null && recovery == null) return;
		if(world != null) EventsBlocks.set();

		if(recovery != null) {
			activeEvents.clear();
			for (int i = 0; i < recovery.activeNames.size; i++) {
				ServerEvent event = find(recovery.activeNames.get(i));
				if(event != null && !activeEvents.contains(event)) {
					activeEvents.add(event);
				}
			}
			activeEvents.each(event -> event.prepare());
			activeEvents.each(event -> {
				if(recovery.runningNames.isEmpty() || recovery.runningNames.contains(event.name)) {
					event.run();
				}
			});
			activeEvents.each(event -> {
				Jval state = recovery.states.get(event.name);
				if(state != null) {
					try {
						event.loadState(state);
					} catch (Throwable t) {
						Log.err(t);
					}
				}
			});
		} else {
			activeEvents.each(event -> event.prepare());
			activeEvents.each(event -> event.run());
		}

		if(world != null) world.setGenerating(false);
		firstUpdate = true;
		isLoaded = true;
	}

	public static void resetAfterFailedLoad() {
		pendingRecovery = null;
		events.each(event -> event.stop());
		activeEvents.clear();
		EventsBlocks.reset();
		EventsLabels.reset();
		isLoaded = false;
		if(world != null) world.setGenerating(false);
	}

	/**
	 * Collects active events and their serialized states for emergency recovery.
	 */
	public static Jval collectRecoveryData() {
		Jval root = Jval.newObject();
		Jval active = Jval.newArray();
		Jval running = Jval.newArray();
		Jval states = Jval.newObject();

		for (int i = 0; i < activeEvents.size; i++) {
			ServerEvent event = activeEvents.get(i);
			if(event == null) continue;
			active.add(event.name);
			if(event.isRunning()) {
				running.add(event.name);
			}
			try {
				Jval state = event.saveState();
				if(state != null) {
					states.put(event.name, state);
				}
			} catch (Throwable t) {
				Log.err(t);
			}
		}

		root.put("active", active);
		root.put("running", running);
		root.put("states", states);
		return root;
	}

	/**
	 * Schedules event states to be restored on the next {@link WorldLoadEndEvent}.
	 */
	public static void setPendingRecovery(@Nullable Jval data) {
		if(data == null || !data.isObject()) {
			pendingRecovery = null;
			return;
		}
		RecoveryEventsState recovery = new RecoveryEventsState();
		if(data.has("active") && data.get("active").isArray()) {
			for (Jval item : data.get("active").asArray()) {
				if(item.isString()) recovery.activeNames.add(item.asString());
			}
		}
		if(data.has("running") && data.get("running").isArray()) {
			for (Jval item : data.get("running").asArray()) {
				if(item.isString()) recovery.runningNames.add(item.asString());
			}
		}
		if(data.has("states") && data.get("states").isObject()) {
			for (var entry : data.get("states").asObject()) {
				if(entry.value != null) {
					recovery.states.put(entry.key, entry.value);
				}
			}
		}
		pendingRecovery = recovery;
	}
	
	public static void update() {
		if(isLoaded) {
			activeEvents.each(e -> e.update());
			if(firstUpdate) {
				firstUpdate = false;
			}
			EventsBlocks.update();
		}
	}

	public static void playerJoin(PlayerJoin e) {
		if(!isLoaded) return;
		activeEvents.each(se -> {
			if(runningFilter.get(se)) se.playerJoin(e);
		});
	}

	public static void runEvent(String commandName) {
		ServerEvent event = find(commandName);
		if(event == null) {
			Log.info("Event not found!");
			return;
		}
		if(targetEvents.contains(event)) {
			Log.info("Event already active!");
			return;
		}
		targetEvents.add(event);
		save();
		event.announce();
	}
	
	private static void save() {
		eventsPath.writeString(targetEvents.toString("\n", e -> e.name), false);
		Log.info("Saving events to [blue]@[]", eventsPath.absolutePath());
	}

	public static void stopEvent(String commandName) {
		ServerEvent event = find(commandName);
		if(event == null) return;
		event.stop();
		activeEvents.remove(event);
		save();
	}
	
	public static @Nullable ServerEvent find(String name) {
		return events.find(e -> e.name.equals(name));
	}

	/**
	 * !!! Warning !!!
	 * need /sync every player on fast start
	 *  
	 */
	public static void fastRunEvent(String commandName) {
		ServerEvent event = find(commandName);
		if(event == null) {
			Log.info("Event not found!");
			return;
		}
		if(activeEvents.contains(event)) {
			Log.info("Event already active!");
			return;
		} else {
			event.prepare();
			event.run();
			isLoaded = true;
			activeEvents.add(event);
			save();
			Game.sync();
		}
	}

//	public @Nullable ServerEvent getEventByCommandName(String commandName) {
//		for (int i = 0; i < getServerEventsCount(); i++) {
//			if(commandName.equals(getServerEvent(i).getCommandName())) {
//				return getServerEvent(i);
//			}
//		}
//		return null;
//	}
//	
//
//	public @Nullable static ServerEvents getEventEnumByCommandName(String commandName) {
//		for (int i = 0; i < ServerEvents.values().length; i++) {
//			if(commandName.equals(ServerEvents.values()[i].getEvent().getCommandName())) {
//				return ServerEvents.values()[i];
//			}
//		}
//		return null;
//	}

	public static void trigger(Player player, String... args) {
		activeEvents.each(e -> e.trigger(player, args));
	}
	
	private static void applyMapEvents() {
		ObjectSet<ServerEvent> events = ObjectSet.with();
		
		// Global events
		events.addAll(targetEvents);
		
		// Map events
		if(MapsManager.current != null) {
			MapsManager.current.events.each((event, value) -> {
				if(value) events.add(find(event));
				else events.remove(find(event));
			});
		}

		activeEvents.clear();
		activeEvents.addAll(events);
		
		
//		activeEvents.each(e -> e.runSilently());
		
		
//		if(eventMap != null || nextEventMap != null) {
//			for (int i = 0; i < activeEvents.size(); i++) {
//				ServerEvent event = activeEvents.get(i);
//				if(activeEvents.contains(event)) {
//					event.stop();
//				}
//			}
//			activeEvents.clear();
//			if(nextEventMap == null) {
//				Log.info("loaded events: @", Arrays.toString(defaultEvents));
//				for (int i = 0; i < defaultEvents.length; i++) {
//					if(defaultEvents[i]) {
//						ServerEvent event = ServerEvents.values()[i].event;
//						if(!activeEvents.contains(event)) {
//							activeEvents.add(event);
//							event.runSilently();
//						}
//					}
//				}
//			} else {
//				for (int i = 0; i < ServerEvents.values().length; i++) {
//					ServerEvents s = ServerEvents.values()[i];
//					if(nextEventMap.has(s)) {
//						ServerEvent event = s.event;
//						if(!activeEvents.contains(event)) {
//							activeEvents.add(event);
//							event.runSilently();
//						}
//					}
//				}
//			}
//		}
//		eventMap = nextEventMap;
//		nextEventMap = null;
	}
}
