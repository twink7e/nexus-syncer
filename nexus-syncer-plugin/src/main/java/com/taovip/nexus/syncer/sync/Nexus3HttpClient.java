package com.taovip.nexus.syncer.sync;

import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.MavenArtifact;
import org.apache.http.HttpEntity;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.client.CredentialsProvider;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.entity.ByteArrayEntity;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Named;
import javax.inject.Singleton;
import java.io.Closeable;
import java.io.EOFException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.SocketException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.SSLException;

/**
 * HTTP client for pushing artifacts to Nexus 3 via REST API.
 * Thread-safe and reuses connection pools per target.
 * 
 * Uses static singleton pattern for compatibility with Nexus 2's Sisu/Guice system.
 */
@Singleton
@Named
public class Nexus3HttpClient implements Closeable {

    private static final Logger log = LoggerFactory.getLogger(Nexus3HttpClient.class);
    
    private static final String COMPONENTS_API = "/service/rest/v1/components";
    private static final String SNAPSHOT_SUFFIX = "-SNAPSHOT";
    private static final String DEFAULT_SNAPSHOT_REPO = "maven-snapshots";
    private static final String SNAPSHOT_REPO_KEY = "snapshots";
    
    // Timeout settings
    private static final int CONNECT_TIMEOUT_MS = 30_000;  // 30 seconds
    private static final int SOCKET_TIMEOUT_MS = 120_000;  // 2 minutes for large uploads
    private static final int CONNECTION_REQUEST_TIMEOUT_MS = 10_000;  // 10 seconds
    
    // Connection pool settings
    private static final int MAX_CONNECTIONS_TOTAL = 100;
    private static final int MAX_CONNECTIONS_PER_ROUTE = 20;
    
    // Static singleton instance
    private static volatile Nexus3HttpClient INSTANCE;
    
    // Cache of HTTP clients per target (for connection pool reuse)
    private final Map<String, CloseableHttpClient> clientCache = new ConcurrentHashMap<>();
    // Lock for synchronized client creation
    private final Object clientLock = new Object();

    /**
     * Get the singleton instance (lazy initialization)
     */
    public static Nexus3HttpClient getInstance() {
        if (INSTANCE == null) {
            synchronized (Nexus3HttpClient.class) {
                if (INSTANCE == null) {
                    INSTANCE = new Nexus3HttpClient();
                }
            }
        }
        return INSTANCE;
    }

    public Nexus3HttpClient() {
        log.info(">>> Nexus3HttpClient: Initializing HTTP client");
    }

    /**
     * Push a Maven artifact to Nexus 3
     * 
     * @param target Target Nexus 3 configuration
     * @param artifact Maven artifact with content
     * @return true if successful
     */
    public boolean pushMavenArtifact(SyncerConfig.TargetConfig target, MavenArtifact artifact) {
        if (target == null) {
            log.error("Invalid target configuration");
            return false;
        }
        return pushMavenArtifact(target, artifact, target.getRepositoryId());
    }
    
    /**
     * Push a Maven artifact to Nexus 3 with explicit target repository
     * Uses manual multipart body construction to avoid OSGi class loading issues with httpmime
     * 
     * @param target Target Nexus 3 configuration
     * @param artifact Maven artifact with content
     * @param targetRepositoryId Target repository ID (from mapping)
     * @return true if successful
     */
    public boolean pushMavenArtifact(SyncerConfig.TargetConfig target, MavenArtifact artifact, 
                                     String targetRepositoryId) {
        if (target == null || target.getUrl() == null) {
            log.error("Invalid target configuration");
            return false;
        }
        if (artifact == null || artifact.getContent() == null) {
            log.error("Invalid artifact: no content");
            return false;
        }
        String resolvedRepositoryId = resolveTargetRepositoryId(target, artifact, targetRepositoryId);
        if (resolvedRepositoryId == null || resolvedRepositoryId.isEmpty()) {
            log.error("Invalid target repository ID");
            return false;
        }
        
        // Build artifact path: /groupId/artifactId/version/filename
        String artifactPath = artifact.getGroupId().replace('.', '/') + "/" +
            artifact.getArtifactId() + "/" +
            artifact.getVersion() + "/" +
            artifact.getFilename();
        
        // Use PUT to repository path directly (more reliable than Components API)
        String url = target.getUrl() + "/repository/" + resolvedRepositoryId + "/" + artifactPath;
        
        log.info(">>> HTTP: Pushing artifact via PUT to {}", url);
        log.info(">>> HTTP: Artifact details: groupId={}, artifactId={}, version={}, size={}", 
            artifact.getGroupId(), artifact.getArtifactId(), artifact.getVersion(),
            artifact.getContent().length);
        
        CloseableHttpClient httpClient = getOrCreateClient(target);
        
        try {
            // Use PUT request with binary content
            HttpPut request = new HttpPut(url);
            ByteArrayEntity entity = new ByteArrayEntity(artifact.getContent());
            entity.setContentType("application/octet-stream");
            request.setEntity(entity);
            
            log.info(">>> HTTP: Executing PUT request...");
            try (CloseableHttpResponse response = httpClient.execute(request)) {
                int statusCode = response.getStatusLine().getStatusCode();
                log.info(">>> HTTP: Response status: {}", statusCode);
                
                if (statusCode >= 200 && statusCode < 300) {
                    log.info("Successfully pushed artifact: {} to {}", artifact.getPath(), target.getName());
                    
                    // Also push POM if available
                    if (artifact.getPomContent() != null) {
                        pushPomFile(target, artifact, resolvedRepositoryId, httpClient);
                    }
                    
                    return true;
                } else {
                    String responseBody = "";
                    HttpEntity responseEntity = response.getEntity();
                    if (responseEntity != null) {
                        responseBody = EntityUtils.toString(responseEntity);
                    }
                    log.warn("Failed to push artifact: {} - HTTP {} - {}", 
                        artifact.getPath(), statusCode, responseBody);
                    return false;
                }
            }
            
        } catch (EOFException e) {
            log.error("EOF error pushing artifact to Nexus 3 (connection closed unexpectedly): {} - {}", 
                artifact.getPath(), e.getMessage());
            return false;
        } catch (SocketException e) {
            log.error("Socket error pushing artifact to Nexus 3 (connection reset/broken): {} - {}", 
                artifact.getPath(), e.getMessage());
            return false;
        } catch (SSLException e) {
            log.error("SSL error pushing artifact to Nexus 3: {} - {}", 
                artifact.getPath(), e.getMessage());
            return false;
        } catch (IOException e) {
            String msg = e.getMessage() != null ? e.getMessage().toLowerCase() : "";
            if (msg.contains("eof") || msg.contains("end of stream")) {
                log.error("EOF/Stream error pushing artifact to Nexus 3: {} - {}", 
                    artifact.getPath(), e.getMessage());
            } else if (msg.contains("reset") || msg.contains("broken pipe")) {
                log.error("Connection reset/broken pipe pushing artifact to Nexus 3: {} - {}", 
                    artifact.getPath(), e.getMessage());
            } else if (msg.contains("timeout") || msg.contains("timed out")) {
                log.error("Timeout pushing artifact to Nexus 3: {} - {}", 
                    artifact.getPath(), e.getMessage());
            } else {
                log.error("IO error pushing artifact to Nexus 3: {} - {}", 
                    artifact.getPath(), e.getMessage(), e);
            }
            return false;
        }
    }
    
    /**
     * Push POM file separately
     */
    private void pushPomFile(SyncerConfig.TargetConfig target, MavenArtifact artifact,
                             String targetRepositoryId, CloseableHttpClient httpClient) {
        String pomPath = artifact.getGroupId().replace('.', '/') + "/" +
            artifact.getArtifactId() + "/" +
            artifact.getVersion() + "/" +
            artifact.getPomFilename();
        
        String url = target.getUrl() + "/repository/" + targetRepositoryId + "/" + pomPath;
        
        try {
            HttpPut request = new HttpPut(url);
            ByteArrayEntity entity = new ByteArrayEntity(artifact.getPomContent());
            entity.setContentType("application/xml");
            request.setEntity(entity);
            
            try (CloseableHttpResponse response = httpClient.execute(request)) {
                int statusCode = response.getStatusLine().getStatusCode();
                if (statusCode >= 200 && statusCode < 300) {
                    log.debug("Pushed POM: {}", pomPath);
                } else {
                    log.warn("Failed to push POM: {} - HTTP {}", pomPath, statusCode);
                }
            }
        } catch (IOException e) {
            log.warn("Error pushing POM: {} - {}", pomPath, e.getMessage());
        }
    }

    String resolveTargetRepositoryId(SyncerConfig.TargetConfig target, MavenArtifact artifact,
                                     String targetRepositoryId) {
        if (artifact == null) {
            return targetRepositoryId;
        }
        String version = artifact.getVersion();
        if (version == null || !version.endsWith(SNAPSHOT_SUFFIX)) {
            return targetRepositoryId;
        }

        String snapshotRepositoryId = null;
        if (target != null && target.getRepositoryMapping() != null) {
            snapshotRepositoryId = target.getRepositoryMapping().get(SNAPSHOT_REPO_KEY);
        }
        if ((snapshotRepositoryId == null || snapshotRepositoryId.isEmpty())
            && targetRepositoryId != null
            && targetRepositoryId.toLowerCase().contains("snapshot")) {
            snapshotRepositoryId = targetRepositoryId;
        }
        if (snapshotRepositoryId == null || snapshotRepositoryId.isEmpty()) {
            snapshotRepositoryId = DEFAULT_SNAPSHOT_REPO;
        }

        if (!snapshotRepositoryId.equals(targetRepositoryId)) {
            log.info(">>> HTTP: Snapshot version detected, routing to repository {}",
                snapshotRepositoryId);
        }
        return snapshotRepositoryId;
    }
    
    /**
     * Write a form field to the multipart body
     */
    private void writeFormField(ByteArrayOutputStream baos, String boundary, 
                                String name, String value) throws IOException {
        baos.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        baos.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n").getBytes("UTF-8"));
        baos.write("\r\n".getBytes("UTF-8"));
        baos.write(value.getBytes("UTF-8"));
        baos.write("\r\n".getBytes("UTF-8"));
    }
    
    /**
     * Write a file part to the multipart body
     */
    private void writeFilePart(ByteArrayOutputStream baos, String boundary,
                               String name, String filename, String contentType, 
                               byte[] content) throws IOException {
        baos.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        baos.write(("Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + filename + "\"\r\n").getBytes("UTF-8"));
        baos.write(("Content-Type: " + contentType + "\r\n").getBytes("UTF-8"));
        baos.write("\r\n".getBytes("UTF-8"));
        baos.write(content);
        baos.write("\r\n".getBytes("UTF-8"));
    }

    /**
     * Check if Nexus 3 target is reachable
     */
    public boolean checkConnection(SyncerConfig.TargetConfig target) {
        if (target == null || target.getUrl() == null) {
            return false;
        }
        
        String url = target.getUrl() + "/service/rest/v1/status";
        CloseableHttpClient httpClient = getOrCreateClient(target);
        
        try {
            HttpGet request = new HttpGet(url);
            
            try (CloseableHttpResponse response = httpClient.execute(request)) {
                return response.getStatusLine().getStatusCode() == 200;
            }
        } catch (IOException e) {
            log.warn("Cannot connect to Nexus 3 at {}: {}", target.getUrl(), e.getMessage());
            return false;
        }
    }

    /**
     * Get or create a cached HTTP client for the target
     * Uses explicit synchronized block instead of computeIfAbsent for better OSGi compatibility
     */
    private CloseableHttpClient getOrCreateClient(SyncerConfig.TargetConfig target) {
        String cacheKey = target.getName() != null ? target.getName() : target.getUrl();
        log.info(">>> HTTP: Getting client for target: {}", cacheKey);
        
        CloseableHttpClient client = clientCache.get(cacheKey);
        if (client != null) {
            log.info(">>> HTTP: Using cached client for target: {}", cacheKey);
            return client;
        }
        
        // Use explicit synchronization instead of computeIfAbsent
        synchronized (clientLock) {
            // Double-check after acquiring lock
            client = clientCache.get(cacheKey);
            if (client != null) {
                return client;
            }
            
            log.info(">>> HTTP: Creating new HTTP client for target: {}", cacheKey);
            try {
                client = createHttpClient(target);
                clientCache.put(cacheKey, client);
                log.info(">>> HTTP: Successfully created HTTP client for target: {}", cacheKey);
                return client;
            } catch (Exception e) {
                log.error(">>> HTTP: Failed to create HTTP client for target: {} - {}", cacheKey, e.getMessage(), e);
                throw new RuntimeException("Failed to create HTTP client", e);
            }
        }
    }

    private CloseableHttpClient createHttpClient(SyncerConfig.TargetConfig target) {
        log.info(">>> HTTP: Building RequestConfig...");
        RequestConfig requestConfig = RequestConfig.custom()
            .setConnectTimeout(CONNECT_TIMEOUT_MS)
            .setSocketTimeout(SOCKET_TIMEOUT_MS)
            .setConnectionRequestTimeout(CONNECTION_REQUEST_TIMEOUT_MS)
            .build();
        log.info(">>> HTTP: RequestConfig built successfully");
        
        if (target.getUsername() != null && !target.getUsername().isEmpty()) {
            log.info(">>> HTTP: Setting up credentials for user: {}", target.getUsername());
            CredentialsProvider credentialsProvider = new BasicCredentialsProvider();
            credentialsProvider.setCredentials(AuthScope.ANY,
                new UsernamePasswordCredentials(target.getUsername(), target.getPassword()));
            
            log.info(">>> HTTP: Building HttpClient with credentials...");
            // Create simple client without shared connection manager for OSGi compatibility
            return HttpClients.custom()
                .setDefaultRequestConfig(requestConfig)
                .setDefaultCredentialsProvider(credentialsProvider)
                .build();
        }
        
        log.info(">>> HTTP: Building HttpClient without credentials...");
        return HttpClients.custom()
            .setDefaultRequestConfig(requestConfig)
            .build();
    }

    /**
     * Close all HTTP clients
     */
    @Override
    public void close() {
        log.info(">>> HTTP: Closing all HTTP clients...");
        clientCache.values().forEach(client -> {
            try {
                client.close();
            } catch (IOException e) {
                log.warn("Error closing HTTP client", e);
            }
        });
        clientCache.clear();
        log.info(">>> HTTP: All HTTP clients closed");
    }
}
