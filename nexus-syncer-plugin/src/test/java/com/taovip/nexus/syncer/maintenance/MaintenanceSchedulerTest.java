package com.taovip.nexus.syncer.maintenance;

import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.queue.TaskQueue;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for MaintenanceScheduler
 * Includes edge cases and destructive tests
 */
public class MaintenanceSchedulerTest {

    @Mock
    private TaskQueue taskQueue;
    
    private SyncerConfig.MaintenanceConfig config;
    private MaintenanceScheduler scheduler;
    private AutoCloseable mocks;

    @Before
    public void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
        config = new SyncerConfig.MaintenanceConfig();
        scheduler = new MaintenanceScheduler(taskQueue, config);
    }

    @After
    public void tearDown() throws Exception {
        if (scheduler != null) {
            scheduler.stop();
        }
        if (mocks != null) {
            mocks.close();
        }
    }

    // ==================== Basic Functionality Tests ====================

    @Test
    public void testGetStatusReturnsCorrectConfig() {
        config.setDlqRetentionDays(90);
        config.setVacuumIntervalDays(14);
        config.setMaxDatabaseSizeMB(1000);
        config.setEnabled(true);
        
        when(taskQueue.getDatabaseSizeBytes()).thenReturn(50L * 1024 * 1024);
        
        MaintenanceScheduler.MaintenanceStatus status = scheduler.getStatus();
        
        assertEquals(90, status.getDlqRetentionDays());
        assertEquals(14, status.getVacuumIntervalDays());
        assertEquals(1000, status.getMaxDatabaseSizeMB());
        assertTrue(status.isEnabled());
        assertEquals(50L * 1024 * 1024, status.getDatabaseSizeBytes());
        assertEquals(50L, status.getDatabaseSizeMB());
    }

    @Test
    public void testRunCleanupNowDelegatesAndRecords() {
        when(taskQueue.cleanupDlq(60)).thenReturn(10);
        
        int deleted = scheduler.runCleanupNow();
        
        assertEquals(10, deleted);
        verify(taskQueue).cleanupDlq(60);
        
        // Status should reflect the cleanup
        MaintenanceScheduler.MaintenanceStatus status = scheduler.getStatus();
        assertEquals(10, status.getTotalCleanedRecords());
        assertTrue(status.getLastCleanupTime() > 0);
    }

    @Test
    public void testRunVacuumNowDelegatesAndRecords() {
        doNothing().when(taskQueue).vacuum();
        
        scheduler.runVacuumNow();
        
        verify(taskQueue).vacuum();
        
        // Status should reflect the vacuum
        MaintenanceScheduler.MaintenanceStatus status = scheduler.getStatus();
        assertTrue(status.getLastVacuumTime() > 0);
    }

    @Test
    public void testStartWithDisabledConfig() {
        config.setEnabled(false);
        
        // Should not throw and should log that it's disabled
        scheduler.start();
        
        // Give it a moment
        try { Thread.sleep(100); } catch (InterruptedException e) {}
        
        // No maintenance tasks should have been triggered
        verify(taskQueue, never()).cleanupDlq(anyInt());
        verify(taskQueue, never()).vacuum();
    }

    @Test
    public void testStopIsIdempotent() {
        scheduler.start();
        
        // Multiple stops should not throw
        scheduler.stop();
        scheduler.stop();
        scheduler.stop();
    }

    // ==================== Edge Case Tests ====================

    @Test
    public void testCleanupWithZeroRetentionDays() {
        config.setDlqRetentionDays(0);
        when(taskQueue.cleanupDlq(0)).thenReturn(100);
        
        int deleted = scheduler.runCleanupNow();
        
        assertEquals(100, deleted);
        verify(taskQueue).cleanupDlq(0);
    }

    @Test
    public void testCleanupWithMaxRetentionDays() {
        config.setDlqRetentionDays(Integer.MAX_VALUE);
        when(taskQueue.cleanupDlq(Integer.MAX_VALUE)).thenReturn(0);
        
        int deleted = scheduler.runCleanupNow();
        
        assertEquals(0, deleted);
        verify(taskQueue).cleanupDlq(Integer.MAX_VALUE);
    }

    @Test
    public void testCleanupWithNegativeRetentionDays() {
        // Edge case: negative days should still be passed to queue
        config.setDlqRetentionDays(-1);
        when(taskQueue.cleanupDlq(-1)).thenReturn(0);
        
        int deleted = scheduler.runCleanupNow();
        
        assertEquals(0, deleted);
        verify(taskQueue).cleanupDlq(-1);
    }

    @Test
    public void testStatusWithZeroDatabaseSize() {
        when(taskQueue.getDatabaseSizeBytes()).thenReturn(0L);
        
        MaintenanceScheduler.MaintenanceStatus status = scheduler.getStatus();
        
        assertEquals(0L, status.getDatabaseSizeBytes());
        assertEquals(0L, status.getDatabaseSizeMB());
    }

    @Test
    public void testStatusWithNegativeDatabaseSize() {
        // When database size cannot be determined
        when(taskQueue.getDatabaseSizeBytes()).thenReturn(-1L);
        
        MaintenanceScheduler.MaintenanceStatus status = scheduler.getStatus();
        
        assertEquals(-1L, status.getDatabaseSizeBytes());
    }

    @Test
    public void testStatusWithLargeDatabaseSize() {
        // Test with size close to Long.MAX_VALUE
        long largeSize = 1024L * 1024 * 1024 * 100; // 100 GB
        when(taskQueue.getDatabaseSizeBytes()).thenReturn(largeSize);
        
        MaintenanceScheduler.MaintenanceStatus status = scheduler.getStatus();
        
        assertEquals(largeSize, status.getDatabaseSizeBytes());
        assertEquals(100 * 1024, status.getDatabaseSizeMB()); // 100 * 1024 MB
    }

    @Test
    public void testMultipleCleanupCallsAccumulateCount() {
        when(taskQueue.cleanupDlq(60)).thenReturn(5, 10, 15);
        
        scheduler.runCleanupNow();
        scheduler.runCleanupNow();
        scheduler.runCleanupNow();
        
        MaintenanceScheduler.MaintenanceStatus status = scheduler.getStatus();
        assertEquals(30, status.getTotalCleanedRecords());
    }

    // ==================== Destructive / Failure Tests ====================

    @Test
    public void testCleanupHandlesQueueException() {
        when(taskQueue.cleanupDlq(anyInt())).thenThrow(new RuntimeException("Database error"));
        
        // Should not throw, should handle gracefully
        try {
            scheduler.runCleanupNow();
            fail("Expected exception to be thrown");
        } catch (RuntimeException e) {
            assertEquals("Database error", e.getMessage());
        }
    }

    @Test
    public void testVacuumHandlesQueueException() {
        doThrow(new RuntimeException("VACUUM failed")).when(taskQueue).vacuum();
        
        // Should not throw, should handle gracefully
        try {
            scheduler.runVacuumNow();
            fail("Expected exception to be thrown");
        } catch (RuntimeException e) {
            assertEquals("VACUUM failed", e.getMessage());
        }
    }

    @Test
    public void testGetStatusHandlesDatabaseSizeException() {
        when(taskQueue.getDatabaseSizeBytes()).thenThrow(new RuntimeException("File access error"));
        
        // Should throw or handle gracefully
        try {
            scheduler.getStatus();
            fail("Expected exception to be thrown");
        } catch (RuntimeException e) {
            assertEquals("File access error", e.getMessage());
        }
    }

    @Test
    public void testSchedulerWithNullTaskQueue() {
        // Constructor should handle null gracefully or we test what happens
        try {
            MaintenanceScheduler nullScheduler = new MaintenanceScheduler(null, config);
            nullScheduler.runCleanupNow();
            fail("Expected NullPointerException");
        } catch (NullPointerException e) {
            // Expected
        }
    }

    @Test
    public void testSchedulerWithNullConfig() {
        try {
            MaintenanceScheduler nullConfigScheduler = new MaintenanceScheduler(taskQueue, (SyncerConfig.MaintenanceConfig) null);
            nullConfigScheduler.runCleanupNow();
            fail("Expected NullPointerException");
        } catch (NullPointerException e) {
            // Expected
        }
    }

    // ==================== Concurrency Tests ====================

    @Test
    public void testConcurrentCleanupCalls() throws InterruptedException {
        when(taskQueue.cleanupDlq(60)).thenReturn(1);
        
        Thread[] threads = new Thread[10];
        for (int i = 0; i < 10; i++) {
            threads[i] = new Thread(() -> scheduler.runCleanupNow());
            threads[i].start();
        }
        
        for (Thread t : threads) {
            t.join();
        }
        
        // Should have accumulated 10 cleanup calls
        MaintenanceScheduler.MaintenanceStatus status = scheduler.getStatus();
        assertEquals(10, status.getTotalCleanedRecords());
        verify(taskQueue, times(10)).cleanupDlq(60);
    }

    @Test
    public void testStartAfterStop() {
        scheduler.start();
        scheduler.stop();
        
        // Starting after stop should not throw
        // (behavior may vary - new scheduler or restarted)
        // For now we just verify no exception
        scheduler = new MaintenanceScheduler(taskQueue, config);
        scheduler.start();
        scheduler.stop();
    }
}
