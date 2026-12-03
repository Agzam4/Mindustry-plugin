package agzam4.commands.any;

import agzam4.CommandsManager.ReceiverType;
import agzam4.CommandsManager.CommandSender;
import agzam4.commands.CommandHandler;
import agzam4.votes.SkipmapVoteSession;
import mindustry.gen.Player;

public class SkipmapCommand extends CommandHandler<Object> {

	{
		desc = "Начать голосование за пропуск карты";
	}

	@Override
	public void command(String[] arg, CommandSender sender, Object reciver, ReceiverType type) {
		if(reciver instanceof Player player) {
			String err = SkipmapVoteSession.tryStart(player, null);
			if(err != null) sender.sendMessage(err);
			return;
		}
		if(require(SkipmapVoteSession.current != null, sender, "[red]Голосование уже идет: [gold]/smvote <y/n>")) return;
		new SkipmapVoteSession();
	}


}