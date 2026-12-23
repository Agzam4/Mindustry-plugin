package agzam4.utils;

import java.lang.ref.Reference;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import agzam4.AgzamPlugin;
import agzam4.CommandsManager;
import agzam4.Emoji;
import agzam4.Images;
import agzam4.PlayersData;
import agzam4.admins.Admins;
import agzam4.antigrif.AntigriefReactor;
import agzam4.antigrif.Antigriefs;
import agzam4.antigrif.ProcessorsAntigrief;
import agzam4.api.endpoints.ApiServer.CategoryMemoryEntry;
import agzam4.api.endpoints.ApiServer.ClassHistogramEntry;
import agzam4.api.endpoints.ApiServer.MemorySnapshot;
import agzam4.arts.Arts;
import agzam4.arts.ArtsStore;
import agzam4.bans.Bans;
import agzam4.bot.Bots;
import agzam4.bot.TelegramBot;
import agzam4.database.Databases;
import agzam4.database.Users;
import agzam4.events.ServerEventsManager;
import agzam4.geo.GeoIp;
import agzam4.logs.Logs;
import agzam4.maps.MapsManager;
import agzam4.maps.MapsUi;
import agzam4.roles.Roles;
import agzam4.server.MemoryGuard;
import mindustry.Vars;
import mindustry.gen.Groups;

/**
 * Walks live JVM object graphs from known Mindustry and plugin roots to attribute
 * memory usage (including byte[] and String internals) to hierarchical categories.
 */
public final class MemoryDeepAnalyzer {

	public static final String unattributedId = "unattributed";
	public static final String unattributedName = "Нераспределённое / JVM";
	public static final String unattributedDescription = "Объекты вне корней анализа: внутренности JVM/GC, потоки, кеши драйверов (SQLite/Netty), classloaders";

	private static final int maxVisitedObjects = 2_500_000;
	private static final int objectHeaderBytes = 12;
	private static final int arrayHeaderBytes = 16;
	private static final int compressedOopBytes = 4;

	private MemoryDeepAnalyzer() {
	}

	public static final class CategorySpec {
		public final String id;
		public final String parentId;
		public final String name;
		public final String description;
		final List<Object> objectRoots = new ArrayList<>();
		final List<Class<?>> staticClassRoots = new ArrayList<>();

		public CategorySpec(String id, String parentId, String name) {
			this(id, parentId, name, null);
		}

		public CategorySpec(String id, String parentId, String name, String description) {
			this.id = id;
			this.parentId = parentId;
			this.name = name;
			this.description = description;
		}

		public CategorySpec addRoot(Object root) {
			if(root != null) objectRoots.add(root);
			return this;
		}

		public CategorySpec addStaticRoot(Class<?> clazz) {
			if(clazz != null) staticClassRoots.add(clazz);
			return this;
		}
	}

	public static void analyze(MemorySnapshot snap) {
		long startNs = System.nanoTime();
		List<CategorySpec> specs = buildDefaultCategories();
		analyzeWithCategories(snap, specs, startNs);
	}

	public static void analyzeWithCategories(MemorySnapshot snap, List<CategorySpec> specs) {
		analyzeWithCategories(snap, specs, System.nanoTime());
	}

	private static void analyzeWithCategories(MemorySnapshot snap, List<CategorySpec> specs, long startNs) {
		snap.deep = true;
		if(specs == null || specs.isEmpty()) {
			snap.categories = new CategoryMemoryEntry[0];
			return;
		}

		int count = specs.size();
		Map<String, Integer> idToIndex = new LinkedHashMap<>(count * 2);
		for(int i = 0; i < count; i++) {
			idToIndex.put(specs.get(i).id, i);
		}

		int[] parentIndex = new int[count];
		for(int i = 0; i < count; i++) {
			String pid = specs.get(i).parentId;
			parentIndex[i] = pid != null && idToIndex.containsKey(pid) ? idToIndex.get(pid) : -1;
		}

		long[] catInstances = new long[count];
		long[] catBytes = new long[count];
		@SuppressWarnings("unchecked")
		Map<String, long[]>[] catClasses = new HashMap[count];
		for(int i = 0; i < count; i++) {
			catClasses[i] = new HashMap<>();
		}

		IdentitySet visited = new IdentitySet(1 << 15);
		ObjectStack stack = new ObjectStack(4096);
		Map<Class<?>, ClassMeta> metaCache = new HashMap<>(512);
		boolean[] truncated = { false };

		for(int i = 0; i < count; i++) {
			CategorySpec spec = specs.get(i);
			for(Object root : spec.objectRoots) {
				pushIfUnvisited(root, visited, stack, truncated);
			}
			for(Class<?> staticClass : spec.staticClassRoots) {
				pushStaticFields(staticClass, visited, stack, truncated);
			}

			while(!stack.isEmpty()) {
				Object obj = stack.pop();
				walkObject(obj, i, catInstances, catBytes, catClasses[i], visited, stack, metaCache, truncated);
			}
		}

		// Roll up leaf/child counts into parent categories (deepest first: iterate backwards since parents precede children, or loop until stable)
		long[] totalCatInstances = catInstances.clone();
		long[] totalCatBytes = catBytes.clone();
		@SuppressWarnings("unchecked")
		Map<String, long[]>[] totalCatClasses = new HashMap[count];
		for(int i = 0; i < count; i++) {
			totalCatClasses[i] = new HashMap<>();
			for(Map.Entry<String, long[]> e : catClasses[i].entrySet()) {
				totalCatClasses[i].put(e.getKey(), new long[] { e.getValue()[0], e.getValue()[1] });
			}
		}

		// Multi-pass or bottom-up by depth
		int[] depth = new int[count];
		int maxDepth = 0;
		for(int i = 0; i < count; i++) {
			int d = 0;
			int p = parentIndex[i];
			while(p != -1 && d < count) {
				d++;
				p = parentIndex[p];
			}
			depth[i] = d;
			if(d > maxDepth) maxDepth = d;
		}

		for(int d = maxDepth; d > 0; d--) {
			for(int i = 0; i < count; i++) {
				if(depth[i] != d) continue;
				int p = parentIndex[i];
				if(p == -1) continue;
				totalCatInstances[p] += totalCatInstances[i];
				totalCatBytes[p] += totalCatBytes[i];
				mergeClassMaps(totalCatClasses[p], totalCatClasses[i]);
			}
		}

		long measuredRootInstances = 0;
		long measuredRootBytes = 0;
		List<CategoryMemoryEntry> categoryList = new ArrayList<>(count + 1);
		for(int i = 0; i < count; i++) {
			if(totalCatInstances[i] <= 0 && totalCatBytes[i] <= 0) continue;
			CategorySpec spec = specs.get(i);
			CategoryMemoryEntry entry = new CategoryMemoryEntry();
			entry.id = spec.id;
			entry.parentId = spec.parentId;
			entry.name = spec.name;
			entry.description = spec.description;
			entry.instances = totalCatInstances[i];
			entry.bytes = totalCatBytes[i];
			categoryList.add(entry);
			if(parentIndex[i] == -1) {
				measuredRootInstances += totalCatInstances[i];
				measuredRootBytes += totalCatBytes[i];
			}
		}

		if(snap.totalBytes > measuredRootBytes || snap.totalInstances > measuredRootInstances) {
			CategoryMemoryEntry unattr = new CategoryMemoryEntry();
			unattr.id = unattributedId;
			unattr.parentId = null;
			unattr.name = unattributedName;
			unattr.description = unattributedDescription;
			unattr.instances = Math.max(0, snap.totalInstances - measuredRootInstances);
			unattr.bytes = Math.max(0, snap.totalBytes - measuredRootBytes);
			categoryList.add(unattr);
		}

		snap.categories = categoryList.toArray(new CategoryMemoryEntry[0]);
		snap.deepVisitedObjects = visited.size();
		snap.deepTruncated = truncated[0];
		snap.deepDurationMs = (System.nanoTime() - startNs) / 1_000_000L;

		if(snap.histogram != null) {
			for(ClassHistogramEntry hist : snap.histogram) {
				hist.breakdown = buildClassBreakdown(hist, specs, parentIndex, totalCatClasses);
			}
		}
	}

	private static CategoryMemoryEntry[] buildClassBreakdown(
			ClassHistogramEntry hist,
			List<CategorySpec> specs,
			int[] parentIndex,
			Map<String, long[]>[] totalCatClasses) {

		int count = specs.size();
		long measuredRootInstances = 0;
		long measuredRootBytes = 0;
		List<CategoryMemoryEntry> list = new ArrayList<>();

		for(int i = 0; i < count; i++) {
			long[] vals = totalCatClasses[i].get(hist.className);
			if(vals == null || (vals[0] <= 0 && vals[1] <= 0)) continue;
			CategorySpec spec = specs.get(i);
			CategoryMemoryEntry entry = new CategoryMemoryEntry();
			entry.id = spec.id;
			entry.parentId = spec.parentId;
			entry.name = spec.name;
			entry.description = spec.description;
			entry.instances = vals[0];
			entry.bytes = vals[1];
			list.add(entry);
			if(parentIndex[i] == -1) {
				measuredRootInstances += vals[0];
				measuredRootBytes += vals[1];
			}
		}

		if(list.isEmpty()) return null;

		if(hist.bytes > measuredRootBytes || hist.instances > measuredRootInstances) {
			CategoryMemoryEntry unattr = new CategoryMemoryEntry();
			unattr.id = unattributedId;
			unattr.parentId = null;
			unattr.name = unattributedName;
			unattr.description = unattributedDescription;
			unattr.instances = Math.max(0, hist.instances - measuredRootInstances);
			unattr.bytes = Math.max(0, hist.bytes - measuredRootBytes);
			list.add(unattr);
		}

		return list.toArray(new CategoryMemoryEntry[0]);
	}

	private static void mergeClassMaps(Map<String, long[]> target, Map<String, long[]> source) {
		for(Map.Entry<String, long[]> e : source.entrySet()) {
			long[] cur = target.get(e.getKey());
			long[] add = e.getValue();
			if(cur == null) {
				target.put(e.getKey(), new long[] { add[0], add[1] });
			} else {
				cur[0] += add[0];
				cur[1] += add[1];
			}
		}
	}

	private static List<CategorySpec> buildDefaultCategories() {
		List<CategorySpec> list = new ArrayList<>();

		// Order matters for shared references: specific/static definitions first, then entities, then world, then plugin.
		list.add(new CategorySpec("game", null, "Игра",
				"Игровые структуры Mindustry: контент, сущности, мир, состояние и карты"));
		list.add(new CategorySpec("game.content", "game", "Контент",
				"Загруженный контент и моды (Vars.content, Vars.mods)")
				.addRoot(Vars.content)
				.addRoot(Vars.mods));

		list.add(new CategorySpec("game.entities", "game", "Сущности",
				"Активные игровые сущности (Groups.*): постройки, юниты, игроки, снаряды"));
		list.add(new CategorySpec("game.entities.buildings", "game.entities", "Постройки",
				"Постройки на карте (Groups.build)")
				.addRoot(Groups.build));
		list.add(new CategorySpec("game.entities.units", "game.entities", "Юниты и враги",
				"Все юниты, дроны и враги (Groups.unit)")
				.addRoot(Groups.unit));
		list.add(new CategorySpec("game.entities.players", "game.entities", "Игроки (в мире)",
				"Сущности игроков на карте (Groups.player)")
				.addRoot(Groups.player));
		list.add(new CategorySpec("game.entities.bullets", "game.entities", "Снаряды и эффекты",
				"Снаряды, погода, синхронизация (Groups.bullet, weather, sync, draw)")
				.addRoot(Groups.bullet)
				.addRoot(Groups.weather)
				.addRoot(Groups.sync)
				.addRoot(Groups.draw));

		list.add(new CategorySpec("game.world", "game", "Мир",
				"Тайлы карты, спавнер волн, поиск пути, туман войны, индексатор (Vars.world, spawner, pathfinder, fogControl, indexer)")
				.addRoot(Vars.world)
				.addRoot(Vars.spawner)
				.addRoot(Vars.pathfinder)
				.addRoot(Vars.fogControl)
				.addRoot(Vars.indexer));
		list.add(new CategorySpec("game.state", "game", "Состояние и логика",
				"Состояние игры, правила, волны, команды, логика (Vars.state, logic, control)")
				.addRoot(Vars.state)
				.addRoot(Vars.logic)
				.addRoot(Vars.control));
		list.add(new CategorySpec("game.maps", "game", "Карты",
				"Загруженные карты и менеджер карт (Vars.maps, MapsManager, MapsUi)")
				.addRoot(Vars.maps)
				.addStaticRoot(MapsManager.class)
				.addStaticRoot(MapsUi.class));

		list.add(new CategorySpec("players", null, "Данные игроков",
				"Профили игроков, права, баны, роли и достижения"));
		list.add(new CategorySpec("players.data", "players", "PlayersData",
				"Статистика и сохранённые данные игроков плагина (PlayersData)")
				.addStaticRoot(PlayersData.class));
		var admins = Vars.netServer != null ? Vars.netServer.admins : null;
		list.add(new CategorySpec("players.admins", "players", "Админы и баны",
				"Профили PlayerInfo, списки банов/киков Mindustry, боты и админы плагина"));
		list.add(new CategorySpec("players.admins.info", "players.admins", "PlayerInfo Mindustry",
				"Кэш игроков Mindustry: ники, IP, UUID, счётчики входов (Administration.playerInfo)")
				.addRoot(admins != null ? admins.playerInfo : null));
		list.add(new CategorySpec("players.admins.mindustryBans", "players.admins", "Баны и фильтры Mindustry",
				"Забаненные/кикнутые IP, подсети, DoS-блэклист, фильтры чата/действий (Administration)")
				.addRoot(admins != null ? admins.bannedIPs : null)
				.addRoot(admins != null ? admins.kickedIPs : null)
				.addRoot(admins != null ? admins.subnetBans : null)
				.addRoot(admins != null ? admins.dosBlacklist : null)
				.addRoot(admins != null ? admins.bannedNames : null)
				.addRoot(admins != null ? admins.whitelist : null)
				.addRoot(admins != null ? admins.chatFilters : null)
				.addRoot(admins != null ? admins.actionFilters : null));
		list.add(new CategorySpec("players.admins.pluginBans", "players.admins", "Баны и боты плагина",
				"IP-список ботов и таблица банов/эскалаций плагина (Bans.bots, Bans.table)")
				.addRoot(Bans.bots)
				.addRoot(Bans.table)
				.addStaticRoot(Bans.class));
		list.add(new CategorySpec("players.admins.pluginAdmins", "players.admins", "Админы плагина",
				"Права и кэш администраторов плагина (Admins, Administration)")
				.addStaticRoot(Admins.class)
				.addRoot(admins));
		list.add(new CategorySpec("players.roles", "players", "Роли и достижения",
				"Система ролей (Roles) и достижения (AchievementsManager)")
				.addStaticRoot(Roles.class)
				.addRoot(AgzamPlugin.achievementsManager));

		list.add(new CategorySpec("plugin", null, "Плагин",
				"Подсистемы AgzamPlugin: резерв OOM, GeoIP, антигриф, боты, БД, арты"));
		list.add(new CategorySpec("plugin.reserve", "plugin", "Резерв MemoryGuard",
				"Аварийный буфер памяти на случай OOM (MemoryGuard.emergencyReserve)")
				.addStaticRoot(MemoryGuard.class));
		list.add(new CategorySpec("plugin.geo", "plugin", "GeoIP",
				"Загруженные в память базы MaxMind GeoIP (GeoIp)")
				.addStaticRoot(GeoIp.class));
		list.add(new CategorySpec("plugin.antigrief", "plugin", "Антигриф и логи",
				"История действий/антигрифа и буферы логов (Antigriefs, AntigriefReactor, ProcessorsAntigrief, Logs)")
				.addStaticRoot(Antigriefs.class)
				.addStaticRoot(AntigriefReactor.class)
				.addStaticRoot(ProcessorsAntigrief.class)
				.addStaticRoot(Logs.class));
		list.add(new CategorySpec("plugin.bots", "plugin", "Боты и API",
				"Telegram-бот, уведомления и обработчики команд (Bots, TelegramBot)")
				.addStaticRoot(Bots.class)
				.addStaticRoot(TelegramBot.class));
		list.add(new CategorySpec("plugin.db", "plugin", "База данных",
				"SQLite-подключения и кешированные сущности таблиц (Databases, Users)")
				.addStaticRoot(Databases.class)
				.addStaticRoot(Users.class));
		list.add(new CategorySpec("plugin.arts", "plugin", "Арты и изображения",
				"Кеши артов, изображений и эмодзи (Arts, ArtsStore, Images, Emoji)")
				.addStaticRoot(Arts.class)
				.addStaticRoot(ArtsStore.class)
				.addStaticRoot(Images.class)
				.addStaticRoot(Emoji.class));
		list.add(new CategorySpec("plugin.other", "plugin", "Прочее плагина",
				"AgzamPlugin, менеджер ивентов и команды (ServerEventsManager, CommandsManager)")
				.addStaticRoot(AgzamPlugin.class)
				.addStaticRoot(ServerEventsManager.class)
				.addStaticRoot(CommandsManager.class));

		list.add(new CategorySpec("net", null, "Сеть",
				"Сетевой стек Mindustry и активные подключения (Vars.net, Vars.netServer)")
				.addRoot(Vars.net)
				.addRoot(Vars.netServer));

		return list;
	}

	private static void pushStaticFields(Class<?> clazz, IdentitySet visited, ObjectStack stack, boolean[] truncated) {
		Field[] fields = clazz.getDeclaredFields();
		for(Field f : fields) {
			if(!Modifier.isStatic(f.getModifiers())) continue;
			if(f.getType().isPrimitive()) continue;
			if(isSkippedType(f.getType())) continue;
			try {
				f.setAccessible(true);
				Object val = f.get(null);
				pushIfUnvisited(val, visited, stack, truncated);
			} catch(Throwable ignored) {
			}
		}
	}

	private static void walkObject(
			Object obj,
			int catIdx,
			long[] catInstances,
			long[] catBytes,
			Map<String, long[]> classMap,
			IdentitySet visited,
			ObjectStack stack,
			Map<Class<?>, ClassMeta> metaCache,
			boolean[] truncated) {

		Class<?> cls = obj.getClass();
		String className = cls.getName();

		if(cls.isArray()) {
			int len = Array.getLength(obj);
			long size = estimateArraySize(cls.getComponentType(), len);
			recordObject(catIdx, catInstances, catBytes, classMap, className, size);

			if(!cls.getComponentType().isPrimitive()) {
				Object[] arr = (Object[]) obj;
				for(int i = 0; i < arr.length; i++) {
					pushIfUnvisited(arr[i], visited, stack, truncated);
				}
			}
			return;
		}

		ClassMeta meta = metaCache.get(cls);
		if(meta == null) {
			meta = buildClassMeta(cls);
			metaCache.put(cls, meta);
		}

		recordObject(catIdx, catInstances, catBytes, classMap, className, meta.shallowSize);

		for(Field f : meta.refFields) {
			try {
				pushIfUnvisited(f.get(obj), visited, stack, truncated);
			} catch(Throwable ignored) {
			}
		}

		if(meta.hasInaccessibleFields) {
			if(obj instanceof String s) {
				long backingBytes = estimateArraySize(byte.class, estimateStringByteLength(s));
				recordObject(catIdx, catInstances, catBytes, classMap, "[B", backingBytes);
			} else if(obj instanceof Map<?, ?> map) {
				try {
					for(Map.Entry<?, ?> e : map.entrySet()) {
						pushIfUnvisited(e.getKey(), visited, stack, truncated);
						pushIfUnvisited(e.getValue(), visited, stack, truncated);
					}
				} catch(Throwable ignored) {
				}
			} else if(obj instanceof Collection<?> col) {
				try {
					for(Object item : col) {
						pushIfUnvisited(item, visited, stack, truncated);
					}
				} catch(Throwable ignored) {
				}
			} else if(obj instanceof ByteBuffer buf) {
				if(buf.hasArray()) {
					try {
						pushIfUnvisited(buf.array(), visited, stack, truncated);
					} catch(Throwable ignored) {
					}
				}
			}
		}
	}

	private static void recordObject(
			int catIdx,
			long[] catInstances,
			long[] catBytes,
			Map<String, long[]> classMap,
			String className,
			long size) {
		catInstances[catIdx]++;
		catBytes[catIdx] += size;
		long[] vals = classMap.get(className);
		if(vals == null) {
			classMap.put(className, new long[] { 1L, size });
		} else {
			vals[0]++;
			vals[1] += size;
		}
	}

	private static void pushIfUnvisited(Object obj, IdentitySet visited, ObjectStack stack, boolean[] truncated) {
		if(obj == null || truncated[0]) return;
		if(isSkippedType(obj.getClass())) return;
		if(visited.size() >= maxVisitedObjects) {
			truncated[0] = true;
			return;
		}
		if(visited.add(obj)) {
			stack.push(obj);
		}
	}

	private static boolean isSkippedType(Class<?> cls) {
		return cls == Class.class
				|| ClassLoader.class.isAssignableFrom(cls)
				|| Thread.class.isAssignableFrom(cls)
				|| ThreadGroup.class.isAssignableFrom(cls)
				|| Reference.class.isAssignableFrom(cls)
				|| cls == Method.class
				|| cls == Field.class
				|| cls == Constructor.class
				|| cls == Package.class
				|| cls == Module.class
				|| cls.getName().startsWith("java.lang.invoke.");
	}

	private static ClassMeta buildClassMeta(Class<?> cls) {
		long fieldBytes = 0;
		List<Field> refs = new ArrayList<>();
		boolean hasInaccessible = false;

		Class<?> cur = cls;
		while(cur != null && cur != Object.class) {
			for(Field f : cur.getDeclaredFields()) {
				if(Modifier.isStatic(f.getModifiers())) continue;
				Class<?> ft = f.getType();
				fieldBytes += primitiveOrRefSize(ft);
				if(ft.isPrimitive() || isSkippedType(ft)) continue;
				try {
					f.setAccessible(true);
					refs.add(f);
				} catch(RuntimeException ignored) {
					hasInaccessible = true;
				}
			}
			cur = cur.getSuperclass();
		}

		long shallow = align8(Math.max(16L, objectHeaderBytes + fieldBytes));
		return new ClassMeta(shallow, refs.toArray(new Field[0]), hasInaccessible);
	}

	private static int primitiveOrRefSize(Class<?> type) {
		if(!type.isPrimitive()) return compressedOopBytes;
		if(type == long.class || type == double.class) return 8;
		if(type == int.class || type == float.class) return 4;
		if(type == short.class || type == char.class) return 2;
		return 1;
	}

	private static long estimateArraySize(Class<?> componentType, int length) {
		int elemSize = primitiveOrRefSize(componentType);
		return align8(arrayHeaderBytes + (long) length * elemSize);
	}

	private static int estimateStringByteLength(String s) {
		int len = s.length();
		for(int i = 0; i < len; i++) {
			if(s.charAt(i) > 0xFF) {
				return len * 2;
			}
		}
		return len;
	}

	private static long align8(long size) {
		return (size + 7L) & ~7L;
	}

	private static final class ClassMeta {
		final long shallowSize;
		final Field[] refFields;
		final boolean hasInaccessibleFields;

		ClassMeta(long shallowSize, Field[] refFields, boolean hasInaccessibleFields) {
			this.shallowSize = shallowSize;
			this.refFields = refFields;
			this.hasInaccessibleFields = hasInaccessibleFields;
		}
	}

	private static final class IdentitySet {
		private Object[] table;
		private int size;
		private int threshold;

		IdentitySet(int initialCapacity) {
			int cap = Integer.highestOneBit(Math.max(16, initialCapacity - 1)) << 1;
			table = new Object[cap];
			threshold = (cap * 2) / 3;
		}

		int size() {
			return size;
		}

		boolean add(Object key) {
			if(size >= threshold) resize();
			int mask = table.length - 1;
			int idx = mixHash(key) & mask;
			while(true) {
				Object cur = table[idx];
				if(cur == null) {
					table[idx] = key;
					size++;
					return true;
				}
				if(cur == key) return false;
				idx = (idx + 1) & mask;
			}
		}

		private void resize() {
			Object[] old = table;
			int newCap = old.length << 1;
			Object[] next = new Object[newCap];
			int mask = newCap - 1;
			for(Object key : old) {
				if(key == null) continue;
				int idx = mixHash(key) & mask;
				while(next[idx] != null) {
					idx = (idx + 1) & mask;
				}
				next[idx] = key;
			}
			table = next;
			threshold = (newCap * 2) / 3;
		}

		private static int mixHash(Object key) {
			int h = System.identityHashCode(key);
			return h ^ (h >>> 16);
		}
	}

	private static final class ObjectStack {
		private Object[] items;
		private int top;

		ObjectStack(int initialCapacity) {
			items = new Object[initialCapacity];
		}

		boolean isEmpty() {
			return top == 0;
		}

		void push(Object item) {
			if(top == items.length) {
				Object[] next = new Object[items.length << 1];
				System.arraycopy(items, 0, next, 0, items.length);
				items = next;
			}
			items[top++] = item;
		}

		Object pop() {
			Object item = items[--top];
			items[top] = null;
			return item;
		}
	}
}
