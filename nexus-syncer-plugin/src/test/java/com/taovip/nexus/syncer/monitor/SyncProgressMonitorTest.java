package com.taovip.nexus.syncer.monitor;

import com.taovip.nexus.syncer.queue.TaskQueue;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for SyncProgressMonitor
 */
public class SyncProgressMonitorTest {

    @Mock
    private TaskQueue taskQueue;
    
    private SyncProgressMonitor monitor;
    private AutoCloseable mocks;
    
    @Before
    public void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
        monitor = new SyncProgressMonitor(taskQueue);
    }
    
    @After
    public void tearDown() throws Exception {
        monitor.stop();
        mocks.close();
    }
    
    @Test
    public void testGetStats() {
        // Given
        TaskQueue.QueueStats queueStats = new TaskQueue.QueueStats(10, 2, 5);
        when(taskQueue.getStats()).thenReturn(queueStats);
        
        // When
        SyncProgressMonitor.SyncStats stats = monitor.getStats();
        
        // Then
        assertNotNull(stats);
        assertEquals(10, stats.getPending());
        assertEquals(2, stats.getProcessing());
        assertEquals(5, stats.getDlq());
    }
    
    @Test
    public void testRecordSuccess() {
        // Given
        TaskQueue.QueueStats queueStats = new TaskQueue.QueueStats(0, 0, 0);
        when(taskQueue.getStats()).thenReturn(queueStats);
        
        // When
        monitor.recordSuccess();
        monitor.recordSuccess();
        monitor.recordSuccess();
        
        // Then
        SyncProgressMonitor.SyncStats stats = monitor.getStats();
        assertEquals(3, stats.getTotalSynced());
    }
    
    @Test
    public void testRecordFailure() {
        // Given
        TaskQueue.QueueStats queueStats = new TaskQueue.QueueStats(0, 0, 0);
        when(taskQueue.getStats()).thenReturn(queueStats);
        
        // When
        monitor.recordFailure();
        monitor.recordFailure();
        
        // Then
        SyncProgressMonitor.SyncStats stats = monitor.getStats();
        assertEquals(2, stats.getTotalFailed());
    }
    
    @Test
    public void testAvgPerSecond() {
        // Given
        TaskQueue.QueueStats queueStats = new TaskQueue.QueueStats(0, 0, 0);
        when(taskQueue.getStats()).thenReturn(queueStats);
        
        // Record some completions
        monitor.recordSuccess();
        
        // When
        SyncProgressMonitor.SyncStats stats = monitor.getStats();
        
        // Then - rate should be > 0
        assertTrue(stats.getAvgPerSecond() >= 0);
    }
    
    @Test
    public void testStartAndStop() {
        // Given
        TaskQueue.QueueStats queueStats = new TaskQueue.QueueStats(0, 0, 0);
        when(taskQueue.getStats()).thenReturn(queueStats);
        
        // When
        monitor.start(60);  // Start with 60s interval
        
        // Then - no exception
        monitor.stop();
    }
    
    @Test
    public void testStartDefaultInterval() {
        // Given
        TaskQueue.QueueStats queueStats = new TaskQueue.QueueStats(0, 0, 0);
        when(taskQueue.getStats()).thenReturn(queueStats);
        
        // When
        monitor.start();  // Default 30s interval
        
        // Then - no exception
        monitor.stop();
    }
    
    @Test
    public void testSyncStatsToString() {
        // Given
        TaskQueue.QueueStats queueStats = new TaskQueue.QueueStats(5, 2, 1);
        when(taskQueue.getStats()).thenReturn(queueStats);
        
        monitor.recordSuccess();
        monitor.recordSuccess();
        monitor.recordFailure();
        
        // When
        SyncProgressMonitor.SyncStats stats = monitor.getStats();
        String str = stats.toString();
        
        // Then
        assertNotNull(str);
        assertTrue(str.contains("pending=5"));
        assertTrue(str.contains("processing=2"));
        assertTrue(str.contains("synced=2"));
        assertTrue(str.contains("failed=1"));
        assertTrue(str.contains("dlq=1"));
    }
    
    @Test
    public void testAllStatsGetters() {
        // Given
        TaskQueue.QueueStats queueStats = new TaskQueue.QueueStats(10, 5, 2);
        when(taskQueue.getStats()).thenReturn(queueStats);
        
        monitor.recordSuccess();
        monitor.recordFailure();
        
        // When
        SyncProgressMonitor.SyncStats stats = monitor.getStats();
        
        // Then
        assertEquals(10, stats.getPending());
        assertEquals(5, stats.getProcessing());
        assertEquals(2, stats.getDlq());
        assertEquals(1, stats.getTotalSynced());
        assertEquals(1, stats.getTotalFailed());
        assertTrue(stats.getAvgPerSecond() >= 0);
    }
}
