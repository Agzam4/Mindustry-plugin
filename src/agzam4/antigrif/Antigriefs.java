package agzam4.antigrif;


public class Antigriefs {

	
	public static void init() {
//		new RotateAntigief().register();
		ProcessorsAntigrief.init();
		AntigriefReactor.init();
	}
	
	
	public @interface Config {
		
	}
}
