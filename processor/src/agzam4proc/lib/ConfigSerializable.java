package agzam4proc.lib;

import arc.util.serialization.Jval;

public interface ConfigSerializable {

	void read(Jval jval);

	Jval write();

}
