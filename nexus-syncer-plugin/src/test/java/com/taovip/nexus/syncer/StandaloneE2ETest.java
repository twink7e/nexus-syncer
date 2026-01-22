package com.taovip.nexus.syncer;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.MavenArtifact;
import com.taovip.nexus.syncer.model.SyncTask;
import com.taovip.nexus.syncer.queue.SqliteTaskQueue;
import com.taovip.nexus.syncer.queue.TaskQueue;
import com.taovip.nexus.syncer.sync.Nexus3HttpClient;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Standalone E2E test that demonstrates the full sync workflow:
 * 1. Creates sync tasks in SQLite queue
 * 2. Downloads artifacts from Nexus 2
 * 3. Pushes them to Nexus 3
 * 4. Serves the Web Console with real data
 */
public class StandaloneE2ETest {
    
    private static final String NEXUS2_URL = "http://localhost:8181/nexus";
    private static final String NEXUS3_URL = "http://localhost:8082";
    private static final int CONSOLE_PORT = 9090;
    
    private static SqliteTaskQueue taskQueue;
    private static Nexus3HttpClient httpClient;
    private static SyncerConfig config;
    
    private static final AtomicLong totalSynced = new AtomicLong(0);
    private static final AtomicLong totalFailed = new AtomicLong(0);
    private static final long startTime = System.currentTimeMillis();
    
    public static void main(String[] args) throws Exception {
        System.out.println("=== Nexus Syncer Standalone E2E Test ===\n");
        
        // Initialize components
        Path dbPath = Files.createTempFile("syncer-e2e-", ".db");
        taskQueue = new SqliteTaskQueue(dbPath.toString());
        httpClient = new Nexus3HttpClient();
        
        // Setup config
        config = new SyncerConfig();
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        target.setName("nexus3-local");
        target.setUrl(NEXUS3_URL);
        target.setRepositoryId("maven-releases");
        target.setUsername("admin");
        target.setPassword("test-password");
        config.setTargets(Arrays.asList(target));
        
        // 1. Check Nexus 2 connectivity
        System.out.println("1. Checking Nexus 2 connectivity...");
        if (!checkNexus2()) {
            System.err.println("ERROR: Nexus 2 not reachable at " + NEXUS2_URL);
            return;
        }
        System.out.println("   ✓ Nexus 2 is running\n");
        
        // 2. Check Nexus 3 connectivity
        System.out.println("2. Checking Nexus 3 connectivity...");
        if (!httpClient.checkConnection(target)) {
            System.err.println("ERROR: Nexus 3 not reachable at " + NEXUS3_URL);
            return;
        }
        System.out.println("   ✓ Nexus 3 is running\n");
        
        // 3. Get sample artifacts from Nexus 2
        System.out.println("3. Fetching sample artifacts from Nexus 2...");
        List<String> artifacts = fetchArtifactsFromNexus2();
        System.out.println("   Found " + artifacts.size() + " artifacts\n");
        
        // 4. Create sync tasks
        System.out.println("4. Creating sync tasks...");
        for (String path : artifacts) {
            SyncTask task = SyncTask.builder()
                .repositoryId("releases")
                .path(path)
                .timestamp(System.currentTimeMillis())
                .retryCount(0)
                .status(SyncTask.STATUS_PENDING)
                .build();
            taskQueue.enqueue(task);
            System.out.println("   + Queued: " + path);
        }
        System.out.println();
        
        // 5. Start HTTP server for web console
        System.out.println("5. Starting Web Console server on port " + CONSOLE_PORT + "...");
        HttpServer server = startConsoleServer();
        System.out.println("   ✓ Console available at: http://localhost:" + CONSOLE_PORT + "/console\n");
        
        // 6. Process sync tasks
        System.out.println("6. Processing sync tasks...");
        processSyncTasks();
        
        // 7. Show final status
        System.out.println("\n7. Final Status:");
        TaskQueue.QueueStats stats = taskQueue.getStats();
        System.out.println("   Pending: " + stats.getPending());
        System.out.println("   Processing: " + stats.getProcessing());
        System.out.println("   DLQ: " + stats.getDlq());
        System.out.println("   Total Synced: " + totalSynced.get());
        System.out.println("   Total Failed: " + totalFailed.get());
        
        System.out.println("\n=== Console is running at http://localhost:" + CONSOLE_PORT + "/console ===");
        System.out.println("Press Ctrl+C to exit...");
        
        // Keep running
        Thread.currentThread().join();
    }
    
    private static boolean checkNexus2() {
        try (CloseableHttpClient client = HttpClients.createDefault()) {
            HttpGet request = new HttpGet(NEXUS2_URL + "/service/local/status");
            try (CloseableHttpResponse response = client.execute(request)) {
                return response.getStatusLine().getStatusCode() == 200;
            }
        } catch (Exception e) {
            return false;
        }
    }
    
    private static List<String> fetchArtifactsFromNexus2() {
        List<String> artifacts = new ArrayList<>();
        // Add some well-known artifacts that should exist (or create synthetic ones)
        artifacts.add("/junit/junit/4.12/junit-4.12.jar");
        artifacts.add("/junit/junit/4.12/junit-4.12.pom");
        artifacts.add("/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar");
        return artifacts;
    }
    
    private static void processSyncTasks() {
        SyncTask task;
        while ((task = taskQueue.poll()) != null) {
            System.out.println("   Processing: " + task.getPath());
            
            try {
                // Download from Nexus 2
                byte[] content = downloadFromNexus2("releases", task.getPath());
                
                if (content != null && content.length > 0) {
                    // Parse artifact
                    MavenArtifact artifact = MavenArtifact.fromPath("releases", task.getPath());
                    if (artifact != null) {
                        artifact.setContent(content);
                        
                        // Push to Nexus 3
                        SyncerConfig.TargetConfig target = config.getTargets().get(0);
                        boolean success = httpClient.pushMavenArtifact(target, artifact);
                        
                        if (success) {
                            taskQueue.complete(task);
                            totalSynced.incrementAndGet();
                            System.out.println("   ✓ Synced: " + task.getPath());
                        } else {
                            handleFailure(task, "Push failed");
                        }
                    }
                } else {
                    handleFailure(task, "Content not found");
                }
            } catch (Exception e) {
                handleFailure(task, e.getMessage());
            }
        }
    }
    
    private static byte[] downloadFromNexus2(String repoId, String path) {
        String url = NEXUS2_URL + "/content/repositories/" + repoId + path;
        try (CloseableHttpClient client = HttpClients.createDefault()) {
            HttpGet request = new HttpGet(url);
            try (CloseableHttpResponse response = client.execute(request)) {
                if (response.getStatusLine().getStatusCode() == 200) {
                    return EntityUtils.toByteArray(response.getEntity());
                }
            }
        } catch (Exception e) {
            System.err.println("   Failed to download: " + url + " - " + e.getMessage());
        }
        return null;
    }
    
    private static void handleFailure(SyncTask task, String error) {
        if (task.getRetryCount() < 3) {
            task.setRetryCount(task.getRetryCount() + 1);
            taskQueue.requeue(task);
            System.out.println("   ⚠ Retry " + task.getRetryCount() + ": " + task.getPath());
        } else {
            taskQueue.moveToDlq(task, error);
            totalFailed.incrementAndGet();
            System.out.println("   ✗ Failed (DLQ): " + task.getPath() + " - " + error);
        }
    }
    
    private static HttpServer startConsoleServer() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(CONSOLE_PORT), 0);
        
        // Serve console HTML
        server.createContext("/console", new ConsoleHandler());
        
        // API endpoints
        server.createContext("/console/status", new StatusHandler());
        server.createContext("/console/dlq", new DlqHandler());
        
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        return server;
    }
    
    static class ConsoleHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String html = loadConsoleHtml();
            // Replace relative API paths with absolute paths
            html = html.replace("BASE_URL + 'status'", "'./status'");
            html = html.replace("BASE_URL + 'dlq", "'./dlq");
            
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, html.getBytes("UTF-8").length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(html.getBytes("UTF-8"));
            }
        }
        
        private String loadConsoleHtml() {
            try {
                Path path = Path.of("src/main/resources/console.html");
                if (Files.exists(path)) {
                    return Files.readString(path);
                }
            } catch (Exception e) {}
            return "<html><body><h1>Console not found</h1></body></html>";
        }
    }
    
    static class StatusHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            TaskQueue.QueueStats stats = taskQueue.getStats();
            long elapsed = (System.currentTimeMillis() - startTime) / 1000;
            double rate = elapsed > 0 ? (totalSynced.get() * 60.0 / elapsed) : 0;
            
            long total = stats.getPending() + stats.getProcessing() + totalSynced.get();
            double progress = total > 0 ? (double) totalSynced.get() / total * 100 : 0;
            
            long etaMinutes = 0;
            if (rate > 0 && stats.getPending() > 0) {
                etaMinutes = (long) (stats.getPending() / rate);
            }
            
            String status = stats.getPending() > 0 || stats.getProcessing() > 0 ? "syncing" : "idle";
            
            String json = String.format(
                "{\"pending\":%d,\"processing\":%d,\"dlq\":%d,\"totalSynced\":%d,\"totalFailed\":%d," +
                "\"progress\":%.1f,\"ratePerMinute\":%.1f,\"etaMinutes\":%d,\"status\":\"%s\"}",
                stats.getPending(), stats.getProcessing(), stats.getDlq(),
                totalSynced.get(), totalFailed.get(),
                progress, rate, etaMinutes, status
            );
            
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            exchange.sendResponseHeaders(200, json.getBytes().length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json.getBytes());
            }
        }
    }
    
    static class DlqHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            List<SyncTask> dlqTasks = taskQueue.getDlqTasks(50);
            StringBuilder json = new StringBuilder("{\"tasks\":[");
            for (int i = 0; i < dlqTasks.size(); i++) {
                SyncTask task = dlqTasks.get(i);
                if (i > 0) json.append(",");
                json.append(String.format(
                    "{\"id\":%d,\"repositoryId\":\"%s\",\"path\":\"%s\",\"errorMessage\":\"%s\"}",
                    task.getId(), task.getRepositoryId(), task.getPath(), 
                    task.getErrorMessage() != null ? task.getErrorMessage().replace("\"", "\\\"") : ""
                ));
            }
            json.append("]}");
            
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            exchange.sendResponseHeaders(200, json.toString().getBytes().length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json.toString().getBytes());
            }
        }
    }
}
