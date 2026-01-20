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
import org.apache.http.entity.ContentType;
import org.apache.http.entity.mime.MultipartEntityBuilder;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.apache.http.util.EntityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.net.SocketException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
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
    private final PoolingHttpClientConnectionManager connectionManager;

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
        // Shared connection manager for all clients
        connectionManager = new PoolingHttpClientConnectionManager();
        connectionManager.setMaxTotal(MAX_CONNECTIONS_TOTAL);
        connectionManager.setDefaultMaxPerRoute(MAX_CONNECTIONS_PER_ROUTE);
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
        if (targetRepositoryId == null || targetRepositoryId.isEmpty()) {
            log.error("Invalid target repository ID");
            return false;
        }
        
        String url = target.getUrl() + COMPONENTS_API + "?repository=" + targetRepositoryId;
        
        log.debug("Pushing artifact to Nexus 3: {} -> {}", artifact.getPath(), url);
        
        CloseableHttpClient httpClient = getOrCreateClient(target);
        
        try {
            HttpPost request = new HttpPost(url);
            
            MultipartEntityBuilder builder = MultipartEntityBuilder.create();
            
            // Add Maven coordinates
            builder.addTextBody("maven2.groupId", artifact.getGroupId());
            builder.addTextBody("maven2.artifactId", artifact.getArtifactId());
            builder.addTextBody("maven2.version", artifact.getVersion());
            
            // Add main artifact (JAR, WAR, etc.)
            builder.addBinaryBody("maven2.asset1", 
                artifact.getContent(),
                ContentType.APPLICATION_OCTET_STREAM, 
                artifact.getFilename());
            builder.addTextBody("maven2.asset1.extension", artifact.getExtension());
            
            if (artifact.getClassifier() != null && !artifact.getClassifier().isEmpty()) {
                builder.addTextBody("maven2.asset1.classifier", artifact.getClassifier());
            }
            
            // Add POM if available
            if (artifact.getPomContent() != null) {
                builder.addBinaryBody("maven2.asset2",
                    artifact.getPomContent(),
                    ContentType.APPLICATION_XML,
                    artifact.getPomFilename());
                builder.addTextBody("maven2.asset2.extension", "pom");
            }
            
            request.setEntity(builder.build());
            
            try (CloseableHttpResponse response = httpClient.execute(request)) {
                int statusCode = response.getStatusLine().getStatusCode();
                
                if (statusCode >= 200 && statusCode < 300) {
                    log.info("Successfully pushed artifact: {} to {}", artifact.getPath(), target.getName());
                    return true;
                } else {
                    String responseBody = "";
                    HttpEntity entity = response.getEntity();
                    if (entity != null) {
                        responseBody = EntityUtils.toString(entity);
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
            // Check for common network error patterns in exception message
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
     */
    private CloseableHttpClient getOrCreateClient(SyncerConfig.TargetConfig target) {
        String cacheKey = target.getName() != null ? target.getName() : target.getUrl();
        return clientCache.computeIfAbsent(cacheKey, k -> createHttpClient(target));
    }

    private CloseableHttpClient createHttpClient(SyncerConfig.TargetConfig target) {
        RequestConfig requestConfig = RequestConfig.custom()
            .setConnectTimeout(CONNECT_TIMEOUT_MS)
            .setSocketTimeout(SOCKET_TIMEOUT_MS)
            .setConnectionRequestTimeout(CONNECTION_REQUEST_TIMEOUT_MS)
            .build();
        
        if (target.getUsername() != null && !target.getUsername().isEmpty()) {
            CredentialsProvider credentialsProvider = new BasicCredentialsProvider();
            credentialsProvider.setCredentials(AuthScope.ANY,
                new UsernamePasswordCredentials(target.getUsername(), target.getPassword()));
            
            return HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setConnectionManagerShared(true)  // Don't close connection manager when client is closed
                .setDefaultRequestConfig(requestConfig)
                .setDefaultCredentialsProvider(credentialsProvider)
                .evictIdleConnections(60, TimeUnit.SECONDS)
                .build();
        }
        
        return HttpClients.custom()
            .setConnectionManager(connectionManager)
            .setConnectionManagerShared(true)
            .setDefaultRequestConfig(requestConfig)
            .evictIdleConnections(60, TimeUnit.SECONDS)
            .build();
    }

    /**
     * Close all HTTP clients and the connection manager
     */
    @Override
    public void close() {
        clientCache.values().forEach(client -> {
            try {
                client.close();
            } catch (IOException e) {
                log.warn("Error closing HTTP client", e);
            }
        });
        clientCache.clear();
        
        if (connectionManager != null) {
            connectionManager.close();
        }
        
        log.info("Nexus3HttpClient closed");
    }
}

