package com.taovip.nexus.syncer.model;

import java.io.Serializable;

/**
 * Represents a sync task in the queue
 */
public class SyncTask implements Serializable {
    private static final long serialVersionUID = 1L;
    
    private Long id;
    private String repositoryId;
    private String path;
    private long timestamp;
    private int retryCount;
    private long nextRetryTime;
    private String status;
    private String errorMessage;
    
    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_PROCESSING = "processing";
    public static final String STATUS_COMPLETED = "completed";
    public static final String STATUS_FAILED = "failed";
    
    public SyncTask() {}
    
    private SyncTask(Builder builder) {
        this.id = builder.id;
        this.repositoryId = builder.repositoryId;
        this.path = builder.path;
        this.timestamp = builder.timestamp;
        this.retryCount = builder.retryCount;
        this.nextRetryTime = builder.nextRetryTime;
        this.status = builder.status;
        this.errorMessage = builder.errorMessage;
    }
    
    public static Builder builder() {
        return new Builder();
    }
    
    // Getters and Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    
    public String getRepositoryId() { return repositoryId; }
    public void setRepositoryId(String repositoryId) { this.repositoryId = repositoryId; }
    
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    
    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
    
    public int getRetryCount() { return retryCount; }
    public void setRetryCount(int retryCount) { this.retryCount = retryCount; }
    
    public long getNextRetryTime() { return nextRetryTime; }
    public void setNextRetryTime(long nextRetryTime) { this.nextRetryTime = nextRetryTime; }
    
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    
    @Override
    public String toString() {
        return "SyncTask{" +
                "id=" + id +
                ", repositoryId='" + repositoryId + '\'' +
                ", path='" + path + '\'' +
                ", retryCount=" + retryCount +
                ", status='" + status + '\'' +
                '}';
    }
    
    public static class Builder {
        private Long id;
        private String repositoryId;
        private String path;
        private long timestamp;
        private int retryCount;
        private long nextRetryTime;
        private String status;
        private String errorMessage;
        
        public Builder id(Long id) { this.id = id; return this; }
        public Builder repositoryId(String repositoryId) { this.repositoryId = repositoryId; return this; }
        public Builder path(String path) { this.path = path; return this; }
        public Builder timestamp(long timestamp) { this.timestamp = timestamp; return this; }
        public Builder retryCount(int retryCount) { this.retryCount = retryCount; return this; }
        public Builder nextRetryTime(long nextRetryTime) { this.nextRetryTime = nextRetryTime; return this; }
        public Builder status(String status) { this.status = status; return this; }
        public Builder errorMessage(String errorMessage) { this.errorMessage = errorMessage; return this; }
        
        public SyncTask build() {
            return new SyncTask(this);
        }
    }
}
