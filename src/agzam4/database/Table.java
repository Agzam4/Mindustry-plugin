package agzam4.database;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.reflect.Field;
import java.sql.ResultSet;

import agzam4.database.DBFields.FIELD;
import agzam4.database.DBFields.PRIMARY_KEY;
import agzam4.database.SQL.TableColumnInfo;
import agzam4.utils.Log;
import agzam4.utils.Seqs;
import arc.func.Cons;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.Strings;

public class Table<T> {

	private Database database;
	private String name;

	private final ObjectMap<String, MethodHandle> getters = new ObjectMap<>();
	private final ObjectMap<String, MethodHandle> setters = new ObjectMap<>();
	private final ObjectMap<String, Class<?>> fieldTypes = new ObjectMap<>();
	
	private String keyName;
	private final Seq<String> filedNames = new Seq<String>();

	private final Seq<String> columns = new Seq<String>();
	private final Seq<String> columnsNoKey;

//	private final ObjectMap<String, TableColumnInfo> columnsInfos = new ObjectMap<>();
	
	private final Class<T> entityType;

	
	public Table(Database database, String name, Class<T> type) {
		this.database = database;
		entityType = type;
		this.name = name;
		Seq<TableColumnInfo> currentInfo = SQL.createTableInfo(type);
		Seq<TableColumnInfo> previousInfo = database.queryTableInfo(name);
//		Log.info("Before: [blue]@[]", previousInfo);
//		Log.info("After:  [blue]@[]", currentInfo);
		
		if(previousInfo != null) {
			// Checking format matching of old table and new
			boolean same = currentInfo.size == previousInfo.size;
			if(same) {
				for (int i = 0; i < currentInfo.size; i++) {
					if(currentInfo.get(i).eql(previousInfo.get(i))) {
						continue;
					}
					same = false;
					Log.info("Table fields not matching: [@]/[@]", currentInfo.get(i), previousInfo.get(i));
					break;
				}
			}

			if(!same) {
				/* 
				 * TODO: use new functions to change table
				 * - ALTER TABLE <TABLENAME> DROP <COLUMNNAME>;
				 * - ALTER TABLE <TABLENAME> ADD COLUMN <COLUM>;
				 */
				Log.info("Migration of [blue]@[] table", name);
				printDiff(previousInfo, currentInfo);

				Seq<TableColumnInfo> toCopy = new Seq<>();
				for (var info : currentInfo) {
					TableColumnInfo c = previousInfo.find(i -> i.name.equals(info.name));
					if(c == null) continue;
					toCopy.add(c);
				}
				String copyList = toCopy.toString(", ", info -> info.name);
				String createSql = Strings.format("CREATE TABLE tmp (@);", currentInfo.toString(",", info -> info.toString()));
				
				// if not same rename table and copy fields
				if (toCopy.isEmpty()) {
					// empty table
				    database.executeTransaction(
				            "DROP TABLE IF EXISTS tmp;",
				            createSql,
				            Strings.format("DROP TABLE IF EXISTS @;", name),
				            Strings.format("ALTER TABLE tmp RENAME TO @;", name)
				        );
				} else {
					try {
						database.executeTransaction(
								"DROP TABLE IF EXISTS tmp;",
								createSql,
								Strings.format("INSERT INTO tmp(@) SELECT @ FROM @;", copyList, copyList, name),
								Strings.format("DROP TABLE @;", name),
								Strings.format("ALTER TABLE tmp RENAME TO @;", name)
						);
					} catch (Exception e) {
						Log.err("DROP TABLE IF EXISTS tmp;");
						Log.err(createSql);
						Log.err(Strings.format("INSERT INTO tmp(@) SELECT @ FROM @;", copyList, copyList, name));
						Log.err(Strings.format("DROP TABLE @;", name));
						Log.err(Strings.format("ALTER TABLE tmp RENAME TO @;", name));
						throw e;
					}
				}
			}
		}
		database.execute(Strings.format("CREATE TABLE IF NOT EXISTS @ (@)", name, currentInfo.toString(",", info -> info.toString())));
		
	    try {
	        Lookup lookup = MethodHandles.lookup();
	        for (Field field : type.getDeclaredFields()) {
	            if (field.isAnnotationPresent(FIELD.class)) {
	                getters.put(field.getName(), lookup.unreflectGetter(field));
	                setters.put(field.getName(), lookup.unreflectSetter(field));
	                fieldTypes.put(field.getName(), field.getType());
	                if (field.isAnnotationPresent(PRIMARY_KEY.class)) {
	                	keyName = field.getName();
	                } else {
	                	filedNames.add(field.getName());
	                }
	                columns.add(field.getName());
//	                boolean isArray = field.getType().isArray() || (field.getType() == Seq.class && field.getGenericType() instanceof ParameterizedType);
//	                isArrayColumn.add(isArray);
	            }
	        }
	    } catch (IllegalAccessException e) {
	        throw new RuntimeException("Failed to analyze fields", e);
	    }
	    columnsNoKey = columns.select(e -> !e.equals(keyName));
	}
	
	public void update(T entity) {
		String sql = Strings.format("UPDATE @ SET @ WHERE @ = ?", name, filedNames.toString(", ", n -> n + " = ?"), keyName);
		Object[] args = new Object[filedNames.size+1];
		for (int i = 0; i < filedNames.size; i++) args[i] = column(filedNames.get(i), entity);
		args[args.length-1] = key(entity);
		database.update(sql, args);
	}

	public void put(T entity) {
		String sql = Strings.format("INSERT OR REPLACE INTO @ (@) VALUES (@)", name, columns.toString(", "), columns.toString(", ", n -> "?"));
		Object[] args = new Object[columns.size];
		for (int i = 0; i < args.length; i++) args[i] = column(columns.get(i), entity);
		database.update(sql, args);
	}

	public void putNoKey(T entity) {
		String sql = Strings.format("INSERT INTO @ (@) VALUES (@)", name, columnsNoKey.toString(", "), columnsNoKey.toString(", ", n -> "?"));
		Object[] args = new Object[columnsNoKey.size];
		for (int i = 0; i < args.length; i++) args[i] = column(columnsNoKey.get(i), entity);
		database.update(sql, args);
	}

	public void delete(T entity) {
		String sql = Strings.format("DELETE FROM @ WHERE @ = ?", name, keyName);
		database.update(sql, key(entity));
	}

	public int deleteBatch(Seq<String> keys) {
		return deleteBatch(null, keys);
	}

	public int deleteBatch(@Nullable String extraWhere, Seq<String> keys) {
		String sql = extraWhere == null || extraWhere.isEmpty()
				? Strings.format("DELETE FROM @ WHERE @ = ?", name, keyName)
				: Strings.format("DELETE FROM @ WHERE @ = ? AND (@)", name, keyName, extraWhere);
		return database.updateBatch(sql, keys);
	}

	private @Nullable T readNext(ResultSet r) {
		try {
			if(!r.next()) return null;
			T entity = entityType.getConstructor().newInstance();
			for (int i = 0; i < columns.size; i++) {
				String col = columns.get(i);
				var obj = r.getObject(col);
				if (obj != null) {
					Class<?> fType = fieldTypes.get(col);
					if (fType == Long.class || fType == long.class) {
						if (obj instanceof Number n) obj = n.longValue();
					} else if (fType == Integer.class || fType == int.class) {
						if (obj instanceof Number n) obj = n.intValue();
					} else if (fType == Short.class || fType == short.class) {
						if (obj instanceof Number n) obj = n.shortValue();
					} else if (fType == Byte.class || fType == byte.class) {
						if (obj instanceof Number n) obj = n.byteValue();
					} else if (fType == Double.class || fType == double.class) {
						if (obj instanceof Number n) obj = n.doubleValue();
					} else if (fType == Float.class || fType == float.class) {
						if (obj instanceof Number n) obj = n.floatValue();
					} else if (fType == Boolean.class || fType == boolean.class) {
						if (obj instanceof Number n) obj = n.intValue() != 0;
						else if (obj instanceof String s) obj = Boolean.parseBoolean(s);
					}
				}
				setters.get(col).invoke(entity, obj);
			}
			return entity;
		} catch (Throwable e) {
			Log.err(e);
		}
		return null;
	}

	public @Nullable T get(Object key) {
		String sql = Strings.format("SELECT * FROM @ WHERE @ = ?", name, keyName);
		return database.query(sql, r -> readNext(r), key);
	}

	public void select(String sql, Cons<T> cons, Object...args) {
		database.queryCons(Strings.format("SELECT * FROM @ @", name, sql), r -> {
			while (true) {
				T t = readNext(r);
				if(t == null) return;
				cons.get(t);
			}
		}, args);
	}
	
	public @Nullable T last() {
		if (columns.isEmpty()) return null;
		String sql = Strings.format("SELECT * FROM @ ORDER BY @ DESC LIMIT 1", name, keyName);
		return database.query(sql, r -> readNext(r));
	}
	
	public @Nullable T first() {
		if (columns.isEmpty()) return null;
		String sql = Strings.format("SELECT * FROM @ ORDER BY @ ASC LIMIT 1", name, keyName);
		return database.query(sql, r -> readNext(r));
	}

	public int count() {
		String sql = Strings.format("SELECT COUNT(*) FROM @", name);
		return database.query(sql, r -> {
			try {
				if (r.next()) return r.getInt(1);
			} catch (Throwable e) {
				Log.err(e);
			}
			return 0;
		});
	}

	public int count(String whereSql, Object... args) {
		String sql = Strings.format("SELECT COUNT(*) FROM @ WHERE @", name, whereSql);
		return database.query(sql, r -> {
			try {
				if (r.next()) return r.getInt(1);
			} catch (Throwable e) {
				Log.err(e);
			}
			return 0;
		}, args);
	}
			
	public @Nullable Seq<T> query(Object... args) {
		if(args.length%2 != 0) throw new RuntimeException("Query arguments must be n*2 \"(column1, value1, column2, value2, ...)\"");
		StringBuilder sql = new StringBuilder("SELECT * FROM ");
		sql.append(name).append(" WHERE");
		Object[] sqlArgs = new Object[args.length/2];
		for (int i = 0; i < sqlArgs.length; i++) {
			sqlArgs[i] = args[i*2+1];
			sql.append(' ');
			sql.append(args[i*2]);
			sql.append(" = ?");
		}
		return database.query(sql.toString(), r -> {
			try {
				Seq<T> ts = new Seq<>();
				T entity;
				while ((entity = readNext(r)) != null) {
					ts.add(entity);
				}
				return ts;
			} catch (Throwable e) {
				Log.err(e);
			}
			return null;
		}, sqlArgs);
	}

	public T get(Object key, EntityInit<T> def) {
		T e = get(key);
		if(e == null) {
			e = def.get();
			put(e);
		}
		return e;
	}
	
	public T getAuto(Object key) throws Throwable {
		T e = get(key);
		if(e == null) {
			T entity = entityType.getConstructor().newInstance();
			setters.get(keyName).invoke(entity, key);
			put(e);
		}
		return e;
	}
	
	public interface EntityInit<T> {
		public T get();
	}
	
	public void debug(T entity) {
		try {
			Log.info("key=@", key(entity));
		} catch (Throwable e) {
			Log.err(e);
		}
	}

	public @Nullable Object key(T entity) {
		try {
			return getters.get(keyName).invoke(entity);
		} catch (Throwable e) {
			Log.err(e);
		}
		return null;
	}

	public @Nullable Object column(String name, T entity) {
		try {
			return getters.get(name).invoke(entity);
		} catch (Throwable e) {
			Log.err(e);
		}
		return null;
	}
	
	
	public static void printDiff(Seq<TableColumnInfo> previousInfo, Seq<TableColumnInfo> currentInfo) {
		ObjectMap<String, TableColumnInfo> prevMap = Seqs.toMap(previousInfo, i -> i.name);
		ObjectSet<String> currNames = ObjectSet.with(currentInfo.map(e -> e.name));

		int prevIdx = 0;
		int prevSize = previousInfo.size;

		for(var curr : currentInfo) {
			String currName = curr.name;

			while (prevIdx < prevSize && !currNames.contains(previousInfo.get(prevIdx).name)) {
				var removed = previousInfo.get(prevIdx);
				Log.info("[red][-] @", removed.name);
				prevIdx++;
			}

			if (!prevMap.containsKey(currName)) {
				Log.info("[lime][+] @", currName);
			} else {
				var prev = prevMap.get(currName);
				if (!prev.eql(curr)) {
					Log.info("[yellow] [~] @ [red]@", currName, prev.toString());
					Log.info("[yellow] [~] @ [lime]@", currName, curr.toString());
				} else {
					Log.info("[ ] @", currName);
				}

				while (prevIdx < prevSize && !previousInfo.get(prevIdx).name.equals(currName)) {
					prevIdx++;
				}
				prevIdx++;
			}
		}
		while (prevIdx < prevSize) {
			var removed = previousInfo.get(prevIdx);
			if (!currNames.contains(removed.name)) {
				Log.info("[red][-] @", removed.name);
			}
			prevIdx++;
		}
	}

}
