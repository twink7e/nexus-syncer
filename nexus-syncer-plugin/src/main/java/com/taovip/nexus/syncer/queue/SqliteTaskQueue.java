package com.taovip.nexus.syncer.queue;

import com.taovip.nexus.syncer.config.ConfigLoader;
import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.SyncTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Named;
import javax.inject.Singleton;
import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * File-based persistent task queue using pure Java serialization.
 * 
 * Uses static singleton pattern for compatibility with Nexus 2's Sisu/Guice system.
 * Access via SqliteTaskQueue.getInstance()
 * 
 * This implementation uses ConcurrentLinkedQueue for in-memory operations and
 * periodically persists to disk for crash recovery. No external database drivers needed.
 */
@Singleton
@Named
public class SqliteTaskQueue implements TaskQueue {

    private static final Logger log = LoggerFactory.getLogger(SqliteTaskQueue.class);
    private static final String QUEUE_FILE = "sync_queue.dat";
    private static final String DLQ_FILE = "dlq.dat";
    private static final long POLL_LOG_INTERVAL_MS = 60_000L;

    // Static singleton instance
    private static volatile SqliteTaskQueue INSTANCE;
    
    private final String queueDir;
    private final ConcurrentLinkedQueue<SyncTask> queue = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<SyncTask> processingQueue = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<SyncTask> dlq = new ConcurrentLinkedQueue<>();
    private final AtomicInteger idCounter = new AtomicInteger(0);
    private long lastPollLogTime = 0L;
    
    // Track for persistence
    private volatile boolean dirty = false;

    /**
     * Get the singleton instance (lazy initialization)
     */
    public static SqliteTaskQueue getInstance() {
        if (INSTANCE == null) {
            synchronized (SqliteTaskQueue.class) {
                if (INSTANCE == null) {
                    INSTANCE = new SqliteTaskQueue();
                }
            }
        }
        return INSTANCE;
    }
    
    /**
     * Set a custom instance (for testing)
     */
    public static void setInstance(SqliteTaskQueue instance) {
        INSTANCE = instance;
    }

    /**
     * Default constructor - uses ConfigLoader.getInstance() for configuration
     */
    public SqliteTaskQueue() {
        SyncerConfig config = ConfigLoader.getInstance().getConfig();
        SyncerConfig.QueueConfig queueConfig = config != null ? config.getQueue() : null;
        String configuredPath = queueConfig != null ? queueConfig.getDbPath() : null;
        String defaultQueueDir = ConfigLoader.getInstance().getWorkDir() + "/syncer";
        
        if (configuredPath != null) {
            // Extract directory from path
            File f = new File(configuredPath);
            this.queueDir = f.getParent() != null ? f.getParent() : defaultQueueDir;
        } else {
            this.queueDir = defaultQueueDir;
        }
        
        initQueue();
    }
    
    // Constructor for testing
    public SqliteTaskQueue(String queueDir) {
        this.queueDir = queueDir;
        initQueue();
    }

    private void initQueue() {
        try {
            // Ensure directory exists
            File dir = new File(queueDir);
            if (!dir.exists()) {
                dir.mkdirs();
            }
            
            log.info("Initializing file-based queue at: {}", queueDir);
            
            // Load existing queue from disk
            loadQueue();
            loadDlq();
            
            // Start background persistence thread
            startPersistenceThread();
            
            log.info("File-based queue initialized successfully. Pending: {}, DLQ: {}", 
                queue.size(), dlq.size());
        } catch (Exception e) {
            log.error("Failed to initialize file-based queue", e);
            throw new RuntimeException(e);
        }
    }
    
    private void startPersistenceThread() {
        Thread persistThread = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(5000); // Persist every 5 seconds
                    if (dirty) {
                        persistQueue();
                        persistDlq();
                        dirty = false;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    log.warn("Error persisting queue: {}", e.getMessage());
                }
            }
        }, "queue-persist");
        persistThread.setDaemon(true);
        persistThread.start();
    }

    @SuppressWarnings("unchecked")
    private void loadQueue() {
        File file = new File(queueDir, QUEUE_FILE);
        if (file.exists()) {
            try (ObjectInputStream ois = new ObjectInputStream(new FileInputStream(file))) {
                List<SyncTask> tasks = (List<SyncTask>) ois.readObject();
                queue.addAll(tasks);
                // Update ID counter
                for (SyncTask task : tasks) {
                    if (task.getId() != null && task.getId() > idCounter.get()) {
                        idCounter.set(task.getId().intValue());
                    }
                }
                log.info("Loaded {} tasks from queue file", tasks.size());
            } catch (Exception e) {
                log.warn("Could not load queue file: {}", e.getMessage());
            }
        }
    }
    
    @SuppressWarnings("unchecked")
    private void loadDlq() {
        File file = new File(queueDir, DLQ_FILE);
        if (file.exists()) {
            try (ObjectInputStream ois = new ObjectInputStream(new FileInputStream(file))) {
                List<SyncTask> tasks = (List<SyncTask>) ois.readObject();
                dlq.addAll(tasks);
                log.info("Loaded {} tasks from DLQ file", tasks.size());
            } catch (Exception e) {
                log.warn("Could not load DLQ file: {}", e.getMessage());
            }
        }
    }
    
    private synchronized void persistQueue() {
        File file = new File(queueDir, QUEUE_FILE);
        try (ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(file))) {
            List<SyncTask> allTasks = new ArrayList<>();
            allTasks.addAll(queue);
            allTasks.addAll(processingQueue);
            oos.writeObject(allTasks);
        } catch (Exception e) {
            log.warn("Could not persist queue file: {}", e.getMessage());
        }
    }
    
    private synchronized void persistDlq() {
        File file = new File(queueDir, DLQ_FILE);
        try (ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(file))) {
            oos.writeObject(new ArrayList<>(dlq));
        } catch (Exception e) {
            log.warn("Could not persist DLQ file: {}", e.getMessage());
        }
    }

    @Override
    public synchronized void enqueue(SyncTask task) {
        if (task == null || task.getPath() == null) {
            throw new IllegalArgumentException("Task path is required");
        }
        task.setId((long) idCounter.incrementAndGet());
        task.setStatus(SyncTask.STATUS_PENDING);
        queue.add(task);
        dirty = true;
        log.debug("Enqueued task: {} - {}", task.getRepositoryId(), task.getPath());
    }

    @Override
    public synchronized SyncTask poll() {
        // First, check for tasks that are ready to retry
        long now = System.currentTimeMillis();

        if (now - lastPollLogTime >= POLL_LOG_INTERVAL_MS) {
            log.info(">>> poll() idle. Queue size: {}, Processing size: {}", queue.size(), processingQueue.size());
            lastPollLogTime = now;
        }
        
        for (SyncTask task : queue) {
            if (task.getNextRetryTime() <= now) {
                queue.remove(task);
                task.setStatus(SyncTask.STATUS_PROCESSING);
                processingQueue.add(task);
                dirty = true;
                log.info(">>> poll() returning task: {}", task.getPath());
                return task;
            }
        }
        return null;
    }

    @Override
    public synchronized void complete(SyncTask task) {
        processingQueue.remove(task);
        dirty = true;
        log.debug("Completed task: {}", task.getPath());
    }

    @Override
    public synchronized void requeue(SyncTask task) {
        if (task == null || task.getId() == null || task.getId() <= 0) {
            return;
        }
        processingQueue.remove(task);
        task.setStatus(SyncTask.STATUS_PENDING);
        queue.add(task);
        dirty = true;
        log.debug("Requeued task: {} (retry {})", task.getPath(), task.getRetryCount());
    }

    @Override
    public synchronized void moveToDlq(SyncTask task, String errorMessage) {
        processingQueue.remove(task);
        task.setErrorMessage(errorMessage);
        task.setStatus(SyncTask.STATUS_FAILED);
        dlq.add(task);
        dirty = true;
        log.warn("Moved to DLQ: {} - {}", task.getPath(), errorMessage);
    }

    @Override
    public QueueStats getStats() {
        return new QueueStats(queue.size(), processingQueue.size(), dlq.size());
    }
    
    @Override
    public int getPendingCount() {
        return queue.size();
    }

    @Override
    public List<SyncTask> getDlqTasks(int limit) {
        if (limit <= 0) {
            return new ArrayList<>();
        }
        List<SyncTask> list = new ArrayList<>(dlq);
        return list.subList(0, Math.min(limit, list.size()));
    }

    @Override
    public synchronized boolean retryFromDlq(long taskId) {
        for (SyncTask task : dlq) {
            if (task.getId() != null && task.getId() == taskId) {
                dlq.remove(task);
                task.setRetryCount(0);
                task.setNextRetryTime(0);
                task.setStatus(SyncTask.STATUS_PENDING);
                task.setErrorMessage(null);
                queue.add(task);
                dirty = true;
                log.info("Retrying DLQ task: {}", task.getPath());
                return true;
            }
        }
        return false;
    }

    @Override
    public synchronized boolean deleteFromDlq(long taskId) {
        for (SyncTask task : dlq) {
            if (task.getId() != null && task.getId() == taskId) {
                dlq.remove(task);
                dirty = true;
                log.info("Deleted DLQ task: {}", task.getPath());
                return true;
            }
        }
        return false;
    }

    @Override
    public synchronized int clearDlq() {
        int count = dlq.size();
        dlq.clear();
        dirty = true;
        log.info("Cleared {} DLQ tasks", count);
        return count;
    }
    
    @Override
    public synchronized int cleanupDlq(int retentionDays) {
        long cutoff = System.currentTimeMillis() - (retentionDays * 24L * 60 * 60 * 1000);
        int removed = 0;
        for (SyncTask task : new ArrayList<>(dlq)) {
            if (task.getTimestamp() < cutoff) {
                dlq.remove(task);
                removed++;
            }
        }
        if (removed > 0) {
            dirty = true;
            log.info("Cleaned up {} old DLQ tasks (older than {} days)", removed, retentionDays);
        }
        return removed;
    }

    @Override
    public long getDatabaseSizeBytes() {
        File queueFile = new File(queueDir, QUEUE_FILE);
        File dlqFile = new File(queueDir, DLQ_FILE);
        if (dirty || !queueFile.exists() || !dlqFile.exists()) {
            persistQueue();
            persistDlq();
            dirty = false;
        }
        long size = 0;
        if (queueFile.exists()) size += queueFile.length();
        if (dlqFile.exists()) size += dlqFile.length();
        return size;
    }

    @Override
    public void vacuum() {
        // Force immediate persistence
        try {
            persistQueue();
            persistDlq();
            log.info("Queue data persisted to disk");
        } catch (Exception e) {
            log.warn("Error during vacuum/persist: {}", e.getMessage());
        }
    }

    @Override
    public void close() {
        try {
            persistQueue();
            persistDlq();
            log.info("Queue closed and persisted");
        } catch (Exception e) {
            log.warn("Error closing queue: {}", e.getMessage());
        }
    }
}
