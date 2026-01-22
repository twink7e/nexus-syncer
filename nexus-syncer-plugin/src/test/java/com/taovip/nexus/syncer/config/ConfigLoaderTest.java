package com.taovip.nexus.syncer.config;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.*;

/**
 * Unit tests for ConfigLoader
 */
public class ConfigLoaderTest {

    private static final String VALID_CONFIG =
        "syncer:\n" +
        "  source:\n" +
        "    url: http://localhost:8081\n" +
        "    repositories:\n" +
        "      - releases\n" +
        "      - snapshots\n" +
        "  targets:\n" +
        "    - name: target1\n" +
        "      url: http://target:8081\n" +
        "      repositoryId: releases\n" +
        "      username: admin\n" +
        "      password: test-password\n" +
        "  worker:\n" +
        "    threads: 8\n" +
        "    maxRetries: 3\n" +
        "    retryBackoffMs: 2000\n" +
        "  queue:\n" +
        "    dbPath: /tmp/test.db\n";

    @Test
    public void testLoadFromYaml() throws Exception {
        ConfigLoader configLoader = loadConfigFromString(VALID_CONFIG, "/tmp/work");
        SyncerConfig config = configLoader.getConfig();
        assertNotNull(config);

        // Source config
        assertNotNull(config.getSource());
        assertEquals("http://localhost:8081", config.getSource().getUrl());
        assertEquals(Arrays.asList("releases", "snapshots"), config.getSource().getRepositories());

        // Target config
        assertNotNull(config.getTargets());
        assertEquals(1, config.getTargets().size());
        assertEquals("target1", config.getTargets().get(0).getName());
        assertEquals("http://target:8081", config.getTargets().get(0).getUrl());
        assertEquals("releases", config.getTargets().get(0).getRepositoryId());
        assertEquals("admin", config.getTargets().get(0).getUsername());
        assertEquals("test-password", config.getTargets().get(0).getPassword());

        // Worker config
        assertEquals(8, config.getWorker().getThreads());
        assertEquals(3, config.getWorker().getMaxRetries());
        assertEquals(2000, config.getWorker().getRetryBackoffMs());

        // Queue config
        assertEquals("/tmp/test.db", config.getQueue().getDbPath());
    }

    @Test
    public void testShouldSyncRepository() throws Exception {
        ConfigLoader configLoader = loadConfigFromString(VALID_CONFIG, "/tmp/work");
        SyncerConfig config = configLoader.getConfig();

        assertTrue(config.shouldSyncRepository("releases"));
        assertTrue(config.shouldSyncRepository("snapshots"));
        assertFalse(config.shouldSyncRepository("thirdparty"));
        assertFalse(config.shouldSyncRepository("unknown"));
    }

    @Test
    public void testDefaultConfig() {
        SyncerConfig config = new SyncerConfig();

        assertNotNull(config.getSource());
        assertNotNull(config.getWorker());
        assertNotNull(config.getQueue());

        // Default worker values
        assertEquals(4, config.getWorker().getThreads());
        assertEquals(5, config.getWorker().getMaxRetries());
        assertEquals(1000, config.getWorker().getRetryBackoffMs());
        assertEquals(100, config.getWorker().getPollIntervalMs());

        // Default queue values
        assertEquals("sqlite", config.getQueue().getType());
    }

    @Test
    public void testNexusWorkPathResolution() throws Exception {
        String configWithNexusWork =
            "syncer:\n" +
            "  queue:\n" +
            "    dbPath: ${nexus.work}/db/queue.db\n";

        ConfigLoader loader = loadConfigFromString(configWithNexusWork, "/opt/nexus/work");
        assertEquals("/opt/nexus/work/db/queue.db", loader.getConfig().getQueue().getDbPath());
    }

    @Test
    public void testEmptyConfig() throws Exception {
        String emptyConfig = "syncer:\n";
        ConfigLoader loader = loadConfigFromString(emptyConfig, "/tmp/work");

        SyncerConfig config = loader.getConfig();
        assertNotNull(config);
    }

    @Test
    public void testPartialConfig() throws Exception {
        String partialConfig =
            "syncer:\n" +
            "  source:\n" +
            "    repositories:\n" +
            "      - releases\n";

        ConfigLoader loader = loadConfigFromString(partialConfig, "/tmp/work");
        SyncerConfig config = loader.getConfig();
        assertTrue(config.shouldSyncRepository("releases"));
        assertNotNull(config.getTargets());
        assertTrue(config.getTargets().isEmpty());
    }

    @Test
    public void testTargetDefaultFormat() {
        SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
        assertEquals("maven2", target.getFormat());
    }

    @Test
    public void testConfigCaching() throws Exception {
        ConfigLoader configLoader = loadConfigFromString(VALID_CONFIG, "/tmp/work");

        // Should return same instance
        SyncerConfig config1 = configLoader.getConfig();
        SyncerConfig config2 = configLoader.getConfig();
        assertSame(config1, config2);
    }

    @Test
    public void testSourceConfigSetters() {
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        source.setUrl("http://test.com");
        source.setRepositories(Arrays.asList("repo1", "repo2"));

        assertEquals("http://test.com", source.getUrl());
        assertEquals(2, source.getRepositories().size());
    }

    @Test
    public void testWorkerConfigSetters() {
        SyncerConfig.WorkerConfig worker = new SyncerConfig.WorkerConfig();
        worker.setThreads(16);
        worker.setMaxRetries(10);
        worker.setRetryBackoffMs(5000);
        worker.setPollIntervalMs(200);

        assertEquals(16, worker.getThreads());
        assertEquals(10, worker.getMaxRetries());
        assertEquals(5000, worker.getRetryBackoffMs());
        assertEquals(200, worker.getPollIntervalMs());
    }

    @Test
    public void testQueueConfigSetters() {
        SyncerConfig.QueueConfig queue = new SyncerConfig.QueueConfig();
        queue.setType("memory");
        queue.setDbPath("/data/queue.db");

        assertEquals("memory", queue.getType());
        assertEquals("/data/queue.db", queue.getDbPath());
    }

    private ConfigLoader loadConfigFromString(String yaml, String workDir) throws Exception {
        Path tempDir = Files.createTempDirectory("syncer-config-test");
        Path configFile = tempDir.resolve("syncer-config.yaml");
        Files.write(configFile, yaml.getBytes(StandardCharsets.UTF_8));

        ConfigLoader loader = new ConfigLoader(tempDir.toString(), workDir);
        loader.loadConfig();
        return loader;
    }
}
