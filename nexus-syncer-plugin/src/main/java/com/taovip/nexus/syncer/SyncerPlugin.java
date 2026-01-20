package com.taovip.nexus.syncer;

import com.taovip.nexus.syncer.worker.SyncWorker;

import org.eclipse.sisu.EagerSingleton;
import org.jetbrains.annotations.NonNls;
import org.sonatype.nexus.plugin.PluginIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Named;

/**
 * Nexus Syncer Plugin entry point.
 * 
 * This class is the main entry point for the Nexus 2 plugin. It:
 * - Extends PluginIdentity to register with Nexus
 * - Uses @EagerSingleton to ensure initialization at startup
 * - Starts the sync worker
 * 
 * Note: SyncEventListener implements EventSubscriber and is auto-registered
 * by Nexus's EventSubscriberHost during startup. We don't need to touch it here.
 */
@Named
@EagerSingleton
public class SyncerPlugin extends PluginIdentity {

    private static final Logger log = LoggerFactory.getLogger(SyncerPlugin.class);

    /**
     * Prefix for ID-like things.
     */
    @NonNls
    public static final String ID_PREFIX = "syncer";

    /**
     * Expected groupId for plugin artifact.
     */
    @NonNls
    public static final String GROUP_ID = "com.taovip.nexus";

    /**
     * Expected artifactId for plugin artifact.
     */
    @NonNls
    public static final String ARTIFACT_ID = "nexus-" + ID_PREFIX + "-plugin";

    public SyncerPlugin() throws Exception {
        super(GROUP_ID, ARTIFACT_ID);
        
        log.info("Initializing Nexus Syncer Plugin...");
        
        try {
            // Start the sync worker
            // SyncEventListener is auto-discovered and registered by EventSubscriberHost
            SyncWorker syncWorker = SyncWorker.getInstance();
            syncWorker.start();
            log.info("Started SyncWorker");
            
            log.info("Nexus Syncer Plugin initialized successfully");
            log.info("SyncEventListener will be auto-registered by EventSubscriberHost");
        } catch (Exception e) {
            log.error("Failed to initialize SyncerPlugin", e);
        }
    }
}
