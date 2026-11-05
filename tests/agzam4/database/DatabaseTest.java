package agzam4.database;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import arc.files.Fi;

public class DatabaseTest {

	private Fi testDbFile;
	private Database db;

	@Before
	public void setUp() throws Exception {
		File temp = File.createTempFile("mindustry_test_", ".db");
		temp.deleteOnExit();
		testDbFile = new Fi(temp);
		db = new Database(testDbFile);
	}

	@After
	public void tearDown() throws Exception {
		if (db != null) {
			db.close();
		}
		if (testDbFile != null && testDbFile.exists()) {
			testDbFile.delete();
			Fi wal = new Fi(testDbFile.file().getAbsolutePath() + "-wal");
			Fi shm = new Fi(testDbFile.file().getAbsolutePath() + "-shm");
			if (wal.exists()) wal.delete();
			if (shm.exists()) shm.delete();
		}
	}

	@Test
	public void testWalModeActive() {
		String journalMode = db.query("PRAGMA journal_mode;", rs -> {
			try {
				if (rs.next()) return rs.getString(1);
			} catch (Exception e) {
				Assert.fail(e.getMessage());
			}
			return null;
		});
		Assert.assertNotNull(journalMode);
		Assert.assertEquals("wal", journalMode.toLowerCase());
	}

	@Test
	public void testTransactionRollback() {
		db.execute("CREATE TABLE test_tx (id INTEGER PRIMARY KEY, val TEXT);");
		db.update("INSERT INTO test_tx (id, val) VALUES (?, ?);", 1, "initial");

		boolean result = db.executeTransaction(
			"UPDATE test_tx SET val = 'updated' WHERE id = 1;",
			"INSERT INTO test_tx (id, val) VALUES (1, 'conflict');" // Duplicate primary key triggers rollback
		);

		Assert.assertFalse("Transaction with error should return false", result);

		String val = db.query("SELECT val FROM test_tx WHERE id = 1;", rs -> {
			try {
				if (rs.next()) return rs.getString(1);
			} catch (Exception e) {
				Assert.fail(e.getMessage());
			}
			return null;
		});

		Assert.assertEquals("Rolled back transaction must not mutate state", "initial", val);
	}

	@Test
	public void testTransactionTaskCommit() {
		db.execute("CREATE TABLE test_tx2 (id INTEGER PRIMARY KEY, val TEXT);");

		boolean success = db.executeTransaction(() -> {
			db.update("INSERT INTO test_tx2 (id, val) VALUES (?, ?);", 1, "first");
			db.update("INSERT INTO test_tx2 (id, val) VALUES (?, ?);", 2, "second");
		});

		Assert.assertTrue(success);

		int count = db.query("SELECT COUNT(*) FROM test_tx2;", rs -> {
			try {
				if (rs.next()) return rs.getInt(1);
			} catch (Exception e) {
				Assert.fail(e.getMessage());
			}
			return 0;
		});

		Assert.assertEquals(2, count);
	}

	@Test
	public void testConcurrentReadsAndWrites() throws Exception {
		db.execute("CREATE TABLE test_conc (id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id INT, val TEXT);");

		int threadCount = 8;
		int iterationsPerThread = 50;
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		CountDownLatch latch = new CountDownLatch(threadCount);
		AtomicInteger errors = new AtomicInteger(0);

		for (int t = 0; t < threadCount; t++) {
			final int threadId = t;
			executor.submit(() -> {
				try {
					for (int i = 0; i < iterationsPerThread; i++) {
						if (i % 2 == 0) {
							// Write operation
							db.update("INSERT INTO test_conc (thread_id, val) VALUES (?, ?);", threadId, "val_" + i);
						} else {
							// Read operation
							db.query("SELECT COUNT(*) FROM test_conc WHERE thread_id = ?;", rs -> {
								try {
									if (rs.next()) rs.getInt(1);
								} catch (Exception e) {
									errors.incrementAndGet();
								}
								return null;
							}, threadId);
						}
					}
				} catch (Throwable e) {
					errors.incrementAndGet();
				} finally {
					latch.countDown();
				}
			});
		}

		boolean completed = latch.await(10, TimeUnit.SECONDS);
		executor.shutdown();

		Assert.assertTrue("All threads should complete within timeout", completed);
		Assert.assertEquals("No SQL lock or concurrency errors should occur", 0, errors.get());

		int totalRows = db.query("SELECT COUNT(*) FROM test_conc;", rs -> {
			try {
				if (rs.next()) return rs.getInt(1);
			} catch (Exception e) {
				Assert.fail(e.getMessage());
			}
			return 0;
		});

		Assert.assertEquals(threadCount * (iterationsPerThread / 2), totalRows);
	}
}
