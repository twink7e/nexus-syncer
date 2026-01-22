package com.taovip.nexus.syncer.rest;

import com.taovip.nexus.syncer.monitor.SyncProgressMonitor;
import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import com.taovip.nexus.syncer.queue.TaskQueue;
import org.restlet.Context;
import org.restlet.data.MediaType;
import org.restlet.data.Request;
import org.restlet.data.Response;
import org.restlet.data.Status;
import org.restlet.resource.StringRepresentation;
import org.restlet.resource.ResourceException;
import org.restlet.resource.Variant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonatype.plexus.rest.resource.AbstractPlexusResource;
import org.sonatype.plexus.rest.resource.PathProtectionDescriptor;

import javax.inject.Named;
import javax.inject.Singleton;
import java.util.List;
import java.util.Locale;

/**
 * REST resource for getting syncer status.
 * Returns JSON with queue status and sync metrics.
 */
@Named("syncerStatus")
@Singleton
public class SyncerStatusPlexusResource extends AbstractPlexusResource {
    
    private static final Logger log = LoggerFactory.getLogger(SyncerStatusPlexusResource.class);
    
    public static final String RESOURCE_URI = "/syncer/status";
    
    private static final long startTime = System.currentTimeMillis();
    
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
        
        TaskQueue taskQueue = SqliteTaskQueue.getInstance();
        TaskQueue.QueueStats queueStats = taskQueue.getStats();
        SyncProgressMonitor.SyncStats stats = SyncProgressMonitor.getInstance().getStats();
        List<SyncProgressMonitor.SyncSuccess> recentSuccesses = SyncProgressMonitor.getInstance().getRecentSuccesses();
        
        long pending = queueStats.getPending();
        long processing = queueStats.getProcessing();
        long dlq = queueStats.getDlq();
        long synced = stats.getTotalSynced();
        long failed = stats.getTotalFailed();
        
        // Calculate progress
        long total = pending + processing + dlq + synced;
        double progress = total > 0 ? (double) synced / total * 100 : 0;
        
        // Calculate rate (per minute)
        double ratePerMinute = stats.getAvgPerSecond() * 60.0;
        double etaMinutes = ratePerMinute > 0 ? (pending + processing) / ratePerMinute : -1;
        long uptimeSeconds = (System.currentTimeMillis() - startTime) / 1000;
        long dbSizeBytes = taskQueue.getDatabaseSizeBytes();
        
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
        String json = buildStatusJson(pending, processing, dlq, synced, failed, progress,
                ratePerMinute, etaMinutes, status, uptimeSeconds, dbSizeBytes, recentSuccesses);
        response.setStatus(Status.SUCCESS_OK);
        response.setEntity(new StringRepresentation(json, MediaType.APPLICATION_JSON));
        return json;
    }

    private String buildStatusJson(long pending, long processing, long dlq, long synced, long failed,
                                   double progress, double ratePerMinute, double etaMinutes,
                                   String status, long uptimeSeconds, long dbSizeBytes,
                                   List<SyncProgressMonitor.SyncSuccess> recentSuccesses) {
        StringBuilder json = new StringBuilder(512);
        json.append('{')
            .append("\"pending\":").append(pending).append(',')
            .append("\"processing\":").append(processing).append(',')
            .append("\"dlq\":").append(dlq).append(',')
            .append("\"totalSynced\":").append(synced).append(',')
            .append("\"totalFailed\":").append(failed).append(',')
            .append("\"progress\":").append(formatDouble(progress)).append(',')
            .append("\"ratePerMinute\":").append(formatDouble(ratePerMinute)).append(',')
            .append("\"etaMinutes\":").append(etaMinutes >= 0 ? formatDouble(etaMinutes) : "null").append(',')
            .append("\"status\":\"").append(escapeJson(status)).append("\",")
            .append("\"uptimeSeconds\":").append(uptimeSeconds).append(',')
            .append("\"dbSizeBytes\":").append(dbSizeBytes).append(',')
            .append("\"recentSuccesses\":").append(buildRecentSuccessesJson(recentSuccesses))
            .append('}');
        return json.toString();
    }

    private String buildRecentSuccessesJson(List<SyncProgressMonitor.SyncSuccess> recentSuccesses) {
        if (recentSuccesses == null || recentSuccesses.isEmpty()) {
            return "[]";
        }

        StringBuilder json = new StringBuilder(256);
        json.append('[');
        int count = 0;
        for (SyncProgressMonitor.SyncSuccess success : recentSuccesses) {
            if (success == null) {
                continue;
            }
            if (count >= 30) {
                break;
            }
            if (count > 0) {
                json.append(',');
            }
            json.append('{')
                .append("\"id\":").append(success.getId() != null ? success.getId() : "null").append(',')
                .append("\"repositoryId\":\"").append(escapeJson(success.getRepositoryId())).append("\",")
                .append("\"path\":\"").append(escapeJson(success.getPath())).append("\",")
                .append("\"targets\":\"").append(escapeJson(success.getTargets())).append("\",")
                .append("\"timestamp\":").append(success.getTimestamp()).append(',')
                .append("\"groupId\":\"").append(escapeJson(success.getGroupId())).append("\",")
                .append("\"artifactId\":\"").append(escapeJson(success.getArtifactId())).append("\",")
                .append("\"version\":\"").append(escapeJson(success.getVersion())).append("\",")
                .append("\"classifier\":\"").append(escapeJson(success.getClassifier())).append("\",")
                .append("\"extension\":\"").append(escapeJson(success.getExtension())).append("\"")
                .append('}');
            count++;
        }
        json.append(']');
        return json.toString();
    }

    private String formatDouble(double value) {
        return String.format(Locale.US, "%.1f", value);
    }

    private String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
