package com.taovip.nexus.syncer.event;

import com.google.common.eventbus.AllowConcurrentEvents;
import com.google.common.eventbus.Subscribe;
import com.taovip.nexus.syncer.config.ConfigLoader;
import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.SyncTask;
import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import com.taovip.nexus.syncer.queue.TaskQueue;
import org.sonatype.nexus.events.EventSubscriber;
import org.sonatype.nexus.proxy.events.RepositoryItemEventStore;
import org.sonatype.nexus.proxy.maven.MavenRepository;
import org.sonatype.nexus.proxy.repository.HostedRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Named;
import javax.inject.Singleton;
import java.util.Collections;
import java.util.Set;

/**
 * Event listener for artifact storage events in Nexus 2.
 * 
 * Implements EventSubscriber interface so that Nexus's EventSubscriberHost 
 * can auto-discover and register this listener via Sisu dependency injection.
 */
@Named
@Singleton
public class SyncEventListener implements EventSubscriber {

    private static final Logger log = LoggerFactory.getLogger(SyncEventListener.class);

    private final TaskQueue taskQueue;
    private final SyncerConfig config;
    private final Set<String> monitoredRepositories;

    /**
     * Constructor used by Sisu dependency injection.
     */
    public SyncEventListener() {
        this.taskQueue = SqliteTaskQueue.getInstance();
        this.config = ConfigLoader.getInstance().getConfig();
        this.monitoredRepositories = config.getRepositorySet();
        log.info("SyncEventListener initialized by Sisu, monitoring repositories: {}", monitoredRepositories);
    }

    SyncEventListener(TaskQueue taskQueue, SyncerConfig config) {
        this.taskQueue = taskQueue;
        this.config = config;
        this.monitoredRepositories = config != null ? config.getRepositorySet() : java.util.Collections.emptySet();
    }
    
    /**
     * Handle artifact store events from Nexus EventBus.
     */
    @Subscribe
    @AllowConcurrentEvents
    public void onArtifactStored(RepositoryItemEventStore event) {
        try {
            String repoId = event.getRepository().getId();
            String path = normalizePath(event.getItem().getPath());
            
            log.debug("Event received: {} - {}", repoId, path);
            
            // Only process Maven repositories
            if (!(event.getRepository() instanceof MavenRepository)) {
                log.trace("Skipping: Not a MavenRepository");
                return;
            }
            
            // Only process hosted repositories (not proxy/group)
            // Use positive check for HostedRepository instead of negative check for ProxyRepository
            if (!(event.getRepository() instanceof HostedRepository)) {
                log.trace("Skipping: Not a HostedRepository (type={})", 
                    event.getRepository().getClass().getSimpleName());
                return;
            }
            
            // Only process monitored repositories
            if (!monitoredRepositories.isEmpty() && !monitoredRepositories.contains(repoId)) {
                log.trace("Skipping: Not in monitored repos");
                return;
            }
            
            // Only sync actual artifact files (not directories, metadata, etc.)
            if (!isArtifactPath(path)) {
                log.trace("Skipping: Not an artifact path ({})", path);
                return;
            }
            
            log.info("Queuing for sync: {} - {}", repoId, path);
            
            // Create sync task and enqueue
            SyncTask task = SyncTask.builder()
                .repositoryId(repoId)
                .path(path)
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
            
            taskQueue.enqueue(task);
            
        } catch (Exception e) {
            log.error("Error processing event", e);
        }
    }
    
    /**
     * Check if a path represents an actual Maven artifact (not metadata, checksums, etc.)
     */
    private boolean isArtifactPath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        
        // Skip directories
        if (path.endsWith("/")) {
            return false;
        }
        
        // Skip Maven metadata files
        if (path.contains("maven-metadata.xml")) {
            return false;
        }
        
        // Skip checksum files
        if (path.endsWith(".md5") || path.endsWith(".sha1") || path.endsWith(".sha256") || path.endsWith(".sha512")) {
            return false;
        }
        
        // Skip .asc signature files
        if (path.endsWith(".asc")) {
            return false;
        }
        
        // Accept common artifact extensions
        return path.endsWith(".jar") || path.endsWith(".war") || path.endsWith(".pom") ||
               path.endsWith(".ear") || path.endsWith(".zip") || path.endsWith(".tar.gz") ||
               path.endsWith(".aar") || path.endsWith(".apk") || path.endsWith(".txt");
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
}
