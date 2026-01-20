package com.taovip.nexus.syncer.queue;

import com.taovip.nexus.syncer.model.SyncTask;

import java.util.List;

/**
 * Task queue interface for persisting sync tasks
 */
public interface TaskQueue {
    
    /**
     * Add a task to the queue
     */
    void enqueue(SyncTask task);
    
    /**
     * Get and lock the next pending task
     */
    SyncTask poll();
    
    /**
     * Mark a task as completed and remove it
     */
    void complete(SyncTask task);
    
    /**
     * Re-queue a task for retry
     */
    void requeue(SyncTask task);
    
    /**
     * Move a task to the dead letter queue
     */
    void moveToDlq(SyncTask task, String errorMessage);
    
    /**
     * Get queue statistics
     */
    QueueStats getStats();
    
    /**
     * Get pending tasks count
     */
    int getPendingCount();
    
    /**
     * Get dead letter queue contents
     */
    List<SyncTask> getDlqTasks(int limit);
    
    /**
     * Retry a task from DLQ - move it back to main queue
     * @param taskId the task ID in DLQ
     * @return true if successful
     */
    boolean retryFromDlq(long taskId);
    
    /**
     * Delete a task from DLQ
     * @param taskId the task ID in DLQ
     * @return true if successful
     */
    boolean deleteFromDlq(long taskId);
    
    /**
     * Clear all tasks from DLQ
     * @return number of tasks deleted
     */
    int clearDlq();
    
    /**
     * Cleanup DLQ by removing records older than specified days
     * @param retentionDays number of days to keep
     * @return number of records deleted
     */
    default int cleanupDlq(int retentionDays) { return 0; }
    
    /**
     * Get database file size in bytes
     * @return size in bytes, or -1 if not applicable
     */
    default long getDatabaseSizeBytes() { return -1; }
    
    /**
     * Perform database optimization (VACUUM for SQLite)
     */
    default void vacuum() {}
    
    /**
     * Close and release resources
     */
    void close();
    
    /**
     * Queue statistics
     */
    class QueueStats {
        private int pending;
        private int processing;
        private int completed;
        private int failed;
        private int dlq;
        
        public QueueStats() {}
        
        public QueueStats(int pending, int processing, int dlq) {
            this.pending = pending;
            this.processing = processing;
            this.dlq = dlq;
        }
        
        public int getPending() { return pending; }
        public void setPending(int pending) { this.pending = pending; }
        
        public int getProcessing() { return processing; }
        public void setProcessing(int processing) { this.processing = processing; }
        
        public int getCompleted() { return completed; }
        public void setCompleted(int completed) { this.completed = completed; }
        
        public int getFailed() { return failed; }
        public void setFailed(int failed) { this.failed = failed; }
        
        public int getDlq() { return dlq; }
        public void setDlq(int dlq) { this.dlq = dlq; }
    }
}
