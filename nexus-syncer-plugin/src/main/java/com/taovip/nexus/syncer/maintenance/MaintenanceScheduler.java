package com.taovip.nexus.syncer.maintenance;

import com.taovip.nexus.syncer.config.ConfigLoader;
import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.queue.TaskQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Scheduled maintenance tasks for SQLite database cleanup and optimization.
 * 
 * Features:
 * - DLQ cleanup: removes records older than configured retention days
 * - VACUUM: database file compaction on configurable interval
 * - Size monitoring: logs warning if database exceeds configured threshold
 */
@Singleton
@Named
public class MaintenanceScheduler {
    
    private static final Logger log = LoggerFactory.getLogger(MaintenanceScheduler.class);
    
    private final TaskQueue taskQueue;
    private final SyncerConfig.MaintenanceConfig config;
    private final ScheduledExecutorService scheduler;
    
    private final AtomicLong lastCleanupTime = new AtomicLong(0);
    private final AtomicLong lastVacuumTime = new AtomicLong(0);
    private final AtomicLong totalCleanedRecords = new AtomicLong(0);
    
    @Inject
    public MaintenanceScheduler(TaskQueue taskQueue, ConfigLoader configLoader) {
        this.taskQueue = taskQueue;
        this.config = configLoader.getConfig().getMaintenance();
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "syncer-maintenance");
            t.setDaemon(true);
            return t;
        });
    }
    
    // Constructor for testing
    public MaintenanceScheduler(TaskQueue taskQueue, SyncerConfig.MaintenanceConfig config) {
        this.taskQueue = taskQueue;
        this.config = config;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "syncer-maintenance");
            t.setDaemon(true);
            return t;
        });
    }
    
    /**
     * Start scheduled maintenance tasks
     */
    public void start() {
        if (!config.isEnabled()) {
            log.info("Maintenance scheduler disabled by configuration");
            return;
        }
        
        // Run DLQ cleanup daily at startup + every 24 hours
        scheduler.scheduleAtFixedRate(this::runDailyMaintenance, 
            1, 24, TimeUnit.HOURS);
        
        // Run VACUUM on configured interval (check daily if it's time)
        scheduler.scheduleAtFixedRate(this::checkAndRunVacuum,
            2, 24, TimeUnit.HOURS);
        
        log.info("Maintenance scheduler started. DLQ retention: {} days, VACUUM interval: {} days",
            config.getDlqRetentionDays(), config.getVacuumIntervalDays());
    }
    
    /**
     * Stop the scheduler
     */
    public void stop() {
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("Maintenance scheduler stopped");
    }
    
    /**
     * Daily maintenance: cleanup DLQ and check database size
     */
    private void runDailyMaintenance() {
        try {
            // Cleanup old DLQ records
            int deleted = taskQueue.cleanupDlq(config.getDlqRetentionDays());
            totalCleanedRecords.addAndGet(deleted);
            lastCleanupTime.set(System.currentTimeMillis());
            
            // Check database size
            long sizeBytes = taskQueue.getDatabaseSizeBytes();
            if (sizeBytes > 0) {
                long sizeMB = sizeBytes / (1024 * 1024);
                if (sizeMB > config.getMaxDatabaseSizeMB()) {
                    log.warn("Database size ({} MB) exceeds threshold ({} MB). Consider manual VACUUM or cleanup.",
                        sizeMB, config.getMaxDatabaseSizeMB());
                } else {
                    log.debug("Database size: {} MB (threshold: {} MB)", sizeMB, config.getMaxDatabaseSizeMB());
                }
            }
        } catch (Exception e) {
            log.error("Daily maintenance failed", e);
        }
    }
    
    /**
     * Check if VACUUM is due and run if needed
     */
    private void checkAndRunVacuum() {
        try {
            long now = System.currentTimeMillis();
            long lastVacuum = lastVacuumTime.get();
            long intervalMs = config.getVacuumIntervalDays() * 24L * 60 * 60 * 1000;
            
            if (lastVacuum == 0 || (now - lastVacuum) >= intervalMs) {
                log.info("Running scheduled VACUUM (interval: {} days)", config.getVacuumIntervalDays());
                taskQueue.vacuum();
                lastVacuumTime.set(now);
            }
        } catch (Exception e) {
            log.error("VACUUM failed", e);
        }
    }
    
    /**
     * Manually trigger DLQ cleanup
     * @return number of records deleted
     */
    public int runCleanupNow() {
        int deleted = taskQueue.cleanupDlq(config.getDlqRetentionDays());
        totalCleanedRecords.addAndGet(deleted);
        lastCleanupTime.set(System.currentTimeMillis());
        return deleted;
    }
    
    /**
     * Manually trigger VACUUM
     */
    public void runVacuumNow() {
        taskQueue.vacuum();
        lastVacuumTime.set(System.currentTimeMillis());
    }
    
    /**
     * Get maintenance status for API
     */
    public MaintenanceStatus getStatus() {
        return new MaintenanceStatus(
            config.isEnabled(),
            config.getDlqRetentionDays(),
            config.getVacuumIntervalDays(),
            config.getMaxDatabaseSizeMB(),
            taskQueue.getDatabaseSizeBytes(),
            lastCleanupTime.get(),
            lastVacuumTime.get(),
            totalCleanedRecords.get()
        );
    }
    
    /**
     * Maintenance status snapshot for API responses
     */
    public static class MaintenanceStatus {
        private final boolean enabled;
        private final int dlqRetentionDays;
        private final int vacuumIntervalDays;
        private final int maxDatabaseSizeMB;
        private final long databaseSizeBytes;
        private final long lastCleanupTime;
        private final long lastVacuumTime;
        private final long totalCleanedRecords;
        
        public MaintenanceStatus(boolean enabled, int dlqRetentionDays, int vacuumIntervalDays,
                                  int maxDatabaseSizeMB, long databaseSizeBytes,
                                  long lastCleanupTime, long lastVacuumTime, long totalCleanedRecords) {
            this.enabled = enabled;
            this.dlqRetentionDays = dlqRetentionDays;
            this.vacuumIntervalDays = vacuumIntervalDays;
            this.maxDatabaseSizeMB = maxDatabaseSizeMB;
            this.databaseSizeBytes = databaseSizeBytes;
            this.lastCleanupTime = lastCleanupTime;
            this.lastVacuumTime = lastVacuumTime;
            this.totalCleanedRecords = totalCleanedRecords;
        }
        
        public boolean isEnabled() { return enabled; }
        public int getDlqRetentionDays() { return dlqRetentionDays; }
        public int getVacuumIntervalDays() { return vacuumIntervalDays; }
        public int getMaxDatabaseSizeMB() { return maxDatabaseSizeMB; }
        public long getDatabaseSizeBytes() { return databaseSizeBytes; }
        public long getDatabaseSizeMB() { return databaseSizeBytes / (1024 * 1024); }
        public long getLastCleanupTime() { return lastCleanupTime; }
        public long getLastVacuumTime() { return lastVacuumTime; }
        public long getTotalCleanedRecords() { return totalCleanedRecords; }
    }
}
