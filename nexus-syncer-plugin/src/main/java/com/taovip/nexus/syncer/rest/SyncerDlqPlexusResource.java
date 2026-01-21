package com.taovip.nexus.syncer.rest;

import com.taovip.nexus.syncer.model.SyncTask;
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

/**
 * REST resource for dead letter queue management.
 *
 * Endpoints:
 * - GET /syncer/dlq?limit=50
 * - POST /syncer/dlq/{id}/retry
 * - POST /syncer/dlq/retry-all
 * - DELETE /syncer/dlq/{id}
 * - DELETE /syncer/dlq
 */
@Named("syncerDlq")
@Singleton
public class SyncerDlqPlexusResource extends AbstractPlexusResource {

    private static final Logger log = LoggerFactory.getLogger(SyncerDlqPlexusResource.class);
    public static final String RESOURCE_URI = "/syncer/dlq";
    private static final int DEFAULT_LIMIT = 50;

    public SyncerDlqPlexusResource() {
        setModifiable(true);
    }

    @Override
    public String getResourceUri() {
        return RESOURCE_URI;
    }

    @Override
    public PathProtectionDescriptor getResourceProtection() {
        return new PathProtectionDescriptor(RESOURCE_URI, "authcBasic");
    }

    @Override
    public Object getPayloadInstance() {
        return null;
    }

    @Override
    public Object get(Context context, Request request, Response response, Variant variant)
            throws ResourceException {
        String suffix = trimSlashes(getPathSuffix(request));
        if (!suffix.isEmpty()) {
            return respondJson(response, Status.CLIENT_ERROR_NOT_FOUND,
                    "{\"error\":\"Unknown DLQ endpoint\"}");
        }

        TaskQueue taskQueue = SqliteTaskQueue.getInstance();
        int limit = parseLimit(request);
        List<SyncTask> tasks = limit == 0 ? java.util.Collections.emptyList() : taskQueue.getDlqTasks(limit);
        String json = buildDlqListJson(tasks);
        response.setStatus(Status.SUCCESS_OK);
        response.setEntity(new StringRepresentation(json, MediaType.APPLICATION_JSON));
        return json;
    }

    @Override
    public Object post(Context context, Request request, Response response, Object payload)
            throws ResourceException {
        String suffix = trimSlashes(getPathSuffix(request));
        TaskQueue taskQueue = SqliteTaskQueue.getInstance();

        if ("retry-all".equals(suffix)) {
            int retried = retryAll(taskQueue);
            String json = "{\"retriedCount\":" + retried + "}";
            response.setStatus(Status.SUCCESS_OK);
            response.setEntity(new StringRepresentation(json, MediaType.APPLICATION_JSON));
            return json;
        }

        if (suffix.endsWith("/retry")) {
            String idPart = suffix.substring(0, suffix.length() - "/retry".length());
            Long taskId = parseTaskId(idPart);
            if (taskId == null) {
                return respondJson(response, Status.CLIENT_ERROR_BAD_REQUEST,
                        "{\"error\":\"Invalid task id\"}");
            }
            boolean retried = taskQueue.retryFromDlq(taskId);
            if (!retried) {
                return respondJson(response, Status.CLIENT_ERROR_NOT_FOUND,
                        "{\"error\":\"Task not found\"}");
            }
            String json = "{\"retried\":true}";
            response.setStatus(Status.SUCCESS_OK);
            response.setEntity(new StringRepresentation(json, MediaType.APPLICATION_JSON));
            return json;
        }

        return respondJson(response, Status.CLIENT_ERROR_NOT_FOUND,
                "{\"error\":\"Unknown DLQ action\"}");
    }

    @Override
    public void delete(Context context, Request request, Response response) throws ResourceException {
        String suffix = trimSlashes(getPathSuffix(request));
        TaskQueue taskQueue = SqliteTaskQueue.getInstance();

        if (suffix.isEmpty()) {
            int deleted = taskQueue.clearDlq();
            String json = "{\"deletedCount\":" + deleted + "}";
            respondJson(response, Status.SUCCESS_OK, json);
            return;
        }

        Long taskId = parseTaskId(suffix);
        if (taskId == null) {
            respondJson(response, Status.CLIENT_ERROR_BAD_REQUEST,
                    "{\"error\":\"Invalid task id\"}");
            return;
        }
        boolean deleted = taskQueue.deleteFromDlq(taskId);
        if (!deleted) {
            respondJson(response, Status.CLIENT_ERROR_NOT_FOUND,
                    "{\"error\":\"Task not found\"}");
            return;
        }

        respondJson(response, Status.SUCCESS_OK, "{\"deleted\":true}");
    }

    private int retryAll(TaskQueue taskQueue) {
        int retried = 0;
        for (SyncTask task : taskQueue.getDlqTasks(Integer.MAX_VALUE)) {
            Long id = task.getId();
            if (id != null && taskQueue.retryFromDlq(id)) {
                retried++;
            }
        }
        log.info("Retried {} DLQ tasks", retried);
        return retried;
    }

    private int parseLimit(Request request) {
        String limitValue = request.getResourceRef().getQueryAsForm().getFirstValue("limit");
        if (limitValue == null || limitValue.trim().isEmpty()) {
            return DEFAULT_LIMIT;
        }
        try {
            return Math.max(0, Integer.parseInt(limitValue.trim()));
        } catch (NumberFormatException e) {
            return DEFAULT_LIMIT;
        }
    }

    private String buildDlqListJson(List<SyncTask> tasks) {
        StringBuilder json = new StringBuilder(256);
        json.append("{\"tasks\":[");
        for (int i = 0; i < tasks.size(); i++) {
            SyncTask task = tasks.get(i);
            json.append('{')
                .append("\"id\":").append(task.getId() != null ? task.getId() : "null").append(',')
                .append("\"repositoryId\":\"").append(escapeJson(task.getRepositoryId())).append("\",")
                .append("\"path\":\"").append(escapeJson(task.getPath())).append("\",")
                .append("\"errorMessage\":")
                .append(task.getErrorMessage() == null ? "null" : "\"" + escapeJson(task.getErrorMessage()) + "\"")
                .append(',')
                .append("\"timestamp\":").append(task.getTimestamp()).append(',')
                .append("\"retryCount\":").append(task.getRetryCount())
                .append('}');
            if (i < tasks.size() - 1) {
                json.append(',');
            }
        }
        json.append("],\"count\":").append(tasks.size()).append('}');
        return json.toString();
    }

    private String getPathSuffix(Request request) {
        String path = request.getOriginalRef() != null
                ? request.getOriginalRef().getPath()
                : request.getResourceRef().getPath();
        int idx = path.indexOf(RESOURCE_URI);
        if (idx < 0) {
            return "";
        }
        return path.substring(idx + RESOURCE_URI.length());
    }

    private String trimSlashes(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String trimmed = value;
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private Long parseTaskId(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Object respondJson(Response response, Status status, String body) {
        response.setStatus(status);
        response.setEntity(new StringRepresentation(body, MediaType.APPLICATION_JSON));
        return body;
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
