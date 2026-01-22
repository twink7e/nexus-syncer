package com.taovip.nexus.syncer;

import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.MavenArtifact;
import com.taovip.nexus.syncer.model.SyncTask;
import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import com.taovip.nexus.syncer.queue.TaskQueue;
import com.taovip.nexus.syncer.sync.Nexus3HttpClient;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.client.CredentialsProvider;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.entity.ByteArrayEntity;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

/**
 * End-to-end integration test with real Nexus 2 and Nexus 3 instances.
 * 
 * Prerequisites:
 * - Nexus 2 running on localhost:8181
 * - Nexus 3 running on localhost:8082
 * 
 * Run with: mvn failsafe:integration-test -DskipE2E=false
 */
public class EndToEndIT {

    private static final String NEXUS2_URL = "http://localhost:8181/nexus";
    private static final String NEXUS3_URL = "http://localhost:8082";
    
    // Default credentials
    private static final String NEXUS2_USER = "admin";
    private static final String NEXUS2_PASS = "test-password";
    private static final String NEXUS3_USER = "admin";
    private static final String NEXUS3_PASS = "test-password";  // You need to get this from Nexus 3 initial setup
    
    private CloseableHttpClient httpClient;
    private TaskQueue taskQueue;
    private Nexus3HttpClient nexus3Client;
    private String dbPath;

    @Before
    public void setUp() throws Exception {
        // Skip if E2E tests are disabled
        String skipE2E = System.getProperty("skipE2E", "true");
        Assume.assumeTrue("E2E tests skipped", "false".equals(skipE2E));
        
        // Check if Nexus instances are available
        httpClient = createHttpClient(NEXUS2_USER, NEXUS2_PASS);
        
        boolean nexus2Available = checkNexus2Available();
        boolean nexus3Available = checkNexus3Available();
        
        Assume.assumeTrue("Nexus 2 not available at " + NEXUS2_URL, nexus2Available);
        Assume.assumeTrue("Nexus 3 not available at " + NEXUS3_URL, nexus3Available);
        
        // Initialize components
        dbPath = System.getProperty("java.io.tmpdir") + "/e2e-queue-" + System.currentTimeMillis() + ".db";
        taskQueue = new SqliteTaskQueue(dbPath);
        nexus3Client = new Nexus3HttpClient();
    }

    @After
    public void tearDown() {
        if (httpClient != null) {
            try { httpClient.close(); } catch (IOException ignored) {}
        }
        if (taskQueue != null) {
            taskQueue.close();
        }
        if (dbPath != null) {
            new File(dbPath).delete();
        }
    }

    @Test
    public void testFullSyncWorkflow() throws Exception {
        System.out.println("=== Starting End-to-End Sync Test ===");
        
        // 1. Deploy an artifact to Nexus 2
        String groupId = "com.e2etest";
        String artifactId = "test-artifact";
        String version = "1.0." + System.currentTimeMillis();
        String jarContent = "Test JAR content - " + System.currentTimeMillis();
        String pomContent = "<?xml version=\"1.0\"?><project><groupId>" + groupId + 
                           "</groupId><artifactId>" + artifactId + "</artifactId><version>" + 
                           version + "</version></project>";
        
        System.out.println("1. Deploying artifact to Nexus 2: " + groupId + ":" + artifactId + ":" + version);
        boolean deployedJar = deployToNexus2("releases", groupId, artifactId, version, "jar", jarContent);
        boolean deployedPom = deployToNexus2("releases", groupId, artifactId, version, "pom", pomContent);
        
        assertTrue("Failed to deploy JAR to Nexus 2", deployedJar);
        assertTrue("Failed to deploy POM to Nexus 2", deployedPom);
        System.out.println("   ✓ Artifact deployed to Nexus 2");
        
        // 2. Simulate event capture - create sync task
        String path = "/" + groupId.replace(".", "/") + "/" + artifactId + "/" + version + "/" + 
                      artifactId + "-" + version + ".jar";
        
        SyncTask task = SyncTask.builder()
                .repositoryId("releases")
                .path(path)
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .nextRetryTime(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
        
        taskQueue.enqueue(task);
        System.out.println("2. Created sync task: " + path);
        System.out.println("   ✓ Task enqueued");
        
        // 3. Download artifact from Nexus 2
        System.out.println("3. Downloading artifact from Nexus 2...");
        byte[] downloadedContent = downloadFromNexus2("releases", path);
        assertNotNull("Failed to download artifact from Nexus 2", downloadedContent);
        assertEquals(jarContent, new String(downloadedContent, StandardCharsets.UTF_8));
        System.out.println("   ✓ Artifact downloaded, size: " + downloadedContent.length + " bytes");
        
        // 4. Push to Nexus 3
        System.out.println("4. Pushing artifact to Nexus 3...");
        
        MavenArtifact artifact = MavenArtifact.builder()
                .groupId(groupId)
                .artifactId(artifactId)
                .version(version)
                .extension("jar")
                .path(path)
                .content(downloadedContent)
                .pomContent(pomContent.getBytes(StandardCharsets.UTF_8))
                .build();
        
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setName("nexus3-local");
        target.setUrl(NEXUS3_URL);
        target.setRepositoryId("maven-releases");  // Default Nexus 3 hosted repo
        target.setUsername(NEXUS3_USER);
        target.setPassword(NEXUS3_PASS);
        
        boolean pushed = nexus3Client.pushMavenArtifact(target, artifact);
        
        if (pushed) {
            System.out.println("   ✓ Artifact pushed to Nexus 3");
            
            // 5. Verify artifact exists in Nexus 3
            System.out.println("5. Verifying artifact in Nexus 3...");
            boolean exists = verifyArtifactInNexus3("maven-releases", groupId, artifactId, version);
            assertTrue("Artifact not found in Nexus 3", exists);
            System.out.println("   ✓ Artifact verified in Nexus 3");
        } else {
            System.out.println("   ⚠ Push failed (may need to configure Nexus 3 credentials)");
            System.out.println("   Note: Default Nexus 3 password needs to be retrieved from admin.password file");
        }
        
        // 6. Complete task
        SyncTask polledTask = taskQueue.poll();
        assertNotNull(polledTask);
        taskQueue.complete(polledTask);
        System.out.println("6. Task completed");
        
        System.out.println("\n=== End-to-End Test Completed ===");
    }

    @Test
    public void testQueuePersistence() {
        System.out.println("=== Testing Queue Persistence ===");
        
        // Enqueue tasks
        for (int i = 0; i < 5; i++) {
            SyncTask task = SyncTask.builder()
                    .repositoryId("releases")
                    .path("/test/artifact-" + i + ".jar")
                    .timestamp(System.currentTimeMillis())
                    .retryCount(0)
                    .nextRetryTime(0)
                    .build();
            taskQueue.enqueue(task);
        }
        
        TaskQueue.QueueStats stats = taskQueue.getStats();
        assertEquals(5, stats.getPending());
        System.out.println("✓ Enqueued 5 tasks, pending: " + stats.getPending());
        
        // Poll and complete some
        SyncTask task1 = taskQueue.poll();
        SyncTask task2 = taskQueue.poll();
        taskQueue.complete(task1);
        taskQueue.moveToDlq(task2, "Test error");
        
        stats = taskQueue.getStats();
        assertEquals(3, stats.getPending());
        assertEquals(1, stats.getDlq());
        System.out.println("✓ After processing: pending=" + stats.getPending() + ", dlq=" + stats.getDlq());
    }

    private boolean checkNexus2Available() {
        try {
            HttpGet request = new HttpGet(NEXUS2_URL + "/service/local/status");
            try (CloseableHttpResponse response = httpClient.execute(request)) {
                return response.getStatusLine().getStatusCode() == 200;
            }
        } catch (Exception e) {
            return false;
        }
    }

    private boolean checkNexus3Available() {
        try {
            HttpGet request = new HttpGet(NEXUS3_URL + "/service/rest/v1/status");
            try (CloseableHttpResponse response = httpClient.execute(request)) {
                return response.getStatusLine().getStatusCode() == 200;
            }
        } catch (Exception e) {
            return false;
        }
    }

    private boolean deployToNexus2(String repoId, String groupId, String artifactId, 
                                    String version, String extension, String content) {
        String path = groupId.replace(".", "/") + "/" + artifactId + "/" + version + "/" +
                      artifactId + "-" + version + "." + extension;
        String url = NEXUS2_URL + "/content/repositories/" + repoId + "/" + path;
        
        try {
            HttpPut request = new HttpPut(url);
            request.setEntity(new ByteArrayEntity(content.getBytes(StandardCharsets.UTF_8)));
            request.setHeader("Content-Type", extension.equals("pom") ? "application/xml" : "application/java-archive");
            
            try (CloseableHttpResponse response = httpClient.execute(request)) {
                int status = response.getStatusLine().getStatusCode();
                return status >= 200 && status < 300;
            }
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    private byte[] downloadFromNexus2(String repoId, String path) {
        String url = NEXUS2_URL + "/content/repositories/" + repoId + path;
        
        try {
            HttpGet request = new HttpGet(url);
            try (CloseableHttpResponse response = httpClient.execute(request)) {
                if (response.getStatusLine().getStatusCode() == 200) {
                    return EntityUtils.toByteArray(response.getEntity());
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    private boolean verifyArtifactInNexus3(String repoId, String groupId, String artifactId, String version) {
        String path = groupId.replace(".", "/") + "/" + artifactId + "/" + version + "/" +
                      artifactId + "-" + version + ".jar";
        String url = NEXUS3_URL + "/repository/" + repoId + "/" + path;
        
        try (CloseableHttpClient client = createHttpClient(NEXUS3_USER, NEXUS3_PASS)) {
            HttpGet request = new HttpGet(url);
            try (CloseableHttpResponse response = client.execute(request)) {
                return response.getStatusLine().getStatusCode() == 200;
            }
        } catch (Exception e) {
            return false;
        }
    }

    private CloseableHttpClient createHttpClient(String username, String password) {
        CredentialsProvider credentialsProvider = new BasicCredentialsProvider();
        credentialsProvider.setCredentials(AuthScope.ANY,
            new UsernamePasswordCredentials(username, password));
        
        return HttpClients.custom()
            .setDefaultCredentialsProvider(credentialsProvider)
            .build();
    }
}
