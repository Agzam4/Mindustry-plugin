package agzam4.antigrif;

import static agzam4.Emoji.emojiAlert;

import agzam4.Game;
import arc.Events;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.BlockBuildBeginEvent;
import mindustry.game.EventType.DepositEvent;
import mindustry.gen.Call;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.world.Block;
import mindustry.world.Tile;

public class AntigriefReactor {

	public static void init() {
        Events.on(BlockBuildBeginEvent.class, event -> {
        	Unit builder = event.unit;
    		if(builder == null) return;
        	BuildPlan buildPlan = builder.buildPlan();
    		if(buildPlan == null) return;
            if(!event.breaking && builder.buildPlan().block == Blocks.thoriumReactor && builder.isPlayer()) {
                Player player = builder.getPlayer();
                
                String position = mapPosition(event.tile);
                
//                for (CoreBuild core : team.cores()) {
//                	int hypot = (int) Math.ceil(Math.hypot(thoriumReactorX - core.getX(), thoriumReactorY - core.getY())/10);
//                	if(hypot <= 20) {
//                		Call.sendMessage("[scarlet]" + emojiAlert + " Внимание " + emojiAlert + " []Игрок [" + GameWork.colorToHex(player.color()) + "]" + player.name + " []строит реактор рядом с ядром (" + hypot + " блоках от ядра)");
//                		return;
//                	}
//                }
        		Call.sendMessage("[gold]" + emojiAlert + " Внимание " + emojiAlert + " []Игрок [" + Game.colorToHex(player.color()) + "]" + player.name + " []строит реактор (" + position + ")");
            }
        });
        
//        Events.on(DepositEvent.class, event -> {
//            if(event.player == null || event.tile == null) return;
//
//            if(event.item == Items.blastCompound) {
//                Block block = event.tile.block;
//                
//                if(block == Blocks.combustionGenerator || block == Blocks.steamGenerator || block == Blocks.differentialGenerator) {
//                    
//                    Player player = event.player;
//                    String position = mapPosition(event.tile.tile);
//                    
//                    Call.sendMessage("[gold]" + emojiAlert + " Внимание " + emojiAlert + " []Игрок [" + Game.colorToHex(player.color()) + "]" + player.name + " []положил взрывчатую смесь в генератор (" + position + ")");
//                }
//            }
//        });
	}
	
	private static String mapPosition(Tile tile) {
		if(tile == null) return "";
	    int bx = (tile.x * 3 / Vars.world.width()) - 1;
	    int by = (tile.y * 3 / Vars.world.height()) - 1;

	    if (bx == 0 && by == 0) return "центр карты";

	    String position = "";
	    if (by == 0) {
	        position = "по центру";
	        if (bx == -1) position += " слева";
	        if (bx == 1) position += " справа";
	    } else if (bx == 0) {
	        if (by == 1) position = "вверху";
	        if (by == -1) position = "внизу";
	        position += " в центре";
	    } else {
	        if (bx == -1) position = "левый";
	        if (bx == 1) position = "правый";
	        if (by == 1) position += " верхний";
	        if (by == -1) position += " нижний";
	        position += " угол карты";
	    }
	    return position;
	}
	
}
