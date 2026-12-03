package agzam4.maps;

import static agzam4.Emoji.liquidsEmoji;
import static agzam4.Emoji.oreBlocksEmoji;

import agzam4.commands.Permissions;
import agzam4.roles.Roles;
import agzam4.votes.SkipmapVoteSession;
import arc.Events;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.Scaling;
import arc.util.Strings;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.content.Liquids;
import mindustry.game.EventType.GameOverEvent;
import mindustry.game.EventType.PlayerLeave;
import mindustry.game.Team;
import mindustry.gen.Call;
import mindustry.gen.Iconc;
import mindustry.gen.Player;
import mindustry.graphics.Pal;
import mindustry.maps.Map;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.ui.Menus;
import mindustry.ui.builder.MenuBuilder;
import mindustry.ui.builder.MenuResult;
import mindustry.ui.builder.UiBuilder;
import mindustry.ui.builder.UiBuilder.TableBuilder;

/**
 * Stateless DSL UI dialogs for {@code /maps} and {@code /mapinfo}.
 * Navigation state is encoded directly in button action IDs.
 */
public class MapsUi {

	public static final int pageSize = 6;
	private static final String texturePrefix = "map-preview-";
	private static final String textureDetail = "map-preview-detail";
	private static final String rootId = "root";

	private static final Item[] itemsDrops = {
			Items.copper, Items.lead, Items.scrap, Items.sand,
			Items.coal, Items.titanium, Items.thorium
	};
	private static final Liquid[] liquidDrops = {
			Liquids.water, Liquids.oil, Liquids.slag, Liquids.cryofluid
	};

	public enum MapFilter {
		all("Все"),
		custom("Кастом"),
		defaults("Обычные"),
		playlist("Плейлист");

		public final String label;

		MapFilter(String label) {
			this.label = label;
		}

		public static MapFilter parse(@Nullable String arg) {
			if(arg == null) return all;
			return switch(arg.toLowerCase()) {
				case "c", "custom" -> custom;
				case "default", "defaults" -> defaults;
				case "playlist" -> playlist;
				default -> all;
			};
		}

		public static MapFilter fromId(int ord) {
			MapFilter[] vals = values();
			return ord >= 0 && ord < vals.length ? vals[ord] : all;
		}
	}

	public record WorldResources(int[] ores, int[] liquids, int totalOres, int oreTypes) {}

	/** Tracks only active texture names per player so they can be removed on dialog close. */
	private static final ObjectMap<String, ObjectSet<String>> playerTextures = new ObjectMap<>();
	private static int menuId = -1;

	public static void init() {
		if(menuId != -1) return;
		menuId = Menus.registerMenuBuilder(MapsUi::handleResult);
		Events.on(PlayerLeave.class, e -> {
			if(e.player != null) playerTextures.remove(e.player.uuid());
		});
	}

	public static void showMaps(Player player, MapFilter filter) {
		if(player == null || player.con == null || menuId < 0) return;

		TableBuilder shell = UiBuilder.table().grow().margin(8f);
		shell.add(buildListContent(player, filter, 0, "", null).id(rootId).growY());

		MenuBuilder.of(shell)
				.id(menuId)
				.token(0L)
				.title("Карты сервера")
				.hideOnClick(false)
				.fillScreen(true)
				.show(player);
	}

	public static void showMapInfo(Player player) {
		if(player == null || player.con == null || menuId < 0) return;

		MapSlot slot = MapsManager.current;
		Map map = slot != null && slot.map() != null ? slot.map() : Vars.state.map;

		TableBuilder shell = UiBuilder.table().grow().margin(8f);
		shell.add(buildDetailContent(player, slot, map, -1, 0, false, null).id(rootId));

		MenuBuilder.of(shell)
				.id(menuId)
				.token(0L)
				.title("Информация о карте")
				.hideOnClick(false)
				.fillScreen(false)
				.show(player);
	}

	private static void handleResult(Player player, MenuResult result) {
		if(player == null) return;

		if(result.wasCancelled() || result.is("close")) {
			closeDialog(player, !result.wasCancelled());
			return;
		}

		String action = result.result;
		if(action == null) {
			closeDialog(player, false);
			return;
		}

		String query = safeStr(result.getString("searchQuery", "")).trim();

		if(action.startsWith("L:")) {
			String[] parts = action.split(":", 3);
			MapFilter filter = MapFilter.fromId(Strings.parseInt(parts.length > 1 ? parts[1] : "0", 0));
			int page = Math.max(0, Strings.parseInt(parts.length > 2 ? parts[2] : "0", 0));
			updateRoot(player, buildListContent(player, filter, page, query, null));
			return;
		}
		if(action.startsWith("S:")) {
			MapFilter filter = MapFilter.fromId(Strings.parseInt(action.substring(2), 0));
			updateRoot(player, buildListContent(player, filter, 0, query, null));
			return;
		}
		if(action.startsWith("C:")) {
			MapFilter filter = MapFilter.fromId(Strings.parseInt(action.substring(2), 0));
			updateRoot(player, buildListContent(player, filter, 0, "", null));
			return;
		}
		if(action.startsWith("I:")) {
			String[] parts = action.split(":", 4);
			int id = Strings.parseInt(parts.length > 1 ? parts[1] : "-1", -1);
			int filterOrd = Strings.parseInt(parts.length > 2 ? parts[2] : "0", 0);
			int page = Math.max(0, Strings.parseInt(parts.length > 3 ? parts[3] : "0", 0));
			MapSlot slot = findSlotById(id);
			if(slot != null && slot.map() != null) {
				updateRoot(player, buildDetailContent(player, slot, slot.map(), filterOrd, page, true, null));
			}
			return;
		}
		if(action.startsWith("B:")) {
			String[] parts = action.split(":", 3);
			MapFilter filter = MapFilter.fromId(Strings.parseInt(parts.length > 1 ? parts[1] : "0", 0));
			int page = Math.max(0, Strings.parseInt(parts.length > 2 ? parts[2] : "0", 0));
			updateRoot(player, buildListContent(player, filter, page, "", null));
			return;
		}
		if(action.equals("OL")) {
			showMaps(player, MapFilter.all);
			return;
		}
		if(action.startsWith("V:")) {
			String[] parts = action.split(":", 4);
			int id = Strings.parseInt(parts.length > 1 ? parts[1] : "-1", -1);
			MapFilter filter = MapFilter.fromId(Strings.parseInt(parts.length > 2 ? parts[2] : "0", 0));
			int page = Math.max(0, Strings.parseInt(parts.length > 3 ? parts[3] : "0", 0));
			MapSlot slot = findSlotById(id);
			if(slot == null || slot.map() == null) {
				updateRoot(player, buildListContent(player, filter, page, query, "[scarlet]Карта не найдена"));
				return;
			}
			String err = SkipmapVoteSession.tryStart(player, slot == MapsManager.current ? null : slot);
			if(err != null) {
				updateRoot(player, buildListContent(player, filter, page, query, err));
				return;
			}
			closeDialog(player, true);
			return;
		}
		if(action.startsWith("VD:")) {
			String[] parts = action.split(":", 4);
			int id = Strings.parseInt(parts.length > 1 ? parts[1] : "-1", -1);
			int filterOrd = Strings.parseInt(parts.length > 2 ? parts[2] : "-1", -1);
			int page = Math.max(0, Strings.parseInt(parts.length > 3 ? parts[3] : "0", 0));
			boolean fromList = filterOrd >= 0;
			MapSlot slot = findSlotById(id);
			if(slot == null || slot.map() == null) {
				updateRoot(player, buildDetailContent(player, null, Vars.state.map, filterOrd, page, fromList, "[scarlet]Карта не найдена"));
				return;
			}
			String err = SkipmapVoteSession.tryStart(player, slot == MapsManager.current ? null : slot);
			if(err != null) {
				updateRoot(player, buildDetailContent(player, slot, slot.map(), filterOrd, page, fromList, err));
				return;
			}
			closeDialog(player, true);
			return;
		}
		if(action.equals("VDS")) {
			String err = SkipmapVoteSession.tryStart(player, null);
			if(err != null) {
				updateRoot(player, buildDetailContent(player, null, Vars.state.map, -1, 0, false, err));
				return;
			}
			closeDialog(player, true);
			return;
		}
		if(action.startsWith("F:")) {
			int id = Strings.parseInt(action.substring(2), -1);
			MapSlot slot = findSlotById(id);
			if(!canForceChange(player)) {
				updateRoot(player, buildDetailContent(player, slot, slot != null ? slot.map() : Vars.state.map, -1, 0, false, "[scarlet]Недостаточно прав"));
				return;
			}
			if(slot == null || slot.map() == null) {
				updateRoot(player, buildDetailContent(player, null, Vars.state.map, -1, 0, false, "[scarlet]Карта не найдена"));
				return;
			}
			SkipmapVoteSession.stop();
			MapsManager.nextMap(slot);
			Call.sendMessage(Strings.format("[scarlet]Администратор []@[scarlet] принудительно сменил карту на [gold]@[]!",
					player.coloredName(), safeStr(slot.name())));
			closeDialog(player, true);
			Events.fire(new GameOverEvent(Team.derelict));
		}
	}

	private static void updateRoot(Player player, TableBuilder content) {
		if(player.con == null || menuId < 0) return;
		MenuBuilder.of(content).id(menuId).update(player, rootId);
	}

	private static void closeDialog(Player player, boolean hideMenu) {
		if(player.con != null) {
			removeAllTextures(player);
			if(hideMenu && menuId >= 0) Call.hideMenuBuilder(player.con, menuId);
		} else {
			playerTextures.remove(player.uuid());
		}
	}

	private static TableBuilder buildListContent(Player player, MapFilter filter, int page, String query, @Nullable String statusMessage) {
		Seq<MapSlot> filtered = collectFilteredMaps(player, filter, query);
		int totalCount = filtered.size;
		int totalPages = Math.max(1, Mathf.ceil((float) totalCount / pageSize));
		int clampedPage = Mathf.clamp(page, 0, totalPages - 1);

		int start = clampedPage * pageSize;
		int end = Math.min(totalCount, start + pageSize);
		Seq<MapSlot> pageItems = new Seq<>(pageSize);
		for(int i = start; i < end; i++) {
			pageItems.add(filtered.get(i));
		}

		sendListTextures(player, pageItems);

		int fOrd = filter.ordinal();
		TableBuilder root = UiBuilder.table().background("button").margin(12f).growY().maxWidth(600f).growX();

		// Filter tabs
		TableBuilder tabs = UiBuilder.table().growX().padBottom(8f);
		MapFilter[] filters = MapFilter.values();
		for(int i = 0; i < filters.length; i++) {
			MapFilter f = filters[i];
			var btn = UiBuilder.button(f.label)
					.style("flatTogglet")
					.checked(filter == f)
					.clicked("L:" + f.ordinal() + ":0")
					.height(36f)
					.growX()
					.uniformX();
			if(i < filters.length - 1) btn.padRight(4f);
			tabs.add(btn);
		}
		root.add(tabs).row();

		// Search bar
		TableBuilder searchRow = UiBuilder.table().growX().padBottom(8f);
		searchRow.add(UiBuilder.field(safeStr(query))
				.id("searchQuery")
				.hint("Поиск: название, автор, #id...")
				.maxLength(64)
				.enter("S:" + fOrd)
				.growX()
				.height(38f));
		searchRow.add(UiBuilder.button("Поиск")
				.style("flatt")
				.clicked("S:" + fOrd)
				.width(84f)
				.height(38f)
				.padLeft(6f));
		if(!query.isEmpty()) {
			searchRow.add(UiBuilder.button("X")
					.style("flatt")
					.clicked("C:" + fOrd)
					.width(40f)
					.height(38f)
					.padLeft(4f));
		}
		root.add(searchRow).row();

		// Gold divider
		root.add(divider(Pal.accent, 3f).padBottom(8f)).row();

		// Single-column compact card list
		var pane = UiBuilder.pane().style("noBarPane").grow();
		TableBuilder list = UiBuilder.table().growX().align("top");

		if(pageItems.isEmpty()) {
			list.add(UiBuilder.label("[lightgray]Подходящих карт не найдено").pad(24f));
		} else {
			for(int i = 0; i < pageItems.size; i++) {
				TableBuilder card = buildMapCard(pageItems.get(i), i, fOrd, clampedPage);
				if(i < pageItems.size - 1) card.padBottom(8f);
				list.add(card).row();
			}
		}
		pane.add(list);
		root.add(pane).row();

		if(statusMessage != null && !statusMessage.isEmpty()) {
			root.add(UiBuilder.label(statusMessage).wrap().labelAlign("center").growX().padTop(6f)).row();
		}

		// Gray divider + compact pagination footer
		root.add(divider(Color.valueOf("454545"), 2f).padTop(8f).padBottom(8f)).row();

		TableBuilder footer = UiBuilder.table().growX();
		footer.add(UiBuilder.button("<<").style("flatt").clicked("L:" + fOrd + ":0").disabled(clampedPage == 0).width(42f).height(38f).padRight(3f));
		footer.add(UiBuilder.button("<").style("flatt").clicked("L:" + fOrd + ":" + Math.max(0, clampedPage - 1)).disabled(clampedPage == 0).width(42f).height(38f));
		footer.add(UiBuilder.label("[accent]" + (clampedPage + 1) + "[] / " + totalPages + " [gray](" + totalCount + ")")
				.labelAlign("center").growX().padLeft(4f).padRight(4f));
		footer.add(UiBuilder.button(">").style("flatt").clicked("L:" + fOrd + ":" + Math.min(totalPages - 1, clampedPage + 1)).disabled(clampedPage >= totalPages - 1).width(42f).height(38f).padRight(3f));
		footer.add(UiBuilder.button(">>").style("flatt").clicked("L:" + fOrd + ":" + (totalPages - 1)).disabled(clampedPage >= totalPages - 1).width(42f).height(38f));
		footer.add(UiBuilder.button("Закрыть").style("flatt").clicked("close").width(90f).height(38f).padLeft(6f));
		root.add(footer);

		TableBuilder wrapper = UiBuilder.table().grow();
		wrapper.add(root);
		return wrapper;
	}

	private static TableBuilder buildMapCard(MapSlot slot, int previewSlotIndex, int filterOrd, int page) {
		Map map = slot.map();
		String name = safeStr(map != null ? map.name() : slot.name());
		String author = safeStr(map != null ? map.author() : "");
		String typeStr = slot.custom ? "Кастомная" : "Дефолтная";
		String dims = map != null ? (map.width + "x" + map.height) : "?x?";
		int highScore = map != null ? map.getHighScore() : 0;

		TableBuilder card = UiBuilder.table().background("pane").margin(10f).growX();

		TableBuilder top = UiBuilder.table().growX();
		top.add(UiBuilder.image("net-" + texturePrefix + previewSlotIndex)
				.placeholder("nomap")
				.scaling(Scaling.fit)
				.size(80f)
				.padRight(10f));

		TableBuilder meta = UiBuilder.table().growX().align("topLeft");
		meta.add(UiBuilder.label(name + " [stat]#" + (slot.id + 1)).wrap().labelAlign("left").growX()).row();
		meta.add(UiBuilder.label("[lightgray]" + typeStr + " [gray]• [white]" + dims).labelAlign("left").growX().padTop(2f)).row();
		String authorPart = author.isEmpty() ? "" : ("[gray]Автор: [lightgray]" + author + " [gray]• ");
		meta.add(UiBuilder.label(authorPart + "[gray]Рекорд: [white]" + highScore).wrap().labelAlign("left").growX().padTop(2f)).row();

		if(slot == MapsManager.current) {
			meta.add(UiBuilder.label("[green]" + Iconc.play + " Текущая карта").labelAlign("left").growX().padTop(2f)).row();
		} else if(slot == MapsManager.nextMapOverride) {
			meta.add(UiBuilder.label("[accent]" + Iconc.right + " Следующая карта").labelAlign("left").growX().padTop(2f)).row();
		} else if(!slot.enabled) {
			meta.add(UiBuilder.label("[scarlet]Отключена").labelAlign("left").growX().padTop(2f)).row();
		}

		top.add(meta);
		card.add(top).row();

		TableBuilder actions = UiBuilder.table().growX().padTop(8f);
		actions.add(UiBuilder.button(Iconc.infoCircle + " Подробнее").style("flatt").clicked("I:" + slot.id + ":" + filterOrd + ":" + page).height(34f).growX().uniformX().padRight(6f));
		actions.add(UiBuilder.button("[stat]" + Iconc.volumeUp + " Голосовать").style("flatt").clicked("V:" + slot.id + ":" + filterOrd + ":" + page).height(34f).growX().uniformX());
		card.add(actions);

		return card;
	}

	private static TableBuilder buildDetailContent(
			Player player,
			@Nullable MapSlot slot,
			@Nullable Map map,
			int returnFilterOrd,
			int returnPage,
			boolean openedFromList,
			@Nullable String statusMessage) {
		if(map == null) map = Vars.state.map;

		sendDetailTexture(player, map, slot != null ? slot.id : -1);

		String mapName = map != null && !safeStr(map.name()).isEmpty() ? safeStr(map.name()) : "Неизвестно";
		String author = map != null && !safeStr(map.author()).isEmpty() ? safeStr(map.author()) : "Неизвестен";
		String dims = map != null ? (map.width + " x " + map.height) : "?";
		int highScore = map != null ? map.getHighScore() : 0;
		String desc = map != null && !safeStr(map.description()).isEmpty()
				? safeStr(map.description())
				: "[gray]нет";
		boolean isCurrentWorld = map != null && map == Vars.state.map;

		TableBuilder card = UiBuilder.table().background("button").margin(14f);

		// Title & Subtitle
		String idBadge = slot != null ? (" [gray]#" + (slot.id + 1)) : "";
		card.add(UiBuilder.label("[stat]" + mapName + idBadge).wrap().labelAlign("left").growX()).row();

		// Gold divider
		card.add(divider(Pal.accent, 3f).padTop(8f).padBottom(10f)).row();

		// Preview + Metadata row
		TableBuilder topRow = UiBuilder.table().growX().padBottom(8f);
		topRow.add(UiBuilder.image("net-" + textureDetail)
				.placeholder("nomap")
				.scaling(Scaling.fit)
				.size(120f)
				.padRight(12f));

		TableBuilder infoCol = UiBuilder.table().growX().align("topLeft");
		infoCol.add(UiBuilder.label("[lightgray]Размер: [white]" + dims).labelAlign("left").growX()).row();
		infoCol.add(UiBuilder.label("[lightgray]Рекорд волны: [white]" + highScore).labelAlign("left").growX().padTop(3f)).row();
		if(isCurrentWorld) {
			infoCol.add(UiBuilder.label("[lightgray]Текущая волна: [white]" + Vars.state.wave).labelAlign("left").growX().padTop(3f)).row();
		}
		if(Roles.has(player, Permissions.manageMaps) && map != null && map.file != null) {
			infoCol.add(UiBuilder.label("[lightgray]Файл: [white]" + safeStr(map.file.name())).wrap().labelAlign("left").growX().padTop(3f)).row();
		}
		infoCol.add(UiBuilder.label("[lightgray]Описание: [white]" + desc).wrap().labelAlign("left").growX().padTop(4f)).row();

		topRow.add(infoCol);
		card.add(topRow).row();
		card.add(UiBuilder.label("[lightgray]Автор(ы): []" + author).wrap().labelAlign("left").growX().padTop(2f)).row();

		// Resources section for current map
		if(isCurrentWorld) {
			WorldResources res = collectWorldResources();
			if(res.totalOres > 0 || hasAnyLiquid(res)) {
				card.add(divider(Color.valueOf("454545"), 2f).padTop(10f).padBottom(10f)).row();
				TableBuilder resTable = UiBuilder.table().growX();

				TableBuilder oresCol = UiBuilder.table().align("topLeft").growX().padRight(10f);
				oresCol.add(UiBuilder.label("[stat]Руды").labelAlign("left").growX().padBottom(4f)).row();
				for(int i = 0; i < itemsDrops.length; i++) {
					int count = res.ores[i];
					String line;
					if(count > 0 && res.totalOres > 0) {
						float cv = Math.min(1f / 3f, ((float) count) * res.oreTypes / res.totalOres / 3f);
						int percent = (int) Math.ceil(count * 100d / res.totalOres);
						Color c = Color.HSVtoRGB(cv * 360f, 80, 100);
						line = oreBlocksEmoji[i] + " [#" + c + "]" + count + " (" + percent + "%)";
					} else {
						line = oreBlocksEmoji[i] + " [gray]-";
					}
					oresCol.add(UiBuilder.label(line).labelAlign("left").growX()).row();
				}

				TableBuilder liqCol = UiBuilder.table().align("topLeft").growX();
				liqCol.add(UiBuilder.label("[stat]Жидкости").labelAlign("left").growX().padBottom(4f)).row();
				boolean foundLiq = false;
				for(int i = 0; i < liquidDrops.length; i++) {
					if(res.liquids[i] > 0) {
						liqCol.add(UiBuilder.label(liquidsEmoji[i] + " [white]" + res.liquids[i]).labelAlign("left").growX()).row();
						foundLiq = true;
					}
				}
				if(!foundLiq) {
					liqCol.add(UiBuilder.label("[gray]нет").labelAlign("left").growX()).row();
				}

				resTable.add(oresCol);
				resTable.add(liqCol);
				card.add(resTable).row();
			}
		}

		// Action buttons
		card.add(divider(Color.valueOf("454545"), 2f).padTop(10f).padBottom(10f)).row();

		if(slot != null) {
			TableBuilder voteRow = UiBuilder.table().growX();
			String voteText = isCurrentWorld
					? "[stat]/skipmap"
					: "[stat]" + Iconc.volumeUp + " Голосовать[] за эту";
			
			voteRow.add(UiBuilder.button(voteText).style("flatt").clicked("VD:" + slot.id + ":" + returnFilterOrd + ":" + returnPage).height(40f).growX());

			if(canForceChange(player)) {
				voteRow.add(UiBuilder.button("[red]" + Iconc.admin).style("flatt").clicked("F:" + slot.id).width(40f).height(40f).padTop(6f));
			}
			card.add(voteRow).row();
		} else {
			card.add(UiBuilder.button("[stat]/skipmap").style("flatt").clicked("VDS").height(40f).growX()).row();
		}

		if(statusMessage != null && !statusMessage.isEmpty()) {
			card.add(UiBuilder.label(statusMessage).wrap().labelAlign("center").growX().padTop(6f)).row();
		}

		card.add(divider(Color.valueOf("454545"), 2f).padTop(10f).padBottom(10f)).row();

		if(openedFromList) {
			card.add(UiBuilder.button(Iconc.left + " Назад к списку карт").style("flatt").clicked("B:" + returnFilterOrd + ":" + returnPage).height(38f).growX()).row();
		} else {
			TableBuilder nav = UiBuilder.table().growX();
			nav.add(UiBuilder.button(Iconc.map + " Список карт").style("flatt").clicked("OL").height(38f).growX().uniformX());
			nav.add(UiBuilder.button(Iconc.cancel + " Закрыть").style("flatt").clicked("close").height(38f).growX().uniformX());
			card.add(nav);
		}

		if(openedFromList) {
			TableBuilder wrapper = UiBuilder.table().grow();
			var pane = UiBuilder.pane().style("noBarPane").growY().maxWidth(560f).growX();
			pane.add(card.growX());
			wrapper.add(pane);
			return wrapper;
		}
		return card.maxWidth(520f).growX();
	}

	private static UiBuilder.ImageBuilder divider(Color color, float height) {
		return UiBuilder.image("whiteui").color(color).height(height).growX();
	}

	private static Seq<MapSlot> collectFilteredMaps(Player player, MapFilter filter, String query) {
		Seq<MapSlot> source = filter == MapFilter.playlist ? MapsManager.bungle : MapsManager.maps;
		boolean canManage = Roles.has(player, Permissions.manageMaps);
		String q = safeStr(query).trim().toLowerCase();
		int searchId = -1;
		if(q.startsWith("#") && Strings.canParseInt(q.substring(1))) {
			searchId = Strings.parseInt(q.substring(1)) - 1;
		} else if(!q.isEmpty() && Strings.canParseInt(q)) {
			searchId = Strings.parseInt(q) - 1;
		}

		Seq<MapSlot> result = new Seq<>();
		for(int i = 0; i < source.size; i++) {
			MapSlot slot = source.get(i);
			if(slot == null || (!slot.enabled && !canManage)) continue;
			Map map = slot.map();
			if(map == null) continue;
			if(filter == MapFilter.custom && !slot.custom) continue;
			if(filter == MapFilter.defaults && slot.custom) continue;

			if(!q.isEmpty()) {
				boolean idMatch = searchId >= 0 && slot.id == searchId;
				String plainName = Strings.stripColors(safeStr(map.name())).toLowerCase();
				String plainAuthor = Strings.stripColors(safeStr(map.author())).toLowerCase();
				if(!idMatch && !plainName.contains(q) && !plainAuthor.contains(q)) continue;
			}
			result.add(slot);
		}
		return result;
	}

	private static @Nullable MapSlot findSlotById(int id) {
		if(id < 0) return null;
		return MapsManager.maps.find(m -> m.id == id);
	}

	private static boolean canForceChange(Player player) {
		return Roles.has(player, Permissions.forceSkipmap) || Roles.has(player, Permissions.manageMaps);
	}

	private static void sendListTextures(Player player, Seq<MapSlot> pageItems) {
		if(player.con == null) return;
		ObjectSet<String> tracked = playerTextures.get(player.uuid(), ObjectSet::new);
		for(int i = 0; i < pageItems.size; i++) {
			byte[] png = MapPreviews.getPreviewPng(pageItems.get(i));
			if(png != null) {
				String texName = texturePrefix + i;
				Vars.netServer.sendTexture(player.con, texName, png);
				tracked.add(texName);
			}
		}
	}

	private static void sendDetailTexture(Player player, @Nullable Map map, int slotId) {
		if(player.con == null) return;
		byte[] png = MapPreviews.getPreviewPng(map, slotId);
		if(png != null) {
			Vars.netServer.sendTexture(player.con, textureDetail, png);
			playerTextures.get(player.uuid(), ObjectSet::new).add(textureDetail);
		}
	}

	private static void removeAllTextures(Player player) {
		ObjectSet<String> tracked = playerTextures.remove(player.uuid());
		if(player.con == null || tracked == null || tracked.isEmpty()) return;
		for(String tex : tracked) {
			Vars.netServer.removeTexture(player.con, tex);
		}
	}

	private static String safeStr(@Nullable String s) {
		return s == null ? "" : s;
	}

	public static WorldResources collectWorldResources() {
		int[] counter = new int[itemsDrops.length];
		int[] lcounter = new int[liquidDrops.length];
		int summaryCounter = 0;
		int typesCounter = 0;
		for(int x = 0; x < Vars.world.width(); x++) {
			for(int y = 0; y < Vars.world.height(); y++) {
				if(Vars.world.tile(x, y).block() != Blocks.air) continue;
				Item floor = Vars.world.tile(x, y).floor().itemDrop;
				Item overlay = Vars.world.tile(x, y).overlay().itemDrop;
				Liquid lfloor = Vars.world.tile(x, y).floor().liquidDrop;
				Liquid loverlay = Vars.world.tile(x, y).overlay().liquidDrop;
				for(int i = 0; i < counter.length; i++) {
					if(itemsDrops[i] == overlay || itemsDrops[i] == floor) {
						if(counter[i] == 0) typesCounter++;
						counter[i]++;
						summaryCounter++;
					}
				}
				for(int i = 0; i < lcounter.length; i++) {
					if(liquidDrops[i] == loverlay || liquidDrops[i] == lfloor) {
						lcounter[i]++;
					}
				}
			}
		}
		return new WorldResources(counter, lcounter, summaryCounter, typesCounter);
	}

	private static boolean hasAnyLiquid(WorldResources res) {
		for(int count : res.liquids) {
			if(count > 0) return true;
		}
		return false;
	}
}
