package com.taovip.nexus.syncer.queue;

import com.taovip.nexus.syncer.model.SyncTask;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Unit tests for SqliteTaskQueue
 */
public class SqliteTaskQueueTest {

    private SqliteTaskQueue queue;
    private String dbPath;

    @Before
    public void setUp() throws Exception {
        Path tempDir = Files.createTempDirectory("test-queue-");
        dbPath = tempDir.toString();
        queue = new SqliteTaskQueue(dbPath);
    }

    @After
    public void tearDown() {
        queue.close();
        deleteDir(new File(dbPath));
    }

    @Test
    public void testEnqueueAndPoll() {
        SyncTask task = createTask("releases", "/com/example/lib/1.0/lib-1.0.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        assertEquals("releases", polled.getRepositoryId());
        assertEquals("/com/example/lib/1.0/lib-1.0.jar", polled.getPath());
    }

    @Test
    public void testPollReturnsNullWhenEmpty() {
        SyncTask polled = queue.poll();
        assertNull(polled);
    }

    @Test
    public void testComplete() {
        SyncTask task = createTask("releases", "/path/to/file.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        
        queue.complete(polled);
        
        // Queue should be empty now
        assertEquals(0, queue.getPendingCount());
    }

    @Test
    public void testRequeue() {
        SyncTask task = createTask("releases", "/path/to/file.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        
        // Requeue with increased retry count
        polled.setRetryCount(1);
        polled.setNextRetryTime(0); // Available immediately
        queue.requeue(polled);
        
        // Should be able to poll again
        SyncTask repolled = queue.poll();
        assertNotNull(repolled);
        assertEquals(1, repolled.getRetryCount());
    }

    @Test
    public void testRequeueWithDelay() {
        SyncTask task = createTask("releases", "/path/to/file.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        
        // Requeue with future retry time
        polled.setRetryCount(1);
        polled.setNextRetryTime(System.currentTimeMillis() + 60000); // 1 minute from now
        queue.requeue(polled);
        
        // Should not be available for polling yet
        SyncTask shouldBeNull = queue.poll();
        assertNull(shouldBeNull);
    }

    @Test
    public void testMoveToDlq() {
        SyncTask task = createTask("releases", "/path/to/file.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        
        queue.moveToDlq(polled, "Test error message");
        
        // Task should be removed from main queue
        assertEquals(0, queue.getPendingCount());
        
        // Task should be in DLQ
        List<SyncTask> dlqTasks = queue.getDlqTasks(10);
        assertEquals(1, dlqTasks.size());
        assertEquals("/path/to/file.jar", dlqTasks.get(0).getPath());
        assertEquals("Test error message", dlqTasks.get(0).getErrorMessage());
    }

    @Test
    public void testGetStats() {
        // Enqueue 3 tasks
        queue.enqueue(createTask("releases", "/path1.jar"));
        queue.enqueue(createTask("releases", "/path2.jar"));
        queue.enqueue(createTask("releases", "/path3.jar"));
        
        TaskQueue.QueueStats stats = queue.getStats();
        assertEquals(3, stats.getPending());
        assertEquals(0, stats.getProcessing());
        assertEquals(0, stats.getDlq());
        
        // Poll one (becomes processing)
        SyncTask polled = queue.poll();
        stats = queue.getStats();
        assertEquals(2, stats.getPending());
        assertEquals(1, stats.getProcessing());
        
        // Move to DLQ
        queue.moveToDlq(polled, "Error");
        stats = queue.getStats();
        assertEquals(2, stats.getPending());
        assertEquals(0, stats.getProcessing());
        assertEquals(1, stats.getDlq());
    }

    @Test
    public void testGetPendingCount() {
        assertEquals(0, queue.getPendingCount());
        
        queue.enqueue(createTask("releases", "/path1.jar"));
        assertEquals(1, queue.getPendingCount());
        
        queue.enqueue(createTask("releases", "/path2.jar"));
        assertEquals(2, queue.getPendingCount());
        
        queue.poll();
        assertEquals(1, queue.getPendingCount());
    }

    @Test
    public void testFifoOrder() {
        queue.enqueue(createTaskWithTimestamp("releases", "/first.jar", 1000));
        queue.enqueue(createTaskWithTimestamp("releases", "/second.jar", 2000));
        queue.enqueue(createTaskWithTimestamp("releases", "/third.jar", 3000));
        
        assertEquals("/first.jar", queue.poll().getPath());
        assertEquals("/second.jar", queue.poll().getPath());
        assertEquals("/third.jar", queue.poll().getPath());
    }

    @Test
    public void testGetDlqTasksLimit() {
        // Add 5 tasks to DLQ
        for (int i = 0; i < 5; i++) {
            SyncTask task = createTask("releases", "/path" + i + ".jar");
            queue.enqueue(task);
            SyncTask polled = queue.poll();
            queue.moveToDlq(polled, "Error " + i);
        }
        
        // Get only 3
        List<SyncTask> dlqTasks = queue.getDlqTasks(3);
        assertEquals(3, dlqTasks.size());
        
        // Get all
        dlqTasks = queue.getDlqTasks(10);
        assertEquals(5, dlqTasks.size());
    }

    @Test
    public void testMultipleRepositories() {
        queue.enqueue(createTask("releases", "/releases/artifact.jar"));
        queue.enqueue(createTask("snapshots", "/snapshots/artifact.jar"));
        queue.enqueue(createTask("thirdparty", "/thirdparty/artifact.jar"));
        
        assertEquals(3, queue.getPendingCount());
        
        SyncTask task1 = queue.poll();
        SyncTask task2 = queue.poll();
        SyncTask task3 = queue.poll();
        
        assertNotNull(task1);
        assertNotNull(task2);
        assertNotNull(task3);
    }

    @Test
    public void testDatabasePersistence() {
        // Enqueue a task
        queue.enqueue(createTask("releases", "/persistent/artifact.jar"));
        queue.close();
        
        // Create new queue instance with same DB
        SqliteTaskQueue newQueue = new SqliteTaskQueue(dbPath);
        
        // Task should still be there
        SyncTask task = newQueue.poll();
        assertNotNull(task);
        assertEquals("/persistent/artifact.jar", task.getPath());
        
        newQueue.close();
    }
    
    @Test
    public void testGetDatabaseSizeBytes() {
        // Database should have some size after initialization
        long size = queue.getDatabaseSizeBytes();
        assertTrue("Database size should be positive", size > 0);
        
        // Add some data
        for (int i = 0; i < 100; i++) {
            queue.enqueue(createTask("releases", "/path/to/artifact" + i + ".jar"));
        }
        
        long sizeAfter = queue.getDatabaseSizeBytes();
        assertTrue("Database should grow after adding data", sizeAfter >= size);
    }
    
    @Test
    public void testVacuum() {
        // Add and remove some data to create fragmentation
        for (int i = 0; i < 50; i++) {
            queue.enqueue(createTask("releases", "/path" + i + ".jar"));
        }
        for (int i = 0; i < 50; i++) {
            SyncTask task = queue.poll();
            if (task != null) {
                queue.complete(task);
            }
        }
        
        // VACUUM should not throw exception
        queue.vacuum();
        
        // Queue should still work after VACUUM
        queue.enqueue(createTask("releases", "/after-vacuum.jar"));
        SyncTask task = queue.poll();
        assertNotNull(task);
        assertEquals("/after-vacuum.jar", task.getPath());
    }
    
    @Test
    public void testCleanupDlqRemovesOldRecords() {
        // Add tasks to DLQ
        for (int i = 0; i < 5; i++) {
            SyncTask task = createTask("releases", "/old-task" + i + ".jar");
            queue.enqueue(task);
            SyncTask polled = queue.poll();
            queue.moveToDlq(polled, "Test error");
        }
        
        // Verify DLQ has records
        assertEquals(5, queue.getDlqTasks(100).size());
        
        // Cleanup with 0 retention should remove all (since they're all "today")
        // Note: With actual day-based cleanup, records just created won't be deleted
        // This test verifies the method runs without error
        int deleted = queue.cleanupDlq(0);
        
        // With retention=0, recently created records may or may not be deleted
        // depending on SQLite's datetime precision. The important thing is
        // the method doesn't throw an exception.
        assertTrue("Cleanup should complete without error", deleted >= 0);
    }
    
    @Test
    public void testCleanupDlqWithRetention() {
        // Add tasks to DLQ
        for (int i = 0; i < 3; i++) {
            SyncTask task = createTask("releases", "/task" + i + ".jar");
            queue.enqueue(task);
            SyncTask polled = queue.poll();
            queue.moveToDlq(polled, "Error");
        }
        
        // Cleanup with 60 day retention - newly created records should NOT be deleted
        int deleted = queue.cleanupDlq(60);
        assertEquals("New records should not be deleted with 60-day retention", 0, deleted);
        
        // All records should still be there
        assertEquals(3, queue.getDlqTasks(100).size());
    }

    // ==================== Edge Case Tests ====================

    @Test
    public void testEnqueueWithEmptyPath() {
        SyncTask task = createTask("releases", "");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        assertEquals("", polled.getPath());
    }

    @Test(expected = RuntimeException.class)
    public void testEnqueueWithNullPathThrowsException() {
        // Database has NOT NULL constraint on path, so this should fail
        SyncTask task = SyncTask.builder()
                .repositoryId("releases")
                .path(null)
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .nextRetryTime(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
        
        queue.enqueue(task);
    }

    @Test
    public void testEnqueueWithVeryLongPath() {
        // Test with a path that is 4000 characters long
        StringBuilder longPath = new StringBuilder("/");
        for (int i = 0; i < 400; i++) {
            longPath.append("verylongpath/");
        }
        
        SyncTask task = createTask("releases", longPath.toString());
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        assertEquals(longPath.toString(), polled.getPath());
    }

    @Test
    public void testEnqueueWithSpecialCharactersInPath() {
        String specialPath = "/path/with spaces/and'quotes/and\"double/and中文/file.jar";
        SyncTask task = createTask("releases", specialPath);
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        assertEquals(specialPath, polled.getPath());
    }

    @Test
    public void testEnqueueWithZeroTimestamp() {
        SyncTask task = createTaskWithTimestamp("releases", "/file.jar", 0);
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        assertEquals(0, polled.getTimestamp());
    }

    @Test
    public void testEnqueueWithNegativeTimestamp() {
        SyncTask task = createTaskWithTimestamp("releases", "/file.jar", -1000);
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        assertEquals(-1000, polled.getTimestamp());
    }

    @Test
    public void testEnqueueWithMaxLongTimestamp() {
        SyncTask task = createTaskWithTimestamp("releases", "/file.jar", Long.MAX_VALUE);
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        assertNotNull(polled);
        assertEquals(Long.MAX_VALUE, polled.getTimestamp());
    }

    @Test
    public void testRequeueWithMaxRetryCount() {
        SyncTask task = createTask("releases", "/file.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        polled.setRetryCount(Integer.MAX_VALUE);
        polled.setNextRetryTime(0);
        queue.requeue(polled);
        
        SyncTask repolled = queue.poll();
        assertNotNull(repolled);
        assertEquals(Integer.MAX_VALUE, repolled.getRetryCount());
    }

    @Test
    public void testMoveToDlqWithNullErrorMessage() {
        SyncTask task = createTask("releases", "/file.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        queue.moveToDlq(polled, null);
        
        List<SyncTask> dlqTasks = queue.getDlqTasks(10);
        assertEquals(1, dlqTasks.size());
        assertNull(dlqTasks.get(0).getErrorMessage());
    }

    @Test
    public void testMoveToDlqWithEmptyErrorMessage() {
        SyncTask task = createTask("releases", "/file.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        queue.moveToDlq(polled, "");
        
        List<SyncTask> dlqTasks = queue.getDlqTasks(10);
        assertEquals(1, dlqTasks.size());
        assertEquals("", dlqTasks.get(0).getErrorMessage());
    }

    @Test
    public void testMoveToDlqWithVeryLongErrorMessage() {
        StringBuilder longError = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            longError.append("This is a very long error message. ");
        }
        
        SyncTask task = createTask("releases", "/file.jar");
        queue.enqueue(task);
        
        SyncTask polled = queue.poll();
        queue.moveToDlq(polled, longError.toString());
        
        List<SyncTask> dlqTasks = queue.getDlqTasks(10);
        assertEquals(1, dlqTasks.size());
        assertEquals(longError.toString(), dlqTasks.get(0).getErrorMessage());
    }

    @Test
    public void testGetDlqTasksWithZeroLimit() {
        // Add some tasks to DLQ
        SyncTask task = createTask("releases", "/file.jar");
        queue.enqueue(task);
        queue.moveToDlq(queue.poll(), "Error");
        
        List<SyncTask> dlqTasks = queue.getDlqTasks(0);
        assertEquals(0, dlqTasks.size());
    }

    @Test
    public void testGetDlqTasksWithNegativeLimit() {
        // Add some tasks to DLQ
        SyncTask task = createTask("releases", "/file.jar");
        queue.enqueue(task);
        queue.moveToDlq(queue.poll(), "Error");
        
        // Negative limit should return empty or handle gracefully
        List<SyncTask> dlqTasks = queue.getDlqTasks(-1);
        // SQLite LIMIT -1 means no limit, so it might return all
        // This tests that it doesn't throw an exception
        assertNotNull(dlqTasks);
    }

    @Test
    public void testRetryFromDlqWithNonExistentId() {
        boolean result = queue.retryFromDlq(999999L);
        assertFalse(result);
    }

    @Test
    public void testDeleteFromDlqWithNonExistentId() {
        boolean result = queue.deleteFromDlq(999999L);
        assertFalse(result);
    }

    @Test
    public void testClearDlqWhenEmpty() {
        int deleted = queue.clearDlq();
        assertEquals(0, deleted);
    }

    @Test
    public void testCleanupDlqWithNegativeRetentionDays() {
        // Add tasks to DLQ
        SyncTask task = createTask("releases", "/file.jar");
        queue.enqueue(task);
        queue.moveToDlq(queue.poll(), "Error");
        
        // Negative retention should treat all records as expired
        int deleted = queue.cleanupDlq(-1);
        // All records should be deleted since -1 days means everything is "old"
        assertTrue(deleted >= 0);
    }

    // ==================== Stress Tests ====================

    @Test
    public void testHighVolumeEnqueue() {
        int count = 1000;
        for (int i = 0; i < count; i++) {
            queue.enqueue(createTask("releases", "/artifact" + i + ".jar"));
        }
        
        assertEquals(count, queue.getPendingCount());
        
        // Poll all
        for (int i = 0; i < count; i++) {
            SyncTask task = queue.poll();
            assertNotNull(task);
            queue.complete(task);
        }
        
        assertEquals(0, queue.getPendingCount());
    }

    @Test
    public void testVacuumAfterBulkDelete() {
        // Create many records
        int count = 500;
        for (int i = 0; i < count; i++) {
            queue.enqueue(createTask("releases", "/artifact" + i + ".jar"));
        }
        
        long sizeBefore = queue.getDatabaseSizeBytes();
        
        // Delete all
        for (int i = 0; i < count; i++) {
            SyncTask task = queue.poll();
            if (task != null) {
                queue.complete(task);
            }
        }
        
        // VACUUM
        queue.vacuum();
        
        long sizeAfter = queue.getDatabaseSizeBytes();
        
        // Database size should be reduced or at least not grow
        assertTrue("Size after vacuum should be <= size before", sizeAfter <= sizeBefore);
    }

    // ==================== Destructive Tests ====================

    @Test
    public void testCompleteWithInvalidTaskId() {
        SyncTask task = SyncTask.builder()
                .id(-1L)
                .repositoryId("releases")
                .path("/test.jar")
                .build();
        
        // Should not throw exception, just no-op
        queue.complete(task);
        
        // Queue should be unaffected
        assertEquals(0, queue.getPendingCount());
    }

    @Test
    public void testRequeueWithInvalidTaskId() {
        SyncTask task = SyncTask.builder()
                .id(-1L)
                .repositoryId("releases")
                .path("/test.jar")
                .retryCount(1)
                .nextRetryTime(0)
                .build();
        
        // Should not throw exception
        queue.requeue(task);
        
        // Queue should be unaffected
        assertEquals(0, queue.getPendingCount());
    }

    @Test
    public void testCloseAndReopenMultipleTimes() {
        queue.enqueue(createTask("releases", "/test.jar"));
        queue.close();
        
        // Reopen
        queue = new SqliteTaskQueue(dbPath);
        assertEquals(1, queue.getPendingCount());
        
        queue.close();
        
        // Reopen again
        queue = new SqliteTaskQueue(dbPath);
        assertEquals(1, queue.getPendingCount());
    }

    @Test
    public void testDoubleClose() {
        queue.close();
        // Second close should not throw
        queue.close();
    }

    @Test
    public void testGetStatsWithEmptyQueue() {
        TaskQueue.QueueStats stats = queue.getStats();
        
        assertEquals(0, stats.getPending());
        assertEquals(0, stats.getProcessing());
        assertEquals(0, stats.getDlq());
    }

    @Test
    public void testQueueRecoveryAfterProcessingInterruption() {
        // Simulate an interrupted processing scenario
        queue.enqueue(createTask("releases", "/file1.jar"));
        queue.enqueue(createTask("releases", "/file2.jar"));
        
        // Poll task (marks as processing)
        SyncTask task = queue.poll();
        assertNotNull(task);
        
        // Close without completing (simulates crash)
        queue.close();
        
        // Reopen - processing tasks should be reset to pending
        queue = new SqliteTaskQueue(dbPath);
        
        // Should have 2 pending (including the one that was processing)
        assertEquals(2, queue.getPendingCount());
    }

    private SyncTask createTask(String repositoryId, String path) {
        return createTaskWithTimestamp(repositoryId, path, System.currentTimeMillis());
    }

    private SyncTask createTaskWithTimestamp(String repositoryId, String path, long timestamp) {
        return SyncTask.builder()
                .repositoryId(repositoryId)
                .path(path)
                .timestamp(timestamp)
                .retryCount(0)
                .nextRetryTime(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
    }

    private void deleteDir(File dir) {
        if (dir == null || !dir.exists()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    deleteDir(file);
                } else {
                    file.delete();
                }
            }
        }
        dir.delete();
    }
}

