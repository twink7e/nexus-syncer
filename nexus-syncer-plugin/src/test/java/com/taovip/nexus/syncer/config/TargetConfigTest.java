package com.taovip.nexus.syncer.config;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Unit tests for SyncerConfig.TargetConfig
 */
public class TargetConfigTest {

    @Test
    public void testGetTargetRepositoryWithMapping() {
        // Given
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setRepositoryId("default-repo");
        
        Map<String, String> mapping = new HashMap<>();
        mapping.put("releases", "maven-releases");
        mapping.put("snapshots", "maven-snapshots");
        target.setRepositoryMapping(mapping);
        
        // When & Then
        assertEquals("maven-releases", target.getTargetRepository("releases"));
        assertEquals("maven-snapshots", target.getTargetRepository("snapshots"));
    }
    
    @Test
    public void testGetTargetRepositoryFallback() {
        // Given - no mapping, use default repositoryId
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setRepositoryId("default-repo");
        
        // When & Then
        assertEquals("default-repo", target.getTargetRepository("releases"));
        assertEquals("default-repo", target.getTargetRepository("any-repo"));
    }
    
    @Test
    public void testGetTargetRepositoryWithEmptyMapping() {
        // Given - empty mapping, use default repositoryId
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setRepositoryId("fallback");
        target.setRepositoryMapping(new HashMap<>());
        
        // When & Then
        assertEquals("fallback", target.getTargetRepository("releases"));
    }
    
    @Test
    public void testShouldSyncWithMapping() {
        // Given
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        Map<String, String> mapping = new HashMap<>();
        mapping.put("releases", "maven-releases");
        mapping.put("snapshots", "maven-snapshots");
        target.setRepositoryMapping(mapping);
        
        // When & Then - only mapped repos should sync
        assertTrue(target.shouldSync("releases"));
        assertTrue(target.shouldSync("snapshots"));
        assertFalse(target.shouldSync("thirdparty"));
        assertFalse(target.shouldSync("unknown"));
    }
    
    @Test
    public void testShouldSyncWithoutMapping() {
        // Given - no mapping = sync all
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        
        // When & Then
        assertTrue(target.shouldSync("releases"));
        assertTrue(target.shouldSync("snapshots"));
        assertTrue(target.shouldSync("anything"));
    }
    
    @Test
    public void testShouldSyncWithEmptyMapping() {
        // Given - empty mapping = sync all (legacy behavior)
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setRepositoryMapping(new HashMap<>());
        
        // When & Then
        assertTrue(target.shouldSync("releases"));
    }
    
    @Test
    public void testAllGettersAndSetters() {
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        
        target.setName("singapore");
        target.setUrl("https://nexus-sg.example.com");
        target.setRepositoryId("maven-releases");
        target.setUsername("admin");
        target.setPassword("secret");
        target.setFormat("maven2");
        
        assertEquals("singapore", target.getName());
        assertEquals("https://nexus-sg.example.com", target.getUrl());
        assertEquals("maven-releases", target.getRepositoryId());
        assertEquals("admin", target.getUsername());
        assertEquals("secret", target.getPassword());
        assertEquals("maven2", target.getFormat());
    }
    
    @Test
    public void testDefaultFormat() {
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        assertEquals("maven2", target.getFormat());
    }
}
