package agzam4.commands.any;

import static agzam4.Emoji.liquidsEmoji;
import static agzam4.Emoji.oreBlocksEmoji;

import agzam4.CommandsManager.ReceiverType;
import agzam4.CommandsManager.CommandSender;
import agzam4.commands.CommandHandler;
import agzam4.commands.Permissions;
import agzam4.maps.MapsUi;
import agzam4.maps.MapsUi.WorldResources;
import agzam4.roles.Roles;
import arc.graphics.Color;
import mindustry.Vars;
import mindustry.gen.Player;

public class MapinfoCommand extends CommandHandler<Object> {

	{
		desc = "Показывает статистику ресурсов карты";
	}
	
	@Override
	public void command(String[] args, CommandSender sender, Object receiver, ReceiverType type) {
		if(receiver instanceof Player player) {
			MapsUi.showMapInfo(player);
			return;
		}

		WorldResources res = MapsUi.collectWorldResources();
		int[] counter = res.ores();
		int[] lcounter = res.liquids();
		int summaryCounter = res.totalOres();
		int typesCounter = res.oreTypes();

		StringBuilder worldInfo = new StringBuilder();
		if(summaryCounter == 0) return;
		worldInfo.append("Информация о карте:\n");
		worldInfo.append("[gold]Название: [lightgray]" + Vars.state.map.name() + "\n");
		worldInfo.append("[gold]Автор: [lightgray]" + Vars.state.map.author() + "\n");
		if(receiver instanceof Player player && Roles.has(player, Permissions.manageMaps)) worldInfo.append("[gold]Файл: [lightgray]" + Vars.state.map.file.name() + "\n");
		worldInfo.append("[gold]Рекорд: [lightgray]" + Vars.state.map.getHighScore() + "\n");
		worldInfo.append("[white]Ресурсы:\n");
		for (int i = 0; i < counter.length; i++) {
			float cv = ((float)counter[i])*typesCounter/summaryCounter/3f;
			if(cv > 1/3f) cv = 1/3f;
			int percent = (int) Math.ceil(counter[i]*100d/summaryCounter);
			Color c = Color.HSVtoRGB(cv*360f, 80, 100);
			worldInfo.append(oreBlocksEmoji[i]);
			worldInfo.append('[');
			worldInfo.append('#');
			worldInfo.append(c.toString());
			worldInfo.append("] ");
			if(counter[i] > 0) {
				worldInfo.append(counter[i]);
				worldInfo.append(" (");
				worldInfo.append(percent);
				worldInfo.append("%)");
			} else {
				worldInfo.append("-");
			}
			worldInfo.append("\n[white]");
		}

		worldInfo.append("Жидкости:");
		boolean isLFound = false;
		for (int i = 0; i < lcounter.length; i++) {
			if(lcounter[i] > 0) {
				worldInfo.append("\n[white]");
				worldInfo.append(liquidsEmoji[i]);
				worldInfo.append("[lightgray]: ");
				worldInfo.append(lcounter[i]);
				isLFound = true;
			}
		}
		if(!isLFound) {
			worldInfo.append(" [red]нет");
		}
		sender.sendMessage(worldInfo.toString());
	}

}
