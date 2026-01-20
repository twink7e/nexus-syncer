package com.taovip.nexus.syncer.monitor;

import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import com.taovip.nexus.syncer.queue.TaskQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Named;
import javax.inject.Singleton;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Monitors sync progress and logs statistics periodically.
 * 
 * Uses static singleton pattern for compatibility with Nexus 2's Sisu/Guice system.
 */
@Singleton
@Named
public class SyncProgressMonitor {
    
    private static final Logger log = LoggerFactory.getLogger(SyncProgressMonitor.class);
    
    // Static singleton instance
    private static volatile SyncProgressMonitor INSTANCE;
    
    private final TaskQueue taskQueue;
    private final ScheduledExecutorService scheduler;
    private final AtomicLong totalSynced = new AtomicLong(0);
    private final AtomicLong totalFailed = new AtomicLong(0);
    private final AtomicLong lastCheckPending = new AtomicLong(0);
    private final long startTime;
    
    /**
     * Get the singleton instance (lazy initialization)
     */
    public static SyncProgressMonitor getInstance() {
        if (INSTANCE == null) {
            synchronized (SyncProgressMonitor.class) {
                if (INSTANCE == null) {
                    INSTANCE = new SyncProgressMonitor();
                }
            }
        }
        return INSTANCE;
    }
    
    /**
     * Default constructor - uses singleton instances for dependencies
     */
    public SyncProgressMonitor() {
        this.taskQueue = SqliteTaskQueue.getInstance();
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sync-progress-monitor");
            t.setDaemon(true);
            return t;
        });
        this.startTime = System.currentTimeMillis();
    }
    
    /**
     * Start monitoring (logs stats every 30 seconds)
     */
    public void start() {
        start(30);
    }
    
    /**
     * Start monitoring with custom interval
     * @param intervalSeconds interval in seconds
     */
    public void start(int intervalSeconds) {
        scheduler.scheduleAtFixedRate(this::logProgress, 
            intervalSeconds, intervalSeconds, TimeUnit.SECONDS);
        log.info("Sync progress monitor started (interval: {}s)", intervalSeconds);
    }
    
    /**
     * Stop monitoring
     */
    public void stop() {
        scheduler.shutdown();
        try {
            scheduler.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        log.info("Sync progress monitor stopped");
    }
    
    /**
     * Record a successful sync
     */
    public void recordSuccess() {
        totalSynced.incrementAndGet();
    }
    
    /**
     * Record a failed sync
     */
    public void recordFailure() {
        totalFailed.incrementAndGet();
    }
    
    /**
     * Get current statistics
     */
    public SyncStats getStats() {
        TaskQueue.QueueStats queueStats = taskQueue.getStats();
        long elapsed = System.currentTimeMillis() - startTime;
        double avgPerSecond = totalSynced.get() / (elapsed / 1000.0);
        
        return new SyncStats(
            queueStats.getPending(),
            queueStats.getProcessing(),
            queueStats.getDlq(),
            totalSynced.get(),
            totalFailed.get(),
            avgPerSecond
        );
    }
    
    private void logProgress() {
        try {
            SyncStats stats = getStats();
            
            // Calculate progress since last check
            long currentPending = stats.getPending();
            long processed = lastCheckPending.get() - currentPending;
            if (processed < 0) processed = 0;
            lastCheckPending.set(currentPending);
            
            // Log progress
            if (stats.getPending() > 0 || stats.getProcessing() > 0) {
                log.info("Sync Progress: pending={}, processing={}, synced={}, failed={}, dlq={}, rate={}/s",
                    stats.getPending(),
                    stats.getProcessing(),
                    stats.getTotalSynced(),
                    stats.getTotalFailed(),
                    stats.getDlq(),
                    String.format("%.2f", stats.getAvgPerSecond()));
            } else if (stats.getDlq() > 0) {
                log.info("Sync idle. DLQ has {} failed tasks", stats.getDlq());
            }
        } catch (Exception e) {
            log.warn("Failed to log progress: {}", e.getMessage());
        }
    }
    
    /**
     * Sync statistics snapshot
     */
    public static class SyncStats {
        private final int pending;
        private final int processing;
        private final int dlq;
        private final long totalSynced;
        private final long totalFailed;
        private final double avgPerSecond;
        
        public SyncStats(int pending, int processing, int dlq, 
                        long totalSynced, long totalFailed, double avgPerSecond) {
            this.pending = pending;
            this.processing = processing;
            this.dlq = dlq;
            this.totalSynced = totalSynced;
            this.totalFailed = totalFailed;
            this.avgPerSecond = avgPerSecond;
        }
        
        public int getPending() { return pending; }
        public int getProcessing() { return processing; }
        public int getDlq() { return dlq; }
        public long getTotalSynced() { return totalSynced; }
        public long getTotalFailed() { return totalFailed; }
        public double getAvgPerSecond() { return avgPerSecond; }
        
        @Override
        public String toString() {
            return String.format("SyncStats{pending=%d, processing=%d, synced=%d, failed=%d, dlq=%d, rate=%.2f/s}",
                pending, processing, totalSynced, totalFailed, dlq, avgPerSecond);
        }
    }
}
