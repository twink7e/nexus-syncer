package com.taovip.nexus.syncer.rest;

import com.taovip.nexus.syncer.model.SyncTask;
import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.restlet.Context;
import org.restlet.data.Request;
import org.restlet.data.Response;
import org.restlet.data.Status;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SyncerDlqPlexusResourceTest {

    private SqliteTaskQueue queue;
    private File queueDir;

    @Before
    public void setUp() {
        queueDir = new File(System.getProperty("java.io.tmpdir"),
                "syncer-dlq-" + System.currentTimeMillis());
        queue = new SqliteTaskQueue(queueDir.getAbsolutePath());
        SqliteTaskQueue.setInstance(queue);
    }

    @After
    public void tearDown() {
        if (queue != null) {
            queue.close();
        }
        SqliteTaskQueue.setInstance(null);
        deleteDir(queueDir);
    }

    @Test
    public void testListEmptyDlq() throws Exception {
        SyncerDlqPlexusResource resource = new SyncerDlqPlexusResource();
        Request request = newRequest("http://localhost/service/local/syncer/dlq?limit=50");
        Response response = new Response(request);

        Object result = resource.get(new Context(), request, response, null);

        assertEquals(Status.SUCCESS_OK, response.getStatus());
        assertTrue(result.toString().contains("\"tasks\":[]"));
    }

    @Test
    public void testRetryAll() throws Exception {
        enqueueFailedTask("/path/to/a.jar");
        enqueueFailedTask("/path/to/b.jar");

        SyncerDlqPlexusResource resource = new SyncerDlqPlexusResource();
        Request request = newRequest("http://localhost/service/local/syncer/dlq/retry-all");
        Response response = new Response(request);

        Object result = resource.post(new Context(), request, response, null);

        assertEquals(Status.SUCCESS_OK, response.getStatus());
        assertTrue(result.toString().contains("\"retriedCount\":2"));
    }

    @Test
    public void testRetrySingle() throws Exception {
        SyncTask task = enqueueFailedTask("/path/to/retry.jar");

        SyncerDlqPlexusResource resource = new SyncerDlqPlexusResource();
        Request request = newRequest("http://localhost/service/local/syncer/dlq/" + task.getId() + "/retry");
        Response response = new Response(request);

        Object result = resource.post(new Context(), request, response, null);

        assertEquals(Status.SUCCESS_OK, response.getStatus());
        assertTrue(result.toString().contains("\"retried\":true"));
    }

    @Test
    public void testDeleteSingle() throws Exception {
        SyncTask task = enqueueFailedTask("/path/to/delete.jar");

        SyncerDlqPlexusResource resource = new SyncerDlqPlexusResource();
        Request request = newRequest("http://localhost/service/local/syncer/dlq/" + task.getId());
        Response response = new Response(request);

        resource.delete(new Context(), request, response);

        assertEquals(Status.SUCCESS_OK, response.getStatus());
    }

    private SyncTask enqueueFailedTask(String path) {
        SyncTask task = SyncTask.builder()
                .repositoryId("releases")
                .path(path)
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .nextRetryTime(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
        queue.enqueue(task);
        SyncTask polled = queue.poll();
        queue.moveToDlq(polled, "Boom");
        return polled;
    }

    private Request newRequest(String uri) {
        Request request = new Request();
        request.setResourceRef(uri);
        request.setOriginalRef(request.getResourceRef());
        return request;
    }

    private void deleteDir(File dir) {
        if (dir == null || !dir.exists()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    deleteDir(file);
                } else {
                    file.delete();
                }
            }
        }
        dir.delete();
    }
}
