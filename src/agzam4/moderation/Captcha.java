package agzam4.moderation;

import java.util.concurrent.atomic.AtomicLong;

import agzam4.managers.Players;
import agzam4.managers.Players.DisabledReason;
import agzam4gen.config.CaptchaConfig;
import arc.Events;
import arc.struct.ObjectMap;
import arc.util.Strings;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.EventType.PlayerLeave;
import mindustry.gen.Call;
import mindustry.gen.Iconc;
import mindustry.gen.Player;
import mindustry.ui.Menus;
import mindustry.ui.builder.MenuBuilder;

/**
 * Captcha verification module for bot-listed IPs using Mindustry UI DSL and texture streaming.
 */
public class Captcha {

	public static final String textureName = "captcha";
	public static final String regionName = "net-" + textureName;

	private static final ObjectMap<String, CaptchaSession> sessions = new ObjectMap<>();
	private static final AtomicLong tokenSeq = new AtomicLong(1);
	private static int menuId = -1;

	private static class CaptchaSession {
		String code;
		int attemptsLeft;
		long lastAttemptMs;
		long token;
		boolean dialogOpen;
	}

	public static void init() {
		if(menuId != -1) return;
		menuId = Menus.registerMenuBuilder((player, result) -> {
			if(player == null) return;
			CaptchaSession session = sessions.get(player.uuid());
			if(session == null || result.token != session.token) return;

			if(result.wasCancelled()) {
				session.dialogOpen = false;
				player.sendMessage("[lightgray]Капча закрыта, напишите любое сообщение в чат, чтобы открыть");
				return;
			}
			if(result.is("refresh")) {
				refreshCaptcha(player, session);
				return;
			}
			if(result.is("submit")) {
				String answer = result.getString("answer", "");
				verify(player, session, answer);
			}
		});

		Events.on(PlayerLeave.class, e -> onLeave(e.player));
	}

	/** @return true if the player meets the criteria for captcha verification (low playtime or low join count). */
	public static boolean shouldRequireCaptcha(int playtimeMinutes, int joinTimes) {
		return playtimeMinutes < CaptchaConfig.minPlaytimeMinutes || joinTimes < CaptchaConfig.minJoinTimes;
	}

	/**
	 * Starts captcha verification for a player whose IP matched {@code Bans.isBot},
	 * if their playtime or join count is below the configured thresholds.
	 * Falls back to unconditional disable+mute when {@link CaptchaConfig#enabled} is false.
	 */
	public static void onBotJoin(Player player) {
		if(player == null) return;

		if(!CaptchaConfig.enabled) {
			Players.disable(player, DisabledReason.bot);
			Players.mute(player);
			String text = "[scarlet] " + Iconc.warning + " Вы ограничены из-за подозрительной активности " + Iconc.warning
					+ "\n[]Обратитесь в [gold]/discord[]\nИли сообщите в админ чат [gold]/a[] (если админы на сервере)";
			Call.setHudText(player.con, text);
			Call.announce(player.con, text);
			Call.sendMessage(player.con, text, null, null);
			return;
		}

		int playtime = Players.gamePlaytime(player);
		int joinTimes = player.getInfo() != null ? player.getInfo().timesJoined : 0;
		if(!shouldRequireCaptcha(playtime, joinTimes)) return;

		Players.disable(player, DisabledReason.bot);
		Players.mute(player);

		CaptchaSession session = new CaptchaSession();
		session.attemptsLeft = CaptchaConfig.maxAttempts;
		session.token = tokenSeq.getAndIncrement();
		sessions.put(player.uuid(), session);

		var generated = CaptchaGenerator.generate();
		session.code = generated.code();
		if(player.con != null) Vars.netServer.sendTexture(player.con, textureName, generated.pngBytes());

		updateHud(player, session);
		player.sendMessage("[scarlet]" + Iconc.warning + " Вы ограничены из-за подозрительной активности.[] Пройдите проверку в окне капчи.");
		showDialog(player, session);
	}

	public static void onLeave(Player player) {
		if(player == null) return;
		sessions.remove(player.uuid());
		if(Players.disabledReason(player) == DisabledReason.bot) {
			Players.enable(player);
			Players.unmute(player);
		}
	}

	public static boolean isPending(Player player) {
		return player != null 
				&& Players.disabledReason(player) == DisabledReason.bot 
				&& sessions.containsKey(player.uuid());
	}

	/**
	 * Intercepts chat messages from players with an active captcha:
	 * blocks the message and reopens the captcha dialog if it was closed.
	 * @return true if the message was consumed
	 */
	public static boolean handleChat(Player player, String text) {
		if(!isPending(player) || text == null) return false;
		if(text.startsWith("/")) return false;
		CaptchaSession session = sessions.get(player.uuid());
		if(session != null && !session.dialogOpen) showDialog(player, session);
		return true;
	}

	/** Builds the UI DSL string for the captcha dialog. */
	public static String buildDialogDsl(int width, int height, String statusText) {
		return Strings.format("""
				table {
				    defaults { pad: 6 }
				    row
				    image { region: "@" scaling: fit width: @ height: @ }
				    row
				    table {
				        id: "status"
				        growX: true
				        label: "@"
				    }
				    row
				    field { id: "answer" hint: "Введите код..." maxLength: 16 enter: "submit" growX: true }
				    row
				    table {
				        growX: true
				        defaults { pad: 4 growX: true uniformX: true height: 44 }
				        button { text: "Проверить" clicked: "submit" }
				        button { text: "Обновить" clicked: "refresh" }
				    }
				}
				""", regionName, width, height, escapeDsl(statusText));
	}

	private static String buildStatusDsl(String statusText) {
		return Strings.format("label: \"@\"", escapeDsl(statusText));
	}

	private static void showDialog(Player player, CaptchaSession session) {
		if(player.con == null || menuId < 0 || session.dialogOpen) return;
		session.dialogOpen = true;
		String status = "Введите код с картинки. Осталось попыток: [stat]" + session.attemptsLeft;
		MenuBuilder.of(buildDialogDsl(CaptchaConfig.imageWidth, CaptchaConfig.imageHeight, status))
				.id(menuId)
				.token(session.token)
				.title("Капча")
				.hideOnClick(false)
				.fillScreen(false)
				.show(player);
	}

	private static void refreshCaptcha(Player player, CaptchaSession session) {
		long cooldownMs = CaptchaConfig.attemptCooldownSeconds * 1000L;
		long elapsed = Time.timeSinceMillis(session.lastAttemptMs);
		if(cooldownMs > 0 && elapsed < cooldownMs) {
			long waitSec = Math.max(1L, (cooldownMs - elapsed + 999L) / 1000L);
			updateDialogStatus(player, "[scarlet]Подождите " + waitSec + " сек. перед обновлением.");
			return;
		}
		session.lastAttemptMs = Time.millis();
		var generated = CaptchaGenerator.generate();
		session.code = generated.code();
		if(player.con != null) Vars.netServer.sendTexture(player.con, textureName, generated.pngBytes());
		updateDialogStatus(player, "[lightgray]Код обновлён. Осталось попыток: " + session.attemptsLeft);
	}

	private static void verify(Player player, CaptchaSession session, String rawInput) {
		long cooldownMs = CaptchaConfig.attemptCooldownSeconds * 1000L;
		long elapsed = Time.timeSinceMillis(session.lastAttemptMs);
		if(cooldownMs > 0 && elapsed < cooldownMs) {
			long waitSec = Math.max(1L, (cooldownMs - elapsed + 999L) / 1000L);
			updateDialogStatus(player, "[scarlet]Слишком часто! Подождите " + waitSec + " сек.");
			return;
		}
		session.lastAttemptMs = Time.millis();

		String input = rawInput == null ? "" : rawInput.trim();
		boolean matched = CaptchaConfig.caseSensitive
				? input.equals(session.code)
				: input.equalsIgnoreCase(session.code);

		if(matched) {
			session.dialogOpen = false;
			sessions.remove(player.uuid());
			Players.enable(player);
			Players.unmute(player);
			Players.resetSessionStart(player);
			if(player.con != null) {
				if(menuId >= 0) Call.hideMenuBuilder(player.con, menuId);
				Call.hideHudText(player.con);
				Vars.netServer.removeTexture(player.con, textureName);
			}
			player.sendMessage("[green]Проверка пройдена, вы можете играть и писать в чат");
			return;
		}

		session.attemptsLeft--;
		if(session.attemptsLeft <= 0) {
			session.dialogOpen = false;
			sessions.remove(player.uuid());
			Players.enable(player);
			Players.unmute(player);
			if(player.con != null) {
				if(menuId >= 0) Call.hideMenuBuilder(player.con, menuId);
				Call.hideHudText(player.con);
				Vars.netServer.removeTexture(player.con, textureName);
			}
			long banMs = Math.max(0L, CaptchaConfig.kickBanMinutes * 60_000L);
			player.kick("[scarlet]Вы не прошли проверку (капча)", banMs);
			return;
		}

		var generated = CaptchaGenerator.generate();
		session.code = generated.code();
		if(player.con != null) Vars.netServer.sendTexture(player.con, textureName, generated.pngBytes());
		updateHud(player, session);
		updateDialogStatus(player, "[scarlet]Неверный код![] Осталось попыток: [accent]" + session.attemptsLeft);
	}

	private static void updateDialogStatus(Player player, String message) {
		if(player.con != null && menuId >= 0) MenuBuilder.of(buildStatusDsl(message)).id(menuId).update(player, "status");
	}

	private static void updateHud(Player player, CaptchaSession session) {
		if(player.con == null) return;
		Call.setHudText(player.con, Strings.format(
				"[scarlet]@ Требуется капча @[]\nПройдите проверку в окне (попыток: [accent]@[])\n[lightgray]Напишите в чат, чтобы открыть окно снова",
				Iconc.warning, Iconc.warning, session.attemptsLeft
		));
	}

	private static String escapeDsl(String s) {
		if(s == null) return "";
		return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
	}
}
