package com.taovip.nexus.syncer.sync;

import com.github.tomakehurst.wiremock.junit.WireMockRule;
import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.MavenArtifact;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.Assert.*;

/**
 * Integration tests for Nexus3HttpClient using WireMock
 */
public class Nexus3HttpClientIT {

    @Rule
    public WireMockRule wireMockRule = new WireMockRule(0); // Random port

    private Nexus3HttpClient client;
    private SyncerConfig.TargetConfig target;

    @Before
    public void setUp() {
        client = new Nexus3HttpClient();
        
        target = new SyncerConfig.TargetConfig();
        target.setName("test-target");
        target.setUrl("http://localhost:" + wireMockRule.port());
        target.setRepositoryId("releases");
        target.setUsername("admin");
        target.setPassword("test-password");
    }

    @Test
    public void testPushMavenArtifact_success() {
        // Setup mock
        stubFor(post(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .willReturn(aResponse()
                        .withStatus(204)));

        MavenArtifact artifact = MavenArtifact.builder()
                .groupId("com.example")
                .artifactId("test-lib")
                .version("1.0.0")
                .extension("jar")
                .path("/com/example/test-lib/1.0.0/test-lib-1.0.0.jar")
                .content("test content".getBytes())
                .build();

        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertTrue(result);
        
        verify(postRequestedFor(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .withRequestBodyPart(aMultipart()
                        .withName("maven2.groupId")
                        .withBody(equalTo("com.example"))
                        .build())
                .withRequestBodyPart(aMultipart()
                        .withName("maven2.artifactId")
                        .withBody(equalTo("test-lib"))
                        .build())
                .withRequestBodyPart(aMultipart()
                        .withName("maven2.version")
                        .withBody(equalTo("1.0.0"))
                        .build()));
    }

    @Test
    public void testPushMavenArtifact_withPom() {
        stubFor(post(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .willReturn(aResponse()
                        .withStatus(204)));

        MavenArtifact artifact = MavenArtifact.builder()
                .groupId("com.example")
                .artifactId("test-lib")
                .version("1.0.0")
                .extension("jar")
                .path("/com/example/test-lib/1.0.0/test-lib-1.0.0.jar")
                .content("jar content".getBytes())
                .pomContent("<project></project>".getBytes())
                .build();

        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertTrue(result);
        
        // Verify POM was included
        verify(postRequestedFor(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .withRequestBodyPart(aMultipart()
                        .withName("maven2.asset2.extension")
                        .withBody(equalTo("pom"))
                        .build()));
    }

    @Test
    public void testPushMavenArtifact_withClassifier() {
        stubFor(post(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .willReturn(aResponse()
                        .withStatus(204)));

        MavenArtifact artifact = MavenArtifact.builder()
                .groupId("com.example")
                .artifactId("test-lib")
                .version("1.0.0")
                .classifier("sources")
                .extension("jar")
                .path("/com/example/test-lib/1.0.0/test-lib-1.0.0-sources.jar")
                .content("source content".getBytes())
                .build();

        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertTrue(result);
        
        verify(postRequestedFor(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .withRequestBodyPart(aMultipart()
                        .withName("maven2.asset1.classifier")
                        .withBody(equalTo("sources"))
                        .build()));
    }

    @Test
    public void testPushMavenArtifact_failure() {
        stubFor(post(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("Bad Request")));

        MavenArtifact artifact = MavenArtifact.builder()
                .groupId("com.example")
                .artifactId("test-lib")
                .version("1.0.0")
                .extension("jar")
                .content("test content".getBytes())
                .build();

        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse(result);
    }

    @Test
    public void testPushMavenArtifact_serverError() {
        stubFor(post(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .willReturn(aResponse()
                        .withStatus(500)
                        .withBody("Internal Server Error")));

        MavenArtifact artifact = MavenArtifact.builder()
                .groupId("com.example")
                .artifactId("test-lib")
                .version("1.0.0")
                .extension("jar")
                .content("test content".getBytes())
                .build();

        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse(result);
    }

    @Test
    public void testCheckConnection_success() {
        stubFor(get(urlEqualTo("/service/rest/v1/status"))
                .willReturn(aResponse()
                        .withStatus(200)));

        boolean result = client.checkConnection(target);
        
        assertTrue(result);
    }

    @Test
    public void testCheckConnection_failure() {
        stubFor(get(urlEqualTo("/service/rest/v1/status"))
                .willReturn(aResponse()
                        .withStatus(503)));

        boolean result = client.checkConnection(target);
        
        assertFalse(result);
    }

    @Test
    public void testCheckConnection_unreachable() {
        target.setUrl("http://nonexistent.invalid:12345");
        
        boolean result = client.checkConnection(target);
        
        assertFalse(result);
    }

    @Test
    public void testPushMavenArtifact_noAuth() {
        target.setUsername(null);
        target.setPassword(null);
        
        stubFor(post(urlEqualTo("/service/rest/v1/components?repository=releases"))
                .willReturn(aResponse()
                        .withStatus(204)));

        MavenArtifact artifact = MavenArtifact.builder()
                .groupId("com.example")
                .artifactId("test-lib")
                .version("1.0.0")
                .extension("jar")
                .content("test content".getBytes())
                .build();

        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertTrue(result);
    }
}
