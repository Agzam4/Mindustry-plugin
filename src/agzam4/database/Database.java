package agzam4.database;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import agzam4.database.SQL.TableColumnInfo;
import agzam4.utils.Log;
import arc.files.Fi;
import arc.func.Cons;
import arc.func.Func;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;

public class Database implements AutoCloseable {

	private @Nullable Connection connection;

	public Database(Fi path) throws ClassNotFoundException, SQLException {
		Class.forName("org.sqlite.JDBC");
        String url = "jdbc:sqlite:" + path.absolutePath();
        var c = DriverManager.getConnection(url);
        try (Statement s = c.createStatement()) {
            s.execute("PRAGMA journal_mode = WAL;");
            s.execute("PRAGMA busy_timeout = 5000;");
            s.execute("PRAGMA synchronous = NORMAL;");
        }
        connection = c;
	}
	
	@Override
	public synchronized void close() throws Exception {
		if (connection != null) {
			connection.close();
			connection = null;
		}
	}
	
	public synchronized boolean isClosed() {
		try {
			return connection == null || connection.isClosed();
		} catch (SQLException e) {
			return true;
		}
	}
	
	/**
	 * Creates new table
	 * @param name - name of table
	 */
	public <T> Table<T> createTable(String name, Class<T> type) {
		return new Table<T>(this, name, type);
	}

	/**
	 * Executes the given SQL statement
	 * @param SQL statement
	 */
	public synchronized void execute(String sql) {
		if (connection == null) return;
		try (Statement s = connection.createStatement()) {
			s.execute(sql);
		} catch (SQLException e) {
			Log.err(e);
		}
	}
	
	/**
	 * Executes the SQL statement in this PreparedStatement object, 
	 * which must be an SQL Data Manipulation Language (DML) statement, 
	 * such as INSERT, UPDATE or DELETE; or an SQL statement that returns nothing, 
	 * such as a DDL statement.
	 * 
	 * @param SQL statement
	 * @param args - object to "?" places
	 */
	public synchronized void update(String sql, Object... args) {
		if (connection == null) return;
		try (PreparedStatement s = connection.prepareStatement(sql)) {
			for (int i = 0; i < args.length; i++) {
				s.setObject(i+1, args[i]);
			}
			s.executeUpdate();
		} catch (SQLException e) {
			Log.err(e);
		}		
	}

	/**
	 * Executes a single-parameter SQL update in a transaction batch.
	 * @return total affected rows
	 */
	public synchronized int updateBatch(String sql, Seq<String> args) {
		if(connection == null || args == null || args.isEmpty()) return 0;
		int total = 0;
		try {
			connection.setAutoCommit(false);
			try(PreparedStatement s = connection.prepareStatement(sql)) {
				for(int i = 0; i < args.size; i++) {
					s.setString(1, args.get(i));
					s.addBatch();
					if((i + 1) % 500 == 0 || i == args.size - 1) {
						int[] counts = s.executeBatch();
						for(int c : counts) {
							if(c > 0) total += c;
						}
					}
				}
			}
			connection.commit();
			return total;
		} catch (SQLException e) {
			try {
				if(!connection.isClosed()) connection.rollback();
			} catch (SQLException e1) {
				Log.err(e1);
			}
			Log.err(e);
			return 0;
		} finally {
			try {
				if(!connection.isClosed()) connection.setAutoCommit(true);
			} catch (SQLException e) {
				Log.err(e);
			}
		}
	}
	
	/**
	 * Executes the several SQL statement, and rollback on error
	 * @param executes
	 * @return true if all success
	 */
	public synchronized boolean executeTransaction(String...executes) {
		if (connection == null) return false;
		try (Statement s = connection.createStatement()) {
			connection.setAutoCommit(false);
//			Log.info("[SQL] == [Transaction] ==========");
			for (int i = 0; i < executes.length; i++) {
				if(executes[i] == null) {
//					Log.info("[SQL] Transaction (SKIPED)");
					continue;
				}
//				Log.info("[SQL] Transaction > @", executes[i]);
				s.execute(executes[i]);
			}
			connection.commit();
			return true;
		} catch (SQLException e) {
			try {
				if (!connection.isClosed()) connection.rollback();
			} catch (SQLException e1) {
				Log.err(e1);
			}
			Log.warn("Transaction failed and rolled back: @", e.getMessage());
			return false;
		} finally {
			try {
				if (!connection.isClosed()) connection.setAutoCommit(true);
			} catch (SQLException e) {
				Log.err(e);
	        	Log.err("SQL:\n@", Arrays.toString(executes));
			}
		}
	}

	public interface TransactionTask {
		void run() throws Throwable;
	}

	/**
	 * Executes the given task in a transaction, rolling back on error
	 * @param task
	 * @return true if success
	 */
	public synchronized boolean executeTransaction(TransactionTask task) {
		if (connection == null) return false;
		try {
			connection.setAutoCommit(false);
			task.run();
			connection.commit();
			return true;
		} catch (Throwable e) {
			try {
				if (!connection.isClosed()) connection.rollback();
			} catch (SQLException e1) {
				Log.err(e1);
			}
			Log.warn("Transaction failed and rolled back: @", e.getMessage());
			return false;
		} finally {
			try {
				if (!connection.isClosed()) connection.setAutoCommit(true);
			} catch (SQLException e) {
				Log.err(e);
			}
		}
	}

	/**
	 * Executes the SQL statement and iterates over results
	 * @param sql - SQL statement
	 * @param cons - consumer of results
	 */
	public synchronized void queryCons(String sql, Cons<ResultSet> cons) {
		if (connection == null) return;
		try (Statement stmt = connection.createStatement();
		     ResultSet set = stmt.executeQuery(sql)) {
			while (set.next()) cons.get(set);
		} catch (SQLException e) {
			Log.err(e);
		}
	}

	public synchronized @Nullable void queryCons(String sql, Cons<ResultSet> cons, Object... args) {
		if (connection == null) return;
		try (PreparedStatement s = connection.prepareStatement(sql)) {
			for (int i = 0; i < args.length; i++) {
				s.setObject(i+1, args[i]);
			}
			try (ResultSet rs = s.executeQuery()) {
				cons.get(rs);
			}
		} catch (SQLException e) {
			Log.err(e);
		}	
	}

	public synchronized @Nullable <T> T query(String sql, Func<ResultSet, T> func) {
		if (connection == null) return null;
		try (Statement stmt = connection.createStatement();
		     ResultSet rs = stmt.executeQuery(sql)) {
			return func.get(rs);
		} catch (SQLException e) {
			Log.err(e);
		}
		return null;
	}

	public synchronized @Nullable <T> T query(String sql, Func<ResultSet, T> func, Object... args) {
		if (connection == null) return null;
		try (PreparedStatement s = connection.prepareStatement(sql)) {
			for (int i = 0; i < args.length; i++) {
				s.setObject(i+1, args[i]);
			}
			try (ResultSet rs = s.executeQuery()) {
				return func.get(rs);
			}
		} catch (SQLException e) {
			Log.err(e);
		}	
		return null;
	}

	/**
	 * Query info about table by name
	 * @param name - name of table
	 * @return map of type by filed name
	 */
	public synchronized @Nullable Seq<TableColumnInfo> queryTableInfo(String name) {
		return query("PRAGMA table_info(" + name + ")", result -> {
			try {
				Seq<TableColumnInfo> infos = new Seq<>();
				ObjectSet<String> uniqueColumns = getUniqueColumns(result, name);
				
				while (result.next()) infos.add(new TableColumnInfo(result, uniqueColumns));
				return infos;
			} catch (SQLException e) {
				Log.err(e);
			}
			return null;
		});
	}

	private ObjectSet<String> getUniqueColumns(ResultSet result, String tableName) throws SQLException {
		ObjectSet<String> uniqueCols = new ObjectSet<>();
	    var conn = result.getStatement().getConnection();
	    try (ResultSet rs = conn.getMetaData().getIndexInfo(null, null, tableName, true, false)) {
	        while (rs.next()) {
	            String columnName = rs.getString("COLUMN_NAME");
	            if (columnName != null) {
	                uniqueCols.add(columnName);
	            }
	        }
	    }
	    return uniqueCols;
	}
	
	
}
