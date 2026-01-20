package com.taovip.nexus.syncer.model;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Unit tests for MavenArtifact
 */
public class MavenArtifactTest {

    @Test
    public void testFromPath_basicJar() {
        MavenArtifact artifact = MavenArtifact.fromPath("releases", 
                "/com/example/my-lib/1.0.0/my-lib-1.0.0.jar");
        
        assertNotNull(artifact);
        assertEquals("com.example", artifact.getGroupId());
        assertEquals("my-lib", artifact.getArtifactId());
        assertEquals("1.0.0", artifact.getVersion());
        assertEquals("jar", artifact.getExtension());
        assertNull(artifact.getClassifier());
        assertEquals("releases", artifact.getRepositoryId());
    }

    @Test
    public void testFromPath_withClassifier() {
        MavenArtifact artifact = MavenArtifact.fromPath("releases", 
                "/com/example/my-lib/1.0.0/my-lib-1.0.0-sources.jar");
        
        assertNotNull(artifact);
        assertEquals("com.example", artifact.getGroupId());
        assertEquals("my-lib", artifact.getArtifactId());
        assertEquals("1.0.0", artifact.getVersion());
        assertEquals("jar", artifact.getExtension());
        assertEquals("sources", artifact.getClassifier());
    }

    @Test
    public void testFromPath_pom() {
        MavenArtifact artifact = MavenArtifact.fromPath("releases", 
                "/org/springframework/spring-core/5.3.0/spring-core-5.3.0.pom");
        
        assertNotNull(artifact);
        assertEquals("org.springframework", artifact.getGroupId());
        assertEquals("spring-core", artifact.getArtifactId());
        assertEquals("5.3.0", artifact.getVersion());
        assertEquals("pom", artifact.getExtension());
    }

    @Test
    public void testFromPath_deepGroupId() {
        MavenArtifact artifact = MavenArtifact.fromPath("releases", 
                "/io/github/example/project/module/1.0/module-1.0.jar");
        
        assertNotNull(artifact);
        assertEquals("io.github.example.project", artifact.getGroupId());
        assertEquals("module", artifact.getArtifactId());
        assertEquals("1.0", artifact.getVersion());
    }

    @Test
    public void testFromPath_noLeadingSlash() {
        MavenArtifact artifact = MavenArtifact.fromPath("releases", 
                "com/example/lib/1.0/lib-1.0.jar");
        
        assertNotNull(artifact);
        assertEquals("com.example", artifact.getGroupId());
        assertEquals("lib", artifact.getArtifactId());
    }

    @Test
    public void testFromPath_invalidPath() {
        assertNull(MavenArtifact.fromPath("releases", "/invalid"));
        assertNull(MavenArtifact.fromPath("releases", null));
        assertNull(MavenArtifact.fromPath("releases", ""));
    }

    @Test
    public void testGetFilename_basic() {
        MavenArtifact artifact = MavenArtifact.builder()
                .artifactId("my-lib")
                .version("1.0.0")
                .extension("jar")
                .build();
        
        assertEquals("my-lib-1.0.0.jar", artifact.getFilename());
    }

    @Test
    public void testGetFilename_withClassifier() {
        MavenArtifact artifact = MavenArtifact.builder()
                .artifactId("my-lib")
                .version("1.0.0")
                .classifier("sources")
                .extension("jar")
                .build();
        
        assertEquals("my-lib-1.0.0-sources.jar", artifact.getFilename());
    }

    @Test
    public void testGetPomFilename() {
        MavenArtifact artifact = MavenArtifact.builder()
                .artifactId("my-lib")
                .version("1.0.0")
                .build();
        
        assertEquals("my-lib-1.0.0.pom", artifact.getPomFilename());
    }

    @Test
    public void testBuilder() {
        MavenArtifact artifact = MavenArtifact.builder()
                .groupId("com.example")
                .artifactId("test")
                .version("2.0.0")
                .classifier("test-jar")
                .extension("jar")
                .repositoryId("releases")
                .path("/com/example/test/2.0.0/test-2.0.0.jar")
                .content(new byte[]{1, 2, 3})
                .pomContent(new byte[]{4, 5, 6})
                .build();
        
        assertEquals("com.example", artifact.getGroupId());
        assertEquals("test", artifact.getArtifactId());
        assertEquals("2.0.0", artifact.getVersion());
        assertEquals("test-jar", artifact.getClassifier());
        assertEquals("jar", artifact.getExtension());
        assertEquals("releases", artifact.getRepositoryId());
        assertArrayEquals(new byte[]{1, 2, 3}, artifact.getContent());
        assertArrayEquals(new byte[]{4, 5, 6}, artifact.getPomContent());
    }

    @Test
    public void testToString() {
        MavenArtifact artifact = MavenArtifact.builder()
                .groupId("com.example")
                .artifactId("test")
                .version("1.0")
                .build();
        
        String str = artifact.toString();
        assertTrue(str.contains("com.example"));
        assertTrue(str.contains("test"));
        assertTrue(str.contains("1.0"));
    }
}
