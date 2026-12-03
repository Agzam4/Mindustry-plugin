package agzam4.votes;

import agzam4.Game;
import agzam4.commands.Permissions;
import agzam4.managers.Players;
import agzam4.maps.MapSlot;
import agzam4.maps.MapsManager;
import agzam4.roles.Roles;
import agzam4gen.config.MapsConfig;
import arc.Events;
import arc.math.Mathf;
import arc.util.Nullable;
import arc.util.Strings;
import mindustry.game.Team;
import mindustry.game.EventType.GameOverEvent;
import mindustry.gen.Call;
import mindustry.gen.Player;

public class SkipmapVoteSession extends VoteSession {

	public static @Nullable SkipmapVoteSession current = null;
	
	public static float voteDuration = 3 * 60;

	public final @Nullable MapSlot targetMap;
	
	{{
		percent = .45f;
	}}
	
	public SkipmapVoteSession() {
		this(null);
	}

	public SkipmapVoteSession(@Nullable MapSlot targetMap) {
		super(voteDuration);
		this.targetMap = targetMap;
		current = this;
	}

	/**
	 * Validates whether {@code player} can start a skipmap vote and starts one if allowed.
	 * @return {@code null} on success, or a localized error message if the vote could not be started.
	 */
	public static @Nullable String tryStart(Player player, @Nullable MapSlot targetMap) {
		if(current != null) return "[red]Голосование уже идет: [gold]/smvote <y/n>";
		if(Players.disabled(player)) return "[red]Вам запрещено голосовать";
		if(player.team() == Team.derelict) return "[red]Вы не можете использовать эту команду";

		boolean permission = Roles.has(player, Permissions.forceSkipmap);
		if(!permission && Players.mapPlaytime(player) < MapsConfig.skipmapRequiredMapPlaytime) {
			return "[red]Вам запрещено голосовать";
		}
		if(!permission && Players.gamePlaytime(player) < MapsConfig.skipmapRequiredTotalPlaytime) {
			return "[red]Вам запрещено голосовать";
		}

		SkipmapVoteSession session = new SkipmapVoteSession(targetMap);
		session.vote(player, 1);
		return null;
	}

	@Override
	public void onFail() {
		Call.sendMessage("[lightgray]Голосование закончилось. Недостаточно голосов, чтобы пропустить карту");
	}

	@Override
	public void onPass() {
		if(targetMap != null) {
			MapsManager.nextMap(targetMap);
			Call.sendMessage(Strings.format("[gold]Голосование закончилось. Карта сменяется на [accent]@[]!", targetMap.name()));
		} else {
			Call.sendMessage("[gold]Голосование закончилось. Карта успешно пропущена!");
		}
		Events.fire(new GameOverEvent(Team.derelict));
	}

	@Override
	public void onVote(Player player, int d) {
		if(targetMap != null) {
			Call.sendMessage(Strings.format("[@]@[lightgray] проголосовал @[] смену карты на [gold]@[] [accent](@/100)\n[lightgray]Напишите[orange] /smvote <y/n>[], чтобы проголосовать [green]за[]/[red]против",
					Game.colorToHex(player.color), player.name, d >= 0 ? "[green]за" : "[red]против", targetMap.name(), votes*100/votesRequired()));
		} else {
			Call.sendMessage(Strings.format("[@]@[lightgray] проголосовал @[] пропуска карты[accent] (@/100)\n[lightgray]Напишите[orange] /smvote <y/n>[], чтобы проголосовать [green]за[]/[red]против",
					Game.colorToHex(player.color), player.name, d >= 0 ? "[green]за" : "[red]против", votes*100/votesRequired()));
		}
	}
	
	@Override
	public int playerScale(Player player) {
		int minutes = Players.mapPlaytime(player);
		boolean permission = Roles.has(player, Permissions.forceSkipmap);
		if(!permission && Players.mapPlaytime(player) < MapsConfig.skipmapRequiredMapPlaytime) return 0;
		if(!permission && Players.gamePlaytime(player) < MapsConfig.skipmapRequiredTotalPlaytime) return 0;
		if(minutes == 0) return 0;
		return (int) (10*Mathf.log(10, minutes+1));
	}
	
	@Override
	public void cancel() {
		super.cancel();
		current = null;
	}
	
	public static void stop() {
		if(current != null) current.cancel();		
	}

}
