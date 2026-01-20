package com.taovip.nexus.syncer.config;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Unit tests for SyncerConfig including MaintenanceConfig
 * Includes edge cases and boundary tests
 */
public class SyncerConfigTest {

    // ==================== MaintenanceConfig Tests ====================

    @Test
    public void testMaintenanceConfigDefaults() {
        SyncerConfig.MaintenanceConfig config = new SyncerConfig.MaintenanceConfig();
        
        assertEquals(60, config.getDlqRetentionDays());
        assertEquals(7, config.getVacuumIntervalDays());
        assertEquals(500, config.getMaxDatabaseSizeMB());
        assertTrue(config.isEnabled());
    }

    @Test
    public void testMaintenanceConfigSetters() {
        SyncerConfig.MaintenanceConfig config = new SyncerConfig.MaintenanceConfig();
        
        config.setDlqRetentionDays(90);
        config.setVacuumIntervalDays(14);
        config.setMaxDatabaseSizeMB(1000);
        config.setEnabled(false);
        
        assertEquals(90, config.getDlqRetentionDays());
        assertEquals(14, config.getVacuumIntervalDays());
        assertEquals(1000, config.getMaxDatabaseSizeMB());
        assertFalse(config.isEnabled());
    }

    @Test
    public void testMaintenanceConfigZeroValues() {
        SyncerConfig.MaintenanceConfig config = new SyncerConfig.MaintenanceConfig();
        
        config.setDlqRetentionDays(0);
        config.setVacuumIntervalDays(0);
        config.setMaxDatabaseSizeMB(0);
        
        assertEquals(0, config.getDlqRetentionDays());
        assertEquals(0, config.getVacuumIntervalDays());
        assertEquals(0, config.getMaxDatabaseSizeMB());
    }

    @Test
    public void testMaintenanceConfigNegativeValues() {
        SyncerConfig.MaintenanceConfig config = new SyncerConfig.MaintenanceConfig();
        
        config.setDlqRetentionDays(-1);
        config.setVacuumIntervalDays(-1);
        config.setMaxDatabaseSizeMB(-1);
        
        assertEquals(-1, config.getDlqRetentionDays());
        assertEquals(-1, config.getVacuumIntervalDays());
        assertEquals(-1, config.getMaxDatabaseSizeMB());
    }

    @Test
    public void testMaintenanceConfigMaxValues() {
        SyncerConfig.MaintenanceConfig config = new SyncerConfig.MaintenanceConfig();
        
        config.setDlqRetentionDays(Integer.MAX_VALUE);
        config.setVacuumIntervalDays(Integer.MAX_VALUE);
        config.setMaxDatabaseSizeMB(Integer.MAX_VALUE);
        
        assertEquals(Integer.MAX_VALUE, config.getDlqRetentionDays());
        assertEquals(Integer.MAX_VALUE, config.getVacuumIntervalDays());
        assertEquals(Integer.MAX_VALUE, config.getMaxDatabaseSizeMB());
    }

    // ==================== SyncerConfig Integration Tests ====================

    @Test
    public void testSyncerConfigHasMaintenanceConfig() {
        SyncerConfig config = new SyncerConfig();
        
        assertNotNull(config.getMaintenance());
        // Check defaults
        assertEquals(60, config.getMaintenance().getDlqRetentionDays());
    }

    @Test
    public void testSyncerConfigSetMaintenance() {
        SyncerConfig config = new SyncerConfig();
        SyncerConfig.MaintenanceConfig maintenance = new SyncerConfig.MaintenanceConfig();
        maintenance.setDlqRetentionDays(30);
        
        config.setMaintenance(maintenance);
        
        assertEquals(30, config.getMaintenance().getDlqRetentionDays());
    }

    // ==================== SourceConfig Tests ====================

    @Test
    public void testSourceConfigDefaults() {
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        
        assertNull(source.getUrl());
        assertNull(source.getRepositories());
    }

    @Test
    public void testSourceConfigSetters() {
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        
        source.setUrl("http://nexus:8081");
        source.setRepositories(Arrays.asList("releases", "snapshots"));
        
        assertEquals("http://nexus:8081", source.getUrl());
        assertEquals(2, source.getRepositories().size());
    }

    // ==================== TargetConfig Tests ====================

    @Test
    public void testTargetConfigDefaults() {
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        
        assertEquals("maven2", target.getFormat());
    }

    @Test
    public void testTargetConfigGetTargetRepository() {
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setRepositoryId("default-repo");
        
        // Without mapping, should return fallback
        assertEquals("default-repo", target.getTargetRepository("releases"));
        
        // With mapping
        Map<String, String> mapping = new HashMap<>();
        mapping.put("releases", "maven-releases");
        target.setRepositoryMapping(mapping);
        
        assertEquals("maven-releases", target.getTargetRepository("releases"));
        assertEquals("default-repo", target.getTargetRepository("snapshots")); // Not in mapping
    }

    @Test
    public void testTargetConfigShouldSync() {
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        
        // Without mapping, should sync all
        assertTrue(target.shouldSync("releases"));
        assertTrue(target.shouldSync("snapshots"));
        
        // With mapping, only sync mapped repos
        Map<String, String> mapping = new HashMap<>();
        mapping.put("releases", "maven-releases");
        target.setRepositoryMapping(mapping);
        
        assertTrue(target.shouldSync("releases"));
        assertFalse(target.shouldSync("snapshots"));
    }

    @Test
    public void testTargetConfigWithEmptyMapping() {
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setRepositoryMapping(new HashMap<>());
        
        // Empty mapping should sync all (legacy behavior)
        assertTrue(target.shouldSync("releases"));
    }

    // ==================== WorkerConfig Tests ====================

    @Test
    public void testWorkerConfigDefaults() {
        SyncerConfig.WorkerConfig worker = new SyncerConfig.WorkerConfig();
        
        assertEquals(4, worker.getThreads());
        assertEquals(5, worker.getMaxRetries());
        assertEquals(1000, worker.getRetryBackoffMs());
        assertEquals(100, worker.getPollIntervalMs());
    }

    @Test
    public void testWorkerConfigSetters() {
        SyncerConfig.WorkerConfig worker = new SyncerConfig.WorkerConfig();
        
        worker.setThreads(8);
        worker.setMaxRetries(10);
        worker.setRetryBackoffMs(2000);
        worker.setPollIntervalMs(50);
        
        assertEquals(8, worker.getThreads());
        assertEquals(10, worker.getMaxRetries());
        assertEquals(2000, worker.getRetryBackoffMs());
        assertEquals(50, worker.getPollIntervalMs());
    }

    @Test
    public void testWorkerConfigZeroValues() {
        SyncerConfig.WorkerConfig worker = new SyncerConfig.WorkerConfig();
        
        worker.setThreads(0);
        worker.setMaxRetries(0);
        worker.setRetryBackoffMs(0);
        worker.setPollIntervalMs(0);
        
        assertEquals(0, worker.getThreads());
        assertEquals(0, worker.getMaxRetries());
        assertEquals(0, worker.getRetryBackoffMs());
        assertEquals(0, worker.getPollIntervalMs());
    }

    // ==================== QueueConfig Tests ====================

    @Test
    public void testQueueConfigDefaults() {
        SyncerConfig.QueueConfig queue = new SyncerConfig.QueueConfig();
        
        assertEquals("sqlite", queue.getType());
        assertNull(queue.getDbPath());
    }

    @Test
    public void testQueueConfigSetters() {
        SyncerConfig.QueueConfig queue = new SyncerConfig.QueueConfig();
        
        queue.setType("memory");
        queue.setDbPath("/tmp/test.db");
        
        assertEquals("memory", queue.getType());
        assertEquals("/tmp/test.db", queue.getDbPath());
    }

    // ==================== SyncerConfig shouldSyncRepository Tests ====================

    @Test
    public void testShouldSyncRepositoryWithNullSource() {
        SyncerConfig config = new SyncerConfig();
        config.setSource(null);
        
        assertFalse(config.shouldSyncRepository("releases"));
    }

    @Test
    public void testShouldSyncRepositoryWithNullRepositories() {
        SyncerConfig config = new SyncerConfig();
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        source.setRepositories(null);
        config.setSource(source);
        
        assertFalse(config.shouldSyncRepository("releases"));
    }

    @Test
    public void testShouldSyncRepositoryWithEmptyRepositories() {
        SyncerConfig config = new SyncerConfig();
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        source.setRepositories(Arrays.asList());
        config.setSource(source);
        
        assertFalse(config.shouldSyncRepository("releases"));
    }

    @Test
    public void testShouldSyncRepositoryWithValidRepositories() {
        SyncerConfig config = new SyncerConfig();
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        source.setRepositories(Arrays.asList("releases", "snapshots"));
        config.setSource(source);
        
        assertTrue(config.shouldSyncRepository("releases"));
        assertTrue(config.shouldSyncRepository("snapshots"));
        assertFalse(config.shouldSyncRepository("thirdparty"));
    }

    @Test
    public void testGetRepositorySetCaching() {
        SyncerConfig config = new SyncerConfig();
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        source.setRepositories(Arrays.asList("releases", "snapshots"));
        config.setSource(source);
        
        // First call creates cache
        assertEquals(2, config.getRepositorySet().size());
        
        // Second call should return same cached set
        assertEquals(2, config.getRepositorySet().size());
    }

    @Test
    public void testSetSourceResetsCache() {
        SyncerConfig config = new SyncerConfig();
        SyncerConfig.SourceConfig source1 = new SyncerConfig.SourceConfig();
        source1.setRepositories(Arrays.asList("releases"));
        config.setSource(source1);
        
        assertTrue(config.shouldSyncRepository("releases"));
        
        // Set new source
        SyncerConfig.SourceConfig source2 = new SyncerConfig.SourceConfig();
        source2.setRepositories(Arrays.asList("snapshots"));
        config.setSource(source2);
        
        assertFalse(config.shouldSyncRepository("releases"));
        assertTrue(config.shouldSyncRepository("snapshots"));
    }
}
