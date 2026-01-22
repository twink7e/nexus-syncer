package com.taovip.nexus.syncer.worker;

import com.taovip.nexus.syncer.config.ConfigLoader;
import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.MavenArtifact;
import com.taovip.nexus.syncer.model.SyncTask;
import com.taovip.nexus.syncer.monitor.SyncProgressMonitor;
import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import com.taovip.nexus.syncer.queue.TaskQueue;
import com.taovip.nexus.syncer.storage.RepositoryRegistryHolder;
import com.taovip.nexus.syncer.sync.Nexus3HttpClient;
import org.sonatype.nexus.proxy.LocalStorageException;
import org.sonatype.nexus.proxy.NoSuchRepositoryException;
import org.sonatype.nexus.proxy.ResourceStoreRequest;
import org.sonatype.nexus.proxy.registry.RepositoryRegistry;
import org.sonatype.nexus.proxy.repository.Repository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Named;
import javax.inject.Singleton;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Worker that polls tasks from the queue and syncs artifacts to Nexus 3.
 * Supports configurable thread count and exponential backoff retry.
 * 
 * Uses static singleton pattern for compatibility with Nexus 2's Sisu/Guice system.
 */
@Singleton
@Named
public class SyncWorker {

    private static final Logger log = LoggerFactory.getLogger(SyncWorker.class);
    
    // Maximum artifact size to prevent OOM (100 MB)
    private static final long MAX_ARTIFACT_SIZE_BYTES = 100 * 1024 * 1024;
    
    // Static singleton instance
    private static volatile SyncWorker INSTANCE;
    
    private final TaskQueue taskQueue;
    private final Nexus3HttpClient httpClient;
    private final SyncerConfig config;
    private final SyncProgressMonitor progressMonitor;
    
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ExecutorService executor;
    
    // Artifact content provider interface - to be implemented for Nexus 2 integration
    private ArtifactContentProvider contentProvider;
    
    /**
     * Get the singleton instance (lazy initialization)
     */
    public static SyncWorker getInstance() {
        if (INSTANCE == null) {
            synchronized (SyncWorker.class) {
                if (INSTANCE == null) {
                    INSTANCE = new SyncWorker();
                }
            }
        }
        return INSTANCE;
    }
    
    /**
     * Default constructor - uses singleton instances for dependencies
     */
    public SyncWorker() {
        this.taskQueue = SqliteTaskQueue.getInstance();
        this.httpClient = Nexus3HttpClient.getInstance();
        this.config = ConfigLoader.getInstance().getConfig();
        this.progressMonitor = SyncProgressMonitor.getInstance();
    }
    
    // Constructor for testing
    public SyncWorker(TaskQueue taskQueue, Nexus3HttpClient httpClient, 
                      SyncerConfig config, SyncProgressMonitor progressMonitor) {
        this.taskQueue = taskQueue;
        this.httpClient = httpClient;
        this.config = config;
        this.progressMonitor = progressMonitor;
    }
    
    /**
     * Set the content provider for reading artifact bytes from Nexus 2
     */
    public void setContentProvider(ArtifactContentProvider contentProvider) {
        this.contentProvider = contentProvider;
    }
    
    /**
     * Start the sync workers
     */
    public void start() {
        if (running.compareAndSet(false, true)) {
            int threads = config.getWorker().getThreads();
            executor = Executors.newFixedThreadPool(threads, r -> {
                Thread t = new Thread(r, "sync-worker");
                t.setDaemon(true);
                return t;
            });
            
            for (int i = 0; i < threads; i++) {
                executor.submit(this::workerLoop);
            }
            
            log.info("Started {} sync worker threads", threads);
        }
    }
    
    /**
     * Stop the sync workers gracefully
     */
    public void stop() {
        if (running.compareAndSet(true, false)) {
            log.info("Stopping sync workers...");
            executor.shutdown();
            try {
                if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
            
            httpClient.close();
            log.info("Sync workers stopped");
        }
    }
    
    /**
     * Main worker loop - poll and process tasks
     */
    private void workerLoop() {
        long pollInterval = config.getWorker().getPollIntervalMs();
        
        while (running.get()) {
            try {
                SyncTask task = taskQueue.poll();
                
                if (task != null) {
                    processTask(task);
                } else {
                    // No task available, wait before polling again
                    Thread.sleep(pollInterval);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.error("Error in worker loop", e);
            }
        }
    }
    
    /**
     * Process a single sync task
     */
    private void processTask(SyncTask task) {
        String path = normalizePath(task.getPath());
        String repoId = task.getRepositoryId();

        if (task.getPath() != null && !task.getPath().equals(path)) {
            log.debug("Normalized task path: {} -> {}", task.getPath(), path);
            task.setPath(path);
        }
        
        log.info(">>> Processing task: {} - {}", repoId, path);
        
        try {
            // Parse artifact from path
            MavenArtifact artifact = MavenArtifact.fromPath(repoId, path);
            
            if (artifact == null) {
                log.warn("Could not parse artifact from path: {}", path);
                taskQueue.complete(task);
                return;
            }
            
            // Load artifact content
            byte[] content = loadArtifactContent(repoId, path);
            if (content == null) {
                log.warn("Could not load artifact content: {}", path);
                handleFailure(task, "Artifact content not found");
                return;
            }
            
            // Check artifact size to prevent OOM
            if (content.length > MAX_ARTIFACT_SIZE_BYTES) {
                log.warn("Artifact too large ({} bytes, max {} bytes), skipping: {}", 
                    content.length, MAX_ARTIFACT_SIZE_BYTES, path);
                handleFailure(task, "Artifact too large: " + content.length + " bytes");
                return;
            }
            artifact.setContent(content);
            
            // Load POM content if this is not a POM
            if (!"pom".equals(artifact.getExtension())) {
                String pomPath = path.replaceAll("\\.[^.]+$", ".pom");
                byte[] pomContent = loadArtifactContent(repoId, pomPath);
                if (pomContent != null) {
                    artifact.setPomContent(pomContent);
                }
            }
            
            // Push to all matching targets
            log.info(">>> Targets configured: {}", config.getTargets() != null ? config.getTargets().size() : 0);
            boolean allSuccess = true;
            List<String> targetLabels = new ArrayList<>();
            for (SyncerConfig.TargetConfig target : config.getTargets()) {
                // Check if repository matches target
                if (shouldSyncToTarget(repoId, target)) {
                    String targetRepoId = getTargetRepository(repoId, target);
                    targetLabels.add(formatTargetLabel(target, targetRepoId));
                    log.info(">>> Syncing {} -> {} (target: {})", repoId, targetRepoId, target.getName());
                    boolean success = httpClient.pushMavenArtifact(target, artifact, targetRepoId);
                    if (!success) {
                        allSuccess = false;
                    }
                }
            }
            
            if (allSuccess) {
                taskQueue.complete(task);
                if (progressMonitor != null) {
                    progressMonitor.recordSuccess(task.getId(), repoId, path, targetLabels);
                }
                log.info("Synced: {}/{}", repoId, path);
            } else {
                handleFailure(task, "Push to one or more targets failed");
            }
            
        } catch (Exception e) {
            log.error("Error processing task: {}", path, e);
            handleFailure(task, e.getMessage());
        }
    }
    
    /**
     * Handle a failed sync attempt with retry logic
     */
    private void handleFailure(SyncTask task, String errorMessage) {
        int maxRetries = config.getWorker().getMaxRetries();
        int currentRetry = task.getRetryCount();
        
        if (currentRetry < maxRetries) {
            // Exponential backoff: 1s, 2s, 4s, 8s, 16s...
            long backoff = config.getWorker().getRetryBackoffMs() * (1L << currentRetry);
            long nextRetryTime = System.currentTimeMillis() + backoff;
            
            task.setRetryCount(currentRetry + 1);
            task.setNextRetryTime(nextRetryTime);
            taskQueue.requeue(task);
            
            log.warn("Task failed, will retry in {}ms (attempt {}/{}): {}", 
                backoff, currentRetry + 1, maxRetries, task.getPath());
        } else {
            // Max retries exceeded, move to DLQ
            taskQueue.moveToDlq(task, errorMessage);
            if (progressMonitor != null) {
                progressMonitor.recordFailure();
            }
            log.error("Task moved to DLQ after {} retries: {}", maxRetries, task.getPath());
        }
    }
    
    /**
     * Load artifact content from storage
     */
    private byte[] loadArtifactContent(String repoId, String path) {
        // Use content provider if available (for custom integrations)
        if (contentProvider != null) {
            return contentProvider.getContent(repoId, path);
        }
        
        // Read directly from Nexus 2 repository storage
        String normalizedPath = normalizePath(path);
        if (normalizedPath == null) {
            return null;
        }
        String requestPath = normalizedPath.startsWith("/") ? normalizedPath : "/" + normalizedPath;

        File resolvedFile = resolveLocalStorageFile(repoId, requestPath);
        if (resolvedFile != null && resolvedFile.isFile()) {
            try {
                log.debug("Loading artifact from resolved storage: {}", resolvedFile.getAbsolutePath());
                return Files.readAllBytes(resolvedFile.toPath());
            } catch (IOException e) {
                log.warn("Could not read artifact from resolved storage: {}", resolvedFile.getAbsolutePath(), e);
            }
        }

        // Fallback to default storage location: ${nexus.work}/storage/{repoId}/{path}
        String storageRoot = getStorageRoot();
        String storagePath = storageRoot + "/" + repoId + requestPath;
        
        try {
            File file = new File(storagePath);
            if (file.exists() && file.isFile()) {
                log.debug("Loading artifact from storage: {}", storagePath);
                return Files.readAllBytes(file.toPath());
            } else {
                log.debug("Artifact not found at: {}", storagePath);
            }
        } catch (IOException e) {
            log.warn("Could not read artifact from storage: {}", storagePath, e);
        }
        
        // Fallback: try alternative path format
        String altStoragePath = storageRoot + "/" + repoId + "/" + requestPath.substring(1);
        try {
            File file = new File(altStoragePath);
            if (file.exists() && file.isFile()) {
                log.debug("Loading artifact from alt storage: {}", altStoragePath);
                return Files.readAllBytes(file.toPath());
            }
        } catch (IOException e) {
            log.debug("Alt path also failed: {}", altStoragePath);
        }
        
        return null;
    }

    private String getStorageRoot() {
        String workDir = ConfigLoader.getInstance().getWorkDir();
        return workDir + "/storage";
    }

    private String formatTargetLabel(SyncerConfig.TargetConfig target, String targetRepoId) {
        if (target == null) {
            return targetRepoId != null ? targetRepoId : "target";
        }
        String base = target.getName();
        if (base == null || base.trim().isEmpty()) {
            base = target.getUrl();
        }
        if (base == null || base.trim().isEmpty()) {
            base = "target";
        }
        if (targetRepoId == null || targetRepoId.trim().isEmpty()) {
            return base;
        }
        return base + "/" + targetRepoId;
    }

    private File resolveLocalStorageFile(String repoId, String requestPath) {
        RepositoryRegistry registry = RepositoryRegistryHolder.getRepositoryRegistry();
        if (registry == null) {
            return null;
        }

        try {
            Repository repository = registry.getRepository(repoId);
            ResourceStoreRequest request = new ResourceStoreRequest(requestPath);
            URL url = repository.getLocalStorage().getAbsoluteUrlFromBase(repository, request);
            if (url == null || !"file".equalsIgnoreCase(url.getProtocol())) {
                return null;
            }
            return fileFromUrl(url);
        } catch (NoSuchRepositoryException e) {
            log.warn("Repository not found while resolving storage path: {}", repoId);
        } catch (LocalStorageException e) {
            log.warn("Failed to resolve local storage path for {}{}", repoId, requestPath, e);
        }
        return null;
    }

    private File fileFromUrl(URL url) {
        try {
            URI uri = url.toURI();
            return new File(uri);
        } catch (URISyntaxException e) {
            return new File(url.getPath());
        }
    }
    
    /**
     * Check if repository should sync to target
     * Uses explicit repository mapping if configured
     */
    private boolean shouldSyncToTarget(String repoId, SyncerConfig.TargetConfig target) {
        return target.shouldSync(repoId);
    }
    
    /**
     * Get target repository ID for a source repository
     */
    private String getTargetRepository(String sourceRepoId, SyncerConfig.TargetConfig target) {
        return target.getTargetRepository(sourceRepoId);
    }

    private String normalizePath(String path) {
        if (path == null) {
            return null;
        }
        String normalized = path.replace('\\', '/');
        while (normalized.contains("//")) {
            normalized = normalized.replace("//", "/");
        }
        return normalized;
    }
    
    /**
     * Interface for providing artifact content from Nexus 2 storage
     */
    public interface ArtifactContentProvider {
        /**
         * Get artifact content bytes
         * @param repositoryId Repository ID
         * @param path Artifact path
         * @return Content bytes or null if not found
         */
        byte[] getContent(String repositoryId, String path);
    }
}
