package com.taovip.nexus.syncer.config;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

/**
 * Plugin configuration model
 */
public class SyncerConfig {
    
    private SourceConfig source = new SourceConfig();
    private List<TargetConfig> targets;
    private WorkerConfig worker = new WorkerConfig();
    private QueueConfig queue = new QueueConfig();
    
    // Cached set for fast lookup
    private transient Set<String> repositorySet;
    
    /**
     * Check if a repository should be synced
     */
    public boolean shouldSyncRepository(String repositoryId) {
        if (source == null || source.getRepositories() == null || source.getRepositories().isEmpty()) {
            return false;
        }
        if (repositorySet == null) {
            repositorySet = new HashSet<>(source.getRepositories());
        }
        return repositorySet.contains(repositoryId);
    }
    
    /**
     * Get the set of repository IDs to sync
     */
    public Set<String> getRepositorySet() {
        if (repositorySet == null && source != null && source.getRepositories() != null) {
            repositorySet = new HashSet<>(source.getRepositories());
        }
        return repositorySet != null ? repositorySet : new HashSet<>();
    }
    
    // Getters and Setters
    public SourceConfig getSource() { return source; }
    public void setSource(SourceConfig source) { 
        this.source = source; 
        this.repositorySet = null; // Reset cache
    }
    
    public List<TargetConfig> getTargets() { return targets; }
    public void setTargets(List<TargetConfig> targets) { this.targets = targets; }
    
    public WorkerConfig getWorker() { return worker; }
    public void setWorker(WorkerConfig worker) { this.worker = worker; }
    
    public QueueConfig getQueue() { return queue; }
    public void setQueue(QueueConfig queue) { this.queue = queue; }
    
    public static class SourceConfig {
        private String url;
        private List<String> repositories;
        
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        
        public List<String> getRepositories() { return repositories; }
        public void setRepositories(List<String> repositories) { this.repositories = repositories; }
    }
    
    public static class TargetConfig {
        private String name;
        private String url;
        private String repositoryId;  // Default target repository (fallback)
        private String username;
        private String password;
        private String format = "maven2";
        
        // Explicit mapping: source repo → target repo
        // Example: {"releases": "maven-releases", "snapshots": "maven-snapshots"}
        private Map<String, String> repositoryMapping;
        
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        
        public String getRepositoryId() { return repositoryId; }
        public void setRepositoryId(String repositoryId) { this.repositoryId = repositoryId; }
        
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        
        public String getFormat() { return format; }
        public void setFormat(String format) { this.format = format; }
        
        public Map<String, String> getRepositoryMapping() { return repositoryMapping; }
        public void setRepositoryMapping(Map<String, String> repositoryMapping) { 
            this.repositoryMapping = repositoryMapping; 
        }
        
        /**
         * Get target repository for a source repository
         * @param sourceRepo Source repository ID
         * @return Target repository ID, or null if not mapped
         */
        public String getTargetRepository(String sourceRepo) {
            if (repositoryMapping != null && repositoryMapping.containsKey(sourceRepo)) {
                return repositoryMapping.get(sourceRepo);
            }
            // Fallback to default repositoryId if no mapping
            return repositoryId;
        }
        
        /**
         * Check if source repository should sync to this target
         */
        public boolean shouldSync(String sourceRepo) {
            // If mapping defined, only sync mapped repos
            if (repositoryMapping != null && !repositoryMapping.isEmpty()) {
                return repositoryMapping.containsKey(sourceRepo);
            }
            // No mapping = sync all (legacy behavior)
            return true;
        }
    }
    
    public static class WorkerConfig {
        private int threads = 4;
        private int maxRetries = 5;
        private long retryBackoffMs = 1000;
        private int pollIntervalMs = 100;
        
        public int getThreads() { return threads; }
        public void setThreads(int threads) { this.threads = threads; }
        
        public int getMaxRetries() { return maxRetries; }
        public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
        
        public long getRetryBackoffMs() { return retryBackoffMs; }
        public void setRetryBackoffMs(long retryBackoffMs) { this.retryBackoffMs = retryBackoffMs; }
        
        public int getPollIntervalMs() { return pollIntervalMs; }
        public void setPollIntervalMs(int pollIntervalMs) { this.pollIntervalMs = pollIntervalMs; }
    }
    
    public static class QueueConfig {
        private String type = "sqlite";
        private String dbPath;
        
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        
        public String getDbPath() { return dbPath; }
        public void setDbPath(String dbPath) { this.dbPath = dbPath; }
    }
    
    /**
     * Maintenance configuration for automatic cleanup and database optimization
     */
    public static class MaintenanceConfig {
        /** DLQ record retention period in days (default: 60) */
        private int dlqRetentionDays = 60;
        
        /** VACUUM execution interval in days (default: 7) */
        private int vacuumIntervalDays = 7;
        
        /** Database size warning threshold in MB (default: 500) */
        private int maxDatabaseSizeMB = 500;
        
        /** Enable automatic maintenance (default: true) */
        private boolean enabled = true;
        
        public int getDlqRetentionDays() { return dlqRetentionDays; }
        public void setDlqRetentionDays(int dlqRetentionDays) { this.dlqRetentionDays = dlqRetentionDays; }
        
        public int getVacuumIntervalDays() { return vacuumIntervalDays; }
        public void setVacuumIntervalDays(int vacuumIntervalDays) { this.vacuumIntervalDays = vacuumIntervalDays; }
        
        public int getMaxDatabaseSizeMB() { return maxDatabaseSizeMB; }
        public void setMaxDatabaseSizeMB(int maxDatabaseSizeMB) { this.maxDatabaseSizeMB = maxDatabaseSizeMB; }
        
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }
    
    private MaintenanceConfig maintenance = new MaintenanceConfig();
    
    public MaintenanceConfig getMaintenance() { return maintenance; }
    public void setMaintenance(MaintenanceConfig maintenance) { this.maintenance = maintenance; }
}
