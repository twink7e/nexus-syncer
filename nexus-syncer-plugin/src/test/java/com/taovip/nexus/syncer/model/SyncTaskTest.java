package com.taovip.nexus.syncer.model;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Unit tests for SyncTask
 */
public class SyncTaskTest {

    @Test
    public void testBuilder() {
        SyncTask task = SyncTask.builder()
                .id(1L)
                .repositoryId("releases")
                .path("/com/example/lib/1.0/lib-1.0.jar")
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .nextRetryTime(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
        
        assertEquals(Long.valueOf(1L), task.getId());
        assertEquals("releases", task.getRepositoryId());
        assertEquals("/com/example/lib/1.0/lib-1.0.jar", task.getPath());
        assertEquals(0, task.getRetryCount());
        assertEquals(SyncTask.STATUS_PENDING, task.getStatus());
    }

    @Test
    public void testSetters() {
        SyncTask task = new SyncTask();
        task.setId(2L);
        task.setRepositoryId("snapshots");
        task.setPath("/path/to/artifact.jar");
        task.setTimestamp(12345L);
        task.setRetryCount(3);
        task.setNextRetryTime(67890L);
        task.setStatus(SyncTask.STATUS_PROCESSING);
        task.setErrorMessage("Test error");
        
        assertEquals(Long.valueOf(2L), task.getId());
        assertEquals("snapshots", task.getRepositoryId());
        assertEquals("/path/to/artifact.jar", task.getPath());
        assertEquals(12345L, task.getTimestamp());
        assertEquals(3, task.getRetryCount());
        assertEquals(67890L, task.getNextRetryTime());
        assertEquals(SyncTask.STATUS_PROCESSING, task.getStatus());
        assertEquals("Test error", task.getErrorMessage());
    }

    @Test
    public void testStatusConstants() {
        assertEquals("pending", SyncTask.STATUS_PENDING);
        assertEquals("processing", SyncTask.STATUS_PROCESSING);
        assertEquals("completed", SyncTask.STATUS_COMPLETED);
        assertEquals("failed", SyncTask.STATUS_FAILED);
    }

    @Test
    public void testToString() {
        SyncTask task = SyncTask.builder()
                .id(1L)
                .repositoryId("releases")
                .path("/path/to/file.jar")
                .retryCount(2)
                .status(SyncTask.STATUS_PENDING)
                .build();
        
        String str = task.toString();
        assertTrue(str.contains("releases"));
        assertTrue(str.contains("/path/to/file.jar"));
        assertTrue(str.contains("pending"));
    }

    @Test
    public void testDefaultConstructor() {
        SyncTask task = new SyncTask();
        assertNull(task.getId());
        assertNull(task.getRepositoryId());
        assertNull(task.getPath());
        assertEquals(0, task.getRetryCount());
    }
}
