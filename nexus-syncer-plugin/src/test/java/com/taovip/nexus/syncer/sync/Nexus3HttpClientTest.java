package com.taovip.nexus.syncer.sync;

import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.MavenArtifact;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Unit tests for Nexus3HttpClient
 */
public class Nexus3HttpClientTest {

    @Test
    public void testPushWithNullTarget() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        MavenArtifact artifact = MavenArtifact.builder()
            .groupId("com.example")
            .artifactId("test")
            .version("1.0")
            .extension("jar")
            .content("test".getBytes())
            .build();
        
        // When
        boolean result = client.pushMavenArtifact(null, artifact);
        
        // Then
        assertFalse(result);
    }
    
    @Test
    public void testPushWithNullUrl() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setUrl(null);
        
        MavenArtifact artifact = MavenArtifact.builder()
            .groupId("com.example")
            .artifactId("test")
            .version("1.0")
            .extension("jar")
            .content("test".getBytes())
            .build();
        
        // When
        boolean result = client.pushMavenArtifact(target, artifact);
        
        // Then
        assertFalse(result);
    }
    
    @Test
    public void testPushWithNullArtifact() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setUrl("http://localhost:8081");
        target.setRepositoryId("releases");
        
        // When
        boolean result = client.pushMavenArtifact(target, null);
        
        // Then
        assertFalse(result);
    }
    
    @Test
    public void testPushWithNullContent() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setUrl("http://localhost:8081");
        target.setRepositoryId("releases");
        
        MavenArtifact artifact = MavenArtifact.builder()
            .groupId("com.example")
            .artifactId("test")
            .version("1.0")
            .extension("jar")
            .content(null)
            .build();
        
        // When
        boolean result = client.pushMavenArtifact(target, artifact);
        
        // Then
        assertFalse(result);
    }
    
    @Test
    public void testPushWithEmptyRepositoryId() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setUrl("http://localhost:8081");
        target.setRepositoryId("releases");
        
        MavenArtifact artifact = MavenArtifact.builder()
            .groupId("com.example")
            .artifactId("test")
            .version("1.0")
            .extension("jar")
            .content("test".getBytes())
            .build();
        
        // When - pass empty target repo ID
        boolean result = client.pushMavenArtifact(target, artifact, "");
        
        // Then
        assertFalse(result);
    }
    
    @Test
    public void testPushWithNullRepositoryId() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setUrl("http://localhost:8081");
        target.setRepositoryId("releases");
        
        MavenArtifact artifact = MavenArtifact.builder()
            .groupId("com.example")
            .artifactId("test")
            .version("1.0")
            .extension("jar")
            .content("test".getBytes())
            .build();
        
        // When - pass null target repo ID
        boolean result = client.pushMavenArtifact(target, artifact, null);
        
        // Then
        assertFalse(result);
    }
    
    @Test
    public void testCloseDoesNotThrow() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        // Should not throw
        client.close();
    }
    
    @Test
    public void testCheckConnectionWithNullTarget() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        // When
        boolean result = client.checkConnection(null);
        
        // Then
        assertFalse(result);
    }
    
    @Test
    public void testCheckConnectionWithNullUrl() {
        Nexus3HttpClient client = new Nexus3HttpClient();
        
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setUrl(null);
        
        // When
        boolean result = client.checkConnection(target);
        
        // Then
        assertFalse(result);
    }
}
