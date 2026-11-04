package agzam4.database;

import java.lang.reflect.ParameterizedType;
import java.sql.ResultSet;
import java.sql.SQLException;
import agzam4.database.DBFields.DEFAULT;
import agzam4.database.DBFields.FIELD;
import agzam4.database.DBFields.PRIMARY_KEY;
import agzam4.database.DBFields.UNIQUE;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Strings;

public class SQL {

	public static final ObjectMap<Class<?>, String> typesByClass = ObjectMap.of(
			String.class, "TEXT", 
			Integer.class, "INTEGER", int.class, "INTEGER",
			Long.class, "INTEGER", long.class, "INTEGER",
			Short.class, "INTEGER", short.class, "INTEGER",
			Byte.class, "INTEGER", byte.class, "INTEGER",
			Boolean.class, "INTEGER", boolean.class, "INTEGER",
			Double.class, "REAL", double.class, "REAL",
			Float.class, "REAL", float.class, "REAL"
	);
	
	public static class TableColumnInfo {

		public String name;
		public String type;
		public boolean isNullable; 
		public @Nullable String def;
		public boolean isPrimaryKey;
		public boolean isUnique;

		public TableColumnInfo(String name, String type, boolean isNullable, String def, boolean isPrimaryKey, boolean isUnique) {
			this.name = name;
			this.type = type;
			this.isNullable = isNullable;
			this.def = def;
			this.isPrimaryKey = isPrimaryKey;
			this.isUnique = isUnique;
		}
		
		public TableColumnInfo(ResultSet result, ObjectSet<String> uniqueColumns) throws SQLException {
			name = Strings.kebabToCamel(result.getString("name").replace('_', '-'));
			type = result.getString("type");
			isNullable = result.getInt("notnull") == 0;
			def = result.getString("dflt_value");
			if(def != null && def.startsWith("'") && def.endsWith("'")) def = def.substring(1, def.length() - 1);
			
			isPrimaryKey = result.getInt("pk") == 1;
			isUnique = uniqueColumns.contains(name) && !isPrimaryKey;
			  
//			Log.info("[DEBUG] === @ ===", name);
//			Log.info("[DEBUG] def: @", def);
//			Log.info("[DEBUG] notnull: @", result.getInt("notnull"));
		}

		// TODO: do not use for SQL building
		@Override
		public String toString() {
			StringBuilder sb = new StringBuilder();
			sb.append(name).append(' ').append(type);
			if(isPrimaryKey) sb.append(" PRIMARY KEY");
			if(isUnique) sb.append(" UNIQUE");
			if(!isNullable) sb.append(" NOT NULL");
			if(def != null) {
				if(type.equalsIgnoreCase("TEXT")) sb.append(" DEFAULT \'").append(def).append("\'");
				else sb.append(" DEFAULT ").append(def);
			}
			return sb.toString();
		}
		
		public boolean eql(TableColumnInfo i) {
			if(isNullable != i.isNullable) return false;
			if(isPrimaryKey != i.isPrimaryKey) return false;
			if(isUnique != i.isUnique) return false;
			if((def == null) != (i.def == null)) return false;
			if(!name.equals(i.name)) return false;
			if(!type.equals(i.type)) return false;
			if(def != null && i.def != null) return def.equals(i.def);
			return true;
		}
		
		public boolean isArray() {
			return type.charAt(type.length()-1) == ']';
		}
	}


	public static Seq<TableColumnInfo> createTableInfo(Class<?> type) {
		Seq<TableColumnInfo> infos = new Seq<>();
		for (var f : type.getDeclaredFields()) {
			@Nullable FIELD field = f.getDeclaredAnnotation(FIELD.class);
			boolean isArray = false;//f.getType().isArray() || f.getType() == Seq.class;
			Class<?> elementType = f.getType();
			if(f.getType().isArray()) {
				elementType = f.getType().getComponentType();
				isArray = true;
			}
			if(f.getType() == Seq.class && f.getGenericType() instanceof ParameterizedType) {
				elementType = (Class<?>) ((ParameterizedType) f.getGenericType()).getActualTypeArguments()[0];
				isArray = true;
			}
			
			String filedType = f.getType() == byte[].class ? "BLOB" : isArray ? (SQL.typesByClass.get(elementType) + "[]") : SQL.typesByClass.get(f.getType());
			if(filedType == null) Log.warn("SQL Filed \"@\" type is unknow: @", f.getName(), f.getType());
			if(field == null || filedType == null) continue;
			@Nullable PRIMARY_KEY primaryKey = f.getAnnotation(PRIMARY_KEY.class);
			@Nullable DEFAULT def = f.getAnnotation(DEFAULT.class);
			@Nullable UNIQUE unique = f.getAnnotation(UNIQUE.class);
			infos.add(new TableColumnInfo(formatName(f.getName()), filedType, true, def == null ? null : def.value(), primaryKey != null, unique != null));
		}
		return infos;
	}
	
	
	public static String formatName(String name) {
		return name;// Strings.camelToKebab(name).replace('-', '_');
	}
	
	public static class Entity {
		
		
		
		
	}
}
