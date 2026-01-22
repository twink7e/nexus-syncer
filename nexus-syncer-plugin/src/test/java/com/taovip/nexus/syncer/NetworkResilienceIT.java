package com.taovip.nexus.syncer;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.MavenArtifact;
import com.taovip.nexus.syncer.sync.Nexus3HttpClient;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.Assert.*;

/**
 * Network resilience integration test - tests behavior under network instability
 * Simulates EOF errors, connection resets, and intermittent failures
 */
public class NetworkResilienceIT {

    private WireMockServer wireMockServer;
    private Nexus3HttpClient client;
    private SyncerConfig.TargetConfig target;

    @Before
    public void setUp() {
        wireMockServer = new WireMockServer(WireMockConfiguration.wireMockConfig()
            .dynamicPort());
        wireMockServer.start();
        WireMock.configureFor("localhost", wireMockServer.port());
        
        client = new Nexus3HttpClient();
        
        target = new SyncerConfig.TargetConfig();
        target.setName("test-wiremock");
        target.setUrl("http://localhost:" + wireMockServer.port());
        target.setRepositoryId("maven-releases");
        target.setUsername("admin");
        target.setPassword("test-password");
    }

    @After
    public void tearDown() {
        if (client != null) {
            client.close();
        }
        if (wireMockServer != null) {
            wireMockServer.stop();
        }
    }

    @Test
    public void testSuccessfulPush() {
        System.out.println("=== Testing Successful Push ===");
        
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withStatus(204)));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertTrue("Push should succeed", result);
        verify(1, postRequestedFor(urlPathMatching("/service/rest/v1/components.*")));
    }

    @Test
    public void testEOFErrorHandling() {
        System.out.println("=== Testing EOF Error Handling ===");
        
        // Simulate connection closed unexpectedly (EOF)
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withFault(Fault.RANDOM_DATA_THEN_CLOSE)));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse("Push should fail due to EOF", result);
    }

    @Test
    public void testConnectionResetHandling() {
        System.out.println("=== Testing Connection Reset Handling ===");
        
        // Simulate connection reset
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withFault(Fault.CONNECTION_RESET_BY_PEER)));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse("Push should fail due to connection reset", result);
    }

    @Test
    public void testEmptyResponseHandling() {
        System.out.println("=== Testing Empty Response Handling ===");
        
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withFault(Fault.EMPTY_RESPONSE)));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse("Push should fail due to empty response", result);
    }

    @Test
    public void testMalformedResponseHandling() {
        System.out.println("=== Testing Malformed Response Handling ===");
        
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withFault(Fault.MALFORMED_RESPONSE_CHUNK)));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse("Push should fail due to malformed response", result);
    }

    @Test
    public void testIntermittentFailures() {
        System.out.println("=== Testing Intermittent Failures (50% failure rate) ===");
        
        AtomicInteger requestCount = new AtomicInteger(0);
        
        // Alternate between success and failure
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .inScenario("Intermittent")
            .whenScenarioStateIs("Started")
            .willReturn(aResponse()
                .withFault(Fault.CONNECTION_RESET_BY_PEER))
            .willSetStateTo("Success"));
        
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .inScenario("Intermittent")
            .whenScenarioStateIs("Success")
            .willReturn(aResponse()
                .withStatus(204))
            .willSetStateTo("Started"));
        
        MavenArtifact artifact = createTestArtifact();
        
        int successCount = 0;
        int failCount = 0;
        
        for (int i = 0; i < 10; i++) {
            boolean result = client.pushMavenArtifact(target, artifact);
            if (result) {
                successCount++;
            } else {
                failCount++;
            }
        }
        
        System.out.println("   Successes: " + successCount);
        System.out.println("   Failures: " + failCount);
        
        // Should have roughly 50% success rate
        assertTrue("Should have some successes", successCount > 0);
        assertTrue("Should have some failures", failCount > 0);
    }

    @Test
    public void testSlowResponseHandling() {
        System.out.println("=== Testing Slow Response Handling ===");
        
        // Response with 3 second delay (should succeed within timeout)
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withStatus(204)
                .withFixedDelay(3000)));
        
        MavenArtifact artifact = createTestArtifact();
        
        long startTime = System.currentTimeMillis();
        boolean result = client.pushMavenArtifact(target, artifact);
        long elapsed = System.currentTimeMillis() - startTime;
        
        System.out.println("   Response received in " + elapsed + "ms");
        
        assertTrue("Push should succeed despite delay", result);
        assertTrue("Should have taken at least 3 seconds", elapsed >= 3000);
    }

    @Test
    public void testServerErrorReturnCode() {
        System.out.println("=== Testing Server Error (500) Handling ===");
        
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withStatus(500)
                .withBody("{\"error\": \"Internal server error\"}")));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse("Push should fail due to server error", result);
    }

    @Test
    public void testUnauthorizedError() {
        System.out.println("=== Testing Unauthorized (401) Handling ===");
        
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withStatus(401)
                .withBody("{\"error\": \"Unauthorized\"}")));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse("Push should fail due to auth error", result);
    }

    @Test
    public void testForbiddenError() {
        System.out.println("=== Testing Forbidden (403) Handling ===");
        
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withStatus(403)
                .withBody("{\"error\": \"Forbidden\"}")));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse("Push should fail due to forbidden error", result);
    }

    @Test
    public void testConflictError() {
        System.out.println("=== Testing Conflict (409) Handling ===");
        
        // Nexus 3 returns 409 if artifact already exists
        stubFor(post(urlPathMatching("/service/rest/v1/components.*"))
            .willReturn(aResponse()
                .withStatus(409)
                .withBody("{\"error\": \"Artifact already exists\"}")));
        
        MavenArtifact artifact = createTestArtifact();
        
        boolean result = client.pushMavenArtifact(target, artifact);
        
        assertFalse("Push should fail due to conflict", result);
    }

    @Test
    public void testCheckConnectionSuccess() {
        System.out.println("=== Testing Connection Check - Success ===");
        
        stubFor(get(urlPathMatching("/service/rest/v1/status"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("{\"state\": \"running\"}")));
        
        boolean result = client.checkConnection(target);
        
        assertTrue("Connection check should succeed", result);
    }

    @Test
    public void testCheckConnectionFailure() {
        System.out.println("=== Testing Connection Check - Failure ===");
        
        stubFor(get(urlPathMatching("/service/rest/v1/status"))
            .willReturn(aResponse()
                .withFault(Fault.CONNECTION_RESET_BY_PEER)));
        
        boolean result = client.checkConnection(target);
        
        assertFalse("Connection check should fail", result);
    }

    private MavenArtifact createTestArtifact() {
        String content = "Test artifact content - " + System.currentTimeMillis();
        String pomContent = "<?xml version=\"1.0\"?><project><groupId>com.test</groupId>" +
                           "<artifactId>test</artifactId><version>1.0</version></project>";
        
        return MavenArtifact.builder()
            .groupId("com.test")
            .artifactId("test-artifact")
            .version("1.0")
            .extension("jar")
            .path("/com/test/test-artifact/1.0/test-artifact-1.0.jar")
            .content(content.getBytes())
            .pomContent(pomContent.getBytes())
            .build();
    }
}
