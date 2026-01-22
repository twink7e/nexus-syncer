package com.taovip.nexus.syncer.worker;

import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.MavenArtifact;
import com.taovip.nexus.syncer.model.SyncTask;
import com.taovip.nexus.syncer.queue.TaskQueue;
import com.taovip.nexus.syncer.monitor.SyncProgressMonitor;
import com.taovip.nexus.syncer.sync.Nexus3HttpClient;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for SyncWorker
 */
public class SyncWorkerTest {

    @Mock
    private TaskQueue taskQueue;
    
    @Mock
    private Nexus3HttpClient httpClient;
    
    @Mock
    private SyncProgressMonitor progressMonitor;
    
    private SyncerConfig config;
    private SyncWorker syncWorker;
    private AutoCloseable mocks;
    
    @Before
    public void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
        
        config = new SyncerConfig();
        config.getWorker().setThreads(2);
        config.getWorker().setMaxRetries(3);
        config.getWorker().setRetryBackoffMs(100);
        config.getWorker().setPollIntervalMs(50);
        
        // Set up target
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setName("test-target");
        target.setUrl("http://test-nexus3:8081");
        target.setRepositoryId("releases");
        target.setUsername("admin");
        target.setPassword("test-password");
        config.setTargets(Arrays.asList(target));
        
        syncWorker = new SyncWorker(taskQueue, httpClient, config, progressMonitor);
    }
    
    @After
    public void tearDown() throws Exception {
        syncWorker.stop();
        mocks.close();
    }
    
    @Test
    public void testStartAndStop() {
        // Given
        when(taskQueue.poll()).thenReturn(null);
        
        // When
        syncWorker.start();
        
        // Then - should be running
        // Wait a bit for threads to start
        try { Thread.sleep(100); } catch (InterruptedException e) {}
        
        // Stop
        syncWorker.stop();
        
        // Verify httpClient was closed
        verify(httpClient).close();
    }
    
    @Test
    public void testProcessTaskSuccess() throws Exception {
        // Given
        SyncTask task = SyncTask.builder()
            .id(1L)
            .repositoryId("releases")
            .path("/com/example/test/1.0/test-1.0.jar")
            .timestamp(System.currentTimeMillis())
            .retryCount(0)
            .status("processing")
            .build();
        
        byte[] content = "test content".getBytes();
        SyncWorker.ArtifactContentProvider provider = (repoId, path) -> content;
        syncWorker.setContentProvider(provider);
        
        when(taskQueue.poll()).thenReturn(task).thenReturn(null);
        when(httpClient.pushMavenArtifact(any(), any(), anyString())).thenReturn(true);
        
        // When
        syncWorker.start();
        Thread.sleep(200);
        syncWorker.stop();
        
        // Then
        verify(taskQueue).complete(task);
        verify(progressMonitor).recordSuccess(eq(task.getId()), eq(task.getRepositoryId()), eq(task.getPath()), anyList());
    }
    
    @Test
    public void testProcessTaskFailureWithRetry() throws Exception {
        // Given
        SyncTask task = SyncTask.builder()
            .id(1L)
            .repositoryId("releases")
            .path("/com/example/test/1.0/test-1.0.jar")
            .timestamp(System.currentTimeMillis())
            .retryCount(0)
            .status("processing")
            .build();
        
        byte[] content = "test content".getBytes();
        SyncWorker.ArtifactContentProvider provider = (repoId, path) -> content;
        syncWorker.setContentProvider(provider);
        
        when(taskQueue.poll()).thenReturn(task).thenReturn(null);
        when(httpClient.pushMavenArtifact(any(), any(), anyString())).thenReturn(false);
        
        // When
        syncWorker.start();
        Thread.sleep(200);
        syncWorker.stop();
        
        // Then - should requeue with incremented retry count
        ArgumentCaptor<SyncTask> captor = ArgumentCaptor.forClass(SyncTask.class);
        verify(taskQueue).requeue(captor.capture());
        
        SyncTask requeuedTask = captor.getValue();
        assertEquals(1, requeuedTask.getRetryCount());
        assertTrue(requeuedTask.getNextRetryTime() > System.currentTimeMillis() - 1000);
    }
    
    @Test
    public void testProcessTaskMaxRetriesExceeded() throws Exception {
        // Given - task already at max retries
        SyncTask task = SyncTask.builder()
            .id(1L)
            .repositoryId("releases")
            .path("/com/example/test/1.0/test-1.0.jar")
            .timestamp(System.currentTimeMillis())
            .retryCount(3)  // Already at max
            .status("processing")
            .build();
        
        byte[] content = "test content".getBytes();
        SyncWorker.ArtifactContentProvider provider = (repoId, path) -> content;
        syncWorker.setContentProvider(provider);
        
        when(taskQueue.poll()).thenReturn(task).thenReturn(null);
        when(httpClient.pushMavenArtifact(any(), any(), anyString())).thenReturn(false);
        
        // When
        syncWorker.start();
        Thread.sleep(200);
        syncWorker.stop();
        
        // Then - should move to DLQ
        verify(taskQueue).moveToDlq(eq(task), anyString());
        verify(progressMonitor).recordFailure();
    }
    
    @Test
    public void testProcessTaskNoContent() throws Exception {
        // Given - content provider returns null
        SyncTask task = SyncTask.builder()
            .id(1L)
            .repositoryId("releases")
            .path("/com/example/test/1.0/test-1.0.jar")
            .timestamp(System.currentTimeMillis())
            .retryCount(0)
            .status("processing")
            .build();
        
        SyncWorker.ArtifactContentProvider provider = (repoId, path) -> null;
        syncWorker.setContentProvider(provider);
        
        when(taskQueue.poll()).thenReturn(task).thenReturn(null);
        
        // When
        syncWorker.start();
        Thread.sleep(200);
        syncWorker.stop();
        
        // Then - should handle failure
        verify(taskQueue).requeue(any());
    }
    
    @Test
    public void testInvalidArtifactPath() throws Exception {
        // Given - invalid path that can't be parsed
        SyncTask task = SyncTask.builder()
            .id(1L)
            .repositoryId("releases")
            .path("/invalid")  // Too short to parse
            .timestamp(System.currentTimeMillis())
            .retryCount(0)
            .status("processing")
            .build();
        
        when(taskQueue.poll()).thenReturn(task).thenReturn(null);
        
        // When
        syncWorker.start();
        Thread.sleep(200);
        syncWorker.stop();
        
        // Then - should complete (skip) the invalid task
        verify(taskQueue).complete(task);
    }
    
    @Test
    public void testMultipleThreadsProcessing() throws Exception {
        // Given - multiple tasks
        AtomicInteger taskCount = new AtomicInteger(0);
        
        when(taskQueue.poll()).thenAnswer(inv -> {
            int count = taskCount.incrementAndGet();
            if (count <= 4) {
                return SyncTask.builder()
                    .id((long) count)
                    .repositoryId("releases")
                    .path("/com/example/test/" + count + ".0/test-" + count + ".0.jar")
                    .timestamp(System.currentTimeMillis())
                    .retryCount(0)
                    .status("processing")
                    .build();
            }
            return null;
        });
        
        byte[] content = "test content".getBytes();
        syncWorker.setContentProvider((repoId, path) -> content);
        when(httpClient.pushMavenArtifact(any(), any(), anyString())).thenReturn(true);
        
        // When
        syncWorker.start();
        Thread.sleep(500);
        syncWorker.stop();
        
        // Then - should have processed multiple tasks
        verify(taskQueue, atLeast(2)).complete(any());
    }
}
