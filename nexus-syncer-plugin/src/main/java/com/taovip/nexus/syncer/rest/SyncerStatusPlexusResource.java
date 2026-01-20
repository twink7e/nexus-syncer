package com.taovip.nexus.syncer.rest;

import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import com.taovip.nexus.syncer.queue.TaskQueue;
import org.restlet.Context;
import org.restlet.data.Request;
import org.restlet.data.Response;
import org.restlet.resource.ResourceException;
import org.restlet.resource.Variant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonatype.plexus.rest.resource.AbstractPlexusResource;
import org.sonatype.plexus.rest.resource.PathProtectionDescriptor;

import javax.inject.Named;
import javax.inject.Singleton;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * REST resource for getting syncer status.
 * Returns JSON with queue status and sync metrics.
 */
@Named("syncerStatus")
@Singleton
public class SyncerStatusPlexusResource extends AbstractPlexusResource {
    
    private static final Logger log = LoggerFactory.getLogger(SyncerStatusPlexusResource.class);
    
    public static final String RESOURCE_URI = "/syncer/status";
    
    // Static counters for synced/failed tracking (updated by SyncWorker)
    private static final AtomicLong totalSynced = new AtomicLong(0);
    private static final AtomicLong totalFailed = new AtomicLong(0);
    private static final long startTime = System.currentTimeMillis();
    
    // Static methods to update counters (called by SyncWorker)
    public static void incrementSynced() {
        totalSynced.incrementAndGet();
    }
    
    public static void incrementFailed() {
        totalFailed.incrementAndGet();
    }
    
    public SyncerStatusPlexusResource() {
        // This resource is read-only (GET only)
        setModifiable(false);
    }
    
    @Override
    public String getResourceUri() {
        return RESOURCE_URI;
    }
    
    @Override
    public PathProtectionDescriptor getResourceProtection() {
        // Allow authenticated users to access this endpoint
        return new PathProtectionDescriptor(RESOURCE_URI, "authcBasic");
    }
    
    @Override
    public Object getPayloadInstance() {
        // GET only, no payload needed
        return null;
    }
    
    @Override
    public Object get(Context context, Request request, Response response, Variant variant) 
            throws ResourceException {
        log.debug("Getting syncer status");
        
        // Get queue stats from actual TaskQueue instance
        TaskQueue taskQueue = SqliteTaskQueue.getInstance();
        TaskQueue.QueueStats stats = taskQueue.getStats();
        
        long pending = stats.getPending();
        long processing = stats.getProcessing();
        long dlq = stats.getDlq();
        long synced = totalSynced.get();
        long failed = totalFailed.get();
        
        // Calculate progress
        long total = pending + processing + synced;
        double progress = total > 0 ? (double) synced / total * 100 : 0;
        
        // Calculate rate (per minute)
        long elapsed = (System.currentTimeMillis() - startTime) / 1000;
        double rate = elapsed > 0 ? (double) synced / elapsed * 60 : 0;
        
        // Determine overall status
        String status;
        if (pending > 0 || processing > 0) {
            status = "syncing";
        } else if (dlq > 0) {
            status = "has_errors";
        } else {
            status = "idle";
        }
        
        // Build response
        Map<String, Object> result = new HashMap<>();
        result.put("pending", pending);
        result.put("processing", processing);
        result.put("dlq", dlq);
        result.put("totalSynced", synced);
        result.put("totalFailed", failed);
        result.put("progress", Math.round(progress * 10) / 10.0);
        result.put("ratePerMinute", Math.round(rate * 10) / 10.0);
        result.put("status", status);
        
        return result;
    }
}
