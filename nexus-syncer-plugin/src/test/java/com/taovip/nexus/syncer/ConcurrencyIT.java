package com.taovip.nexus.syncer;

import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.SyncTask;
import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import com.taovip.nexus.syncer.queue.TaskQueue;
import com.taovip.nexus.syncer.rest.SyncerAdminResource;
import com.taovip.nexus.syncer.sync.Nexus3HttpClient;
import com.taovip.nexus.syncer.worker.SyncWorker;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Concurrency integration test - tests 50 simultaneous artifact syncs
 * 
 * Prerequisites:
 * - Nexus 2 running on localhost:8181
 * - Nexus 3 running on localhost:8082
 * 
 * Run with: mvn failsafe:integration-test -DskipE2E=false
 */
public class ConcurrencyIT {

    private static final String NEXUS2_URL = "http://localhost:8181/nexus";
    private static final String NEXUS3_URL = "http://localhost:8082";
    
    private SqliteTaskQueue taskQueue;
    private SyncerConfig config;
    private String dbPath;
    
    private static final int CONCURRENT_ARTIFACTS = 50;
    private static final int WORKER_THREADS = 4;

    @Before
    public void setUp() {
        // Skip if E2E tests are disabled
        String skipE2E = System.getProperty("skipE2E", "true");
        Assume.assumeTrue("E2E tests skipped", "false".equals(skipE2E));
        
        dbPath = System.getProperty("java.io.tmpdir") + "/concurrency-test-" + System.currentTimeMillis() + ".db";
        taskQueue = new SqliteTaskQueue(dbPath);
        
        config = new SyncerConfig();
        config.getWorker().setThreads(WORKER_THREADS);
        config.getWorker().setMaxRetries(3);
        config.getWorker().setRetryBackoffMs(100);
        config.getWorker().setPollIntervalMs(50);
        
        // Configure target
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setName("test-target");
        target.setUrl(NEXUS3_URL);
        target.setRepositoryId("maven-releases");
        target.setUsername("admin");
        target.setPassword("admin123");
        config.setTargets(Arrays.asList(target));
        
        // Configure source
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        source.setUrl(NEXUS2_URL);
        source.setRepositories(Arrays.asList("releases", "snapshots"));
        config.setSource(source);
    }

    @After
    public void tearDown() {
        if (taskQueue != null) {
            taskQueue.close();
        }
        if (dbPath != null) {
            new File(dbPath).delete();
        }
    }

    @Test
    public void testConcurrentEnqueue() throws Exception {
        System.out.println("=== Testing Concurrent Enqueue of " + CONCURRENT_ARTIFACTS + " artifacts ===");
        
        ExecutorService executor = Executors.newFixedThreadPool(10);
        CountDownLatch latch = new CountDownLatch(CONCURRENT_ARTIFACTS);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failCount = new AtomicInteger(0);
        
        long startTime = System.currentTimeMillis();
        
        for (int i = 0; i < CONCURRENT_ARTIFACTS; i++) {
            final int index = i;
            executor.submit(() -> {
                try {
                    SyncTask task = SyncTask.builder()
                        .repositoryId("releases")
                        .path("/com/test/concurrent/artifact-" + index + "/1.0/artifact-" + index + "-1.0.jar")
                        .timestamp(System.currentTimeMillis())
                        .retryCount(0)
                        .nextRetryTime(0)
                        .status(SyncTask.STATUS_PENDING)
                        .build();
                    
                    taskQueue.enqueue(task);
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    failCount.incrementAndGet();
                    e.printStackTrace();
                } finally {
                    latch.countDown();
                }
            });
        }
        
        assertTrue("Timeout waiting for enqueue", latch.await(30, TimeUnit.SECONDS));
        executor.shutdown();
        
        long elapsed = System.currentTimeMillis() - startTime;
        
        System.out.println("   Enqueued " + successCount.get() + " artifacts in " + elapsed + "ms");
        System.out.println("   Failed: " + failCount.get());
        System.out.println("   Rate: " + (successCount.get() * 1000.0 / elapsed) + " tasks/sec");
        
        assertEquals("All artifacts should be enqueued", CONCURRENT_ARTIFACTS, successCount.get());
        assertEquals("No failures expected", 0, failCount.get());
        assertEquals("Queue should have all tasks", CONCURRENT_ARTIFACTS, taskQueue.getPendingCount());
    }

    @Test
    public void testConcurrentPollAndComplete() throws Exception {
        System.out.println("=== Testing Concurrent Poll and Complete ===");
        
        // First enqueue tasks
        for (int i = 0; i < CONCURRENT_ARTIFACTS; i++) {
            SyncTask task = SyncTask.builder()
                .repositoryId("releases")
                .path("/com/test/concurrent/artifact-" + i + "/1.0/artifact-" + i + "-1.0.jar")
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .nextRetryTime(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
            taskQueue.enqueue(task);
        }
        
        assertEquals(CONCURRENT_ARTIFACTS, taskQueue.getPendingCount());
        
        // Now poll and complete concurrently
        ExecutorService executor = Executors.newFixedThreadPool(WORKER_THREADS);
        AtomicInteger processedCount = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(WORKER_THREADS);
        
        long startTime = System.currentTimeMillis();
        
        for (int i = 0; i < WORKER_THREADS; i++) {
            executor.submit(() -> {
                try {
                    while (true) {
                        SyncTask task = taskQueue.poll();
                        if (task == null) {
                            break;
                        }
                        // Simulate some work
                        Thread.sleep(10);
                        taskQueue.complete(task);
                        processedCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                } finally {
                    latch.countDown();
                }
            });
        }
        
        assertTrue("Timeout waiting for processing", latch.await(60, TimeUnit.SECONDS));
        executor.shutdown();
        
        long elapsed = System.currentTimeMillis() - startTime;
        
        System.out.println("   Processed " + processedCount.get() + " artifacts in " + elapsed + "ms");
        System.out.println("   Rate: " + (processedCount.get() * 1000.0 / elapsed) + " tasks/sec");
        
        assertEquals("All artifacts should be processed", CONCURRENT_ARTIFACTS, processedCount.get());
        assertEquals("Queue should be empty", 0, taskQueue.getPendingCount());
    }

    @Test
    public void testNoDuplicateProcessing() throws Exception {
        System.out.println("=== Testing No Duplicate Processing ===");
        
        // Enqueue tasks
        for (int i = 0; i < CONCURRENT_ARTIFACTS; i++) {
            SyncTask task = SyncTask.builder()
                .repositoryId("releases")
                .path("/com/test/nodup/artifact-" + i + "/1.0/artifact-" + i + "-1.0.jar")
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .nextRetryTime(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
            taskQueue.enqueue(task);
        }
        
        // Track which tasks are processed
        ConcurrentHashMap<Long, AtomicInteger> processedIds = new ConcurrentHashMap<>();
        
        ExecutorService executor = Executors.newFixedThreadPool(WORKER_THREADS);
        CountDownLatch latch = new CountDownLatch(WORKER_THREADS);
        
        for (int i = 0; i < WORKER_THREADS; i++) {
            executor.submit(() -> {
                try {
                    while (true) {
                        SyncTask task = taskQueue.poll();
                        if (task == null) {
                            // Wait a bit and try again
                            Thread.sleep(50);
                            task = taskQueue.poll();
                            if (task == null) {
                                break;
                            }
                        }
                        
                        // Track this task ID
                        processedIds.computeIfAbsent(task.getId(), k -> new AtomicInteger(0)).incrementAndGet();
                        
                        // Simulate work
                        Thread.sleep(5);
                        taskQueue.complete(task);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                } finally {
                    latch.countDown();
                }
            });
        }
        
        assertTrue("Timeout waiting for processing", latch.await(60, TimeUnit.SECONDS));
        executor.shutdown();
        
        // Verify no duplicates
        int duplicates = 0;
        for (AtomicInteger count : processedIds.values()) {
            if (count.get() > 1) {
                duplicates++;
            }
        }
        
        System.out.println("   Processed " + processedIds.size() + " unique tasks");
        System.out.println("   Duplicates: " + duplicates);
        
        assertEquals("No tasks should be processed more than once", 0, duplicates);
        assertEquals("All tasks should be processed", CONCURRENT_ARTIFACTS, processedIds.size());
    }

    @Test
    public void testQueueStatsUnderLoad() throws Exception {
        System.out.println("=== Testing Queue Stats Under Load ===");
        
        // Enqueue tasks
        for (int i = 0; i < CONCURRENT_ARTIFACTS; i++) {
            SyncTask task = SyncTask.builder()
                .repositoryId("releases")
                .path("/com/test/stats/artifact-" + i + "/1.0/artifact-" + i + "-1.0.jar")
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .nextRetryTime(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
            taskQueue.enqueue(task);
        }
        
        // Start workers
        ExecutorService workerExecutor = Executors.newFixedThreadPool(WORKER_THREADS);
        AtomicInteger processed = new AtomicInteger(0);
        
        for (int i = 0; i < WORKER_THREADS; i++) {
            workerExecutor.submit(() -> {
                while (true) {
                    SyncTask task = taskQueue.poll();
                    if (task == null) {
                        break;
                    }
                    try { Thread.sleep(20); } catch (InterruptedException e) { break; }
                    taskQueue.complete(task);
                    processed.incrementAndGet();
                }
            });
        }
        
        // Periodically check stats while processing
        List<String> statsLog = new ArrayList<>();
        int checks = 0;
        while (processed.get() < CONCURRENT_ARTIFACTS && checks < 100) {
            TaskQueue.QueueStats stats = taskQueue.getStats();
            statsLog.add(String.format("pending=%d, processing=%d, dlq=%d", 
                stats.getPending(), stats.getProcessing(), stats.getDlq()));
            Thread.sleep(100);
            checks++;
        }
        
        workerExecutor.shutdown();
        workerExecutor.awaitTermination(30, TimeUnit.SECONDS);
        
        System.out.println("   Stats snapshots during processing:");
        for (int i = 0; i < Math.min(10, statsLog.size()); i++) {
            System.out.println("      " + statsLog.get(i));
        }
        
        TaskQueue.QueueStats finalStats = taskQueue.getStats();
        assertEquals("Queue should be empty", 0, finalStats.getPending());
        assertEquals("No tasks should be processing", 0, finalStats.getProcessing());
    }
}
