package com.taovip.nexus.syncer.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Named;
import javax.inject.Singleton;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Properties;

/**
 * Loads configuration from properties file.
 * 
 * Uses static singleton pattern for compatibility with Nexus 2's Sisu/Guice system.
 * Access via ConfigLoader.getInstance().getConfig()
 * 
 * Simplified version that uses properties format instead of YAML to avoid
 * SnakeYAML classloader issues in OSGi environment.
 */
@Singleton
@Named
public class ConfigLoader {

    private static final Logger log = LoggerFactory.getLogger(ConfigLoader.class);
    private static final String CONFIG_FILENAME = "syncer.properties";

    // Static singleton instance
    private static volatile ConfigLoader INSTANCE;
    
    private final String configDir;
    private final String workDir;
    private volatile SyncerConfig config;

    /**
     * Get the singleton instance (lazy initialization)
     */
    public static ConfigLoader getInstance() {
        if (INSTANCE == null) {
            synchronized (ConfigLoader.class) {
                if (INSTANCE == null) {
                    INSTANCE = new ConfigLoader();
                }
            }
        }
        return INSTANCE;
    }
    
    /**
     * Set a custom instance (for testing)
     */
    public static void setInstance(ConfigLoader instance) {
        INSTANCE = instance;
    }

    public ConfigLoader() {
        // Default Nexus 2 paths
        this.workDir = System.getProperty("nexus.work", "/sonatype-work");
        this.configDir = workDir + "/conf";
        log.info("ConfigLoader initialized with configDir={}, workDir={}", configDir, workDir);
    }

    // Constructor for testing
    public ConfigLoader(String configDir, String workDir) {
        this.configDir = configDir;
        this.workDir = workDir;
    }

    public SyncerConfig getConfig() {
        if (config == null) {
            synchronized (this) {
                if (config == null) {
                    loadConfig();
                }
            }
        }
        return config;
    }

    public void loadConfig() {
        File configFile = new File(configDir, CONFIG_FILENAME);
        
        if (!configFile.exists()) {
            log.info("Configuration file not found: {}. Using defaults.", configFile.getAbsolutePath());
            config = createDefaultConfig();
            return;
        }

        try (InputStream is = new FileInputStream(configFile)) {
            Properties props = new Properties();
            props.load(is);
            config = loadFromProperties(props);
            log.info("Loaded configuration from: {}", configFile.getAbsolutePath());
        } catch (Exception e) {
            log.error("Failed to load configuration: {}", e.getMessage(), e);
            config = createDefaultConfig();
        }
    }
    
    private SyncerConfig loadFromProperties(Properties props) {
        SyncerConfig cfg = createDefaultConfig();
        
        // Source repositories (comma-separated)
        String repos = props.getProperty("syncer.source.repositories", "releases,snapshots");
        cfg.getSource().setRepositories(java.util.Arrays.asList(repos.split(",")));
        
        // Queue settings
        cfg.getQueue().setDbPath(resolveProperty(props.getProperty("syncer.queue.dbpath", 
            "${nexus.work}/syncer/queue.db")));
        
        // Worker settings
        cfg.getWorker().setThreads(Integer.parseInt(props.getProperty("syncer.worker.threads", "2")));
        cfg.getWorker().setMaxRetries(Integer.parseInt(props.getProperty("syncer.worker.maxretries", "5")));
        cfg.getWorker().setRetryBackoffMs(Integer.parseInt(props.getProperty("syncer.worker.retrybackoffms", "1000")));
        cfg.getWorker().setPollIntervalMs(Integer.parseInt(props.getProperty("syncer.worker.pollintervalms", "1000")));
        
        // Target configuration (single target for simplicity)
        String targetUrl = props.getProperty("syncer.target.url");
        if (targetUrl != null && !targetUrl.isEmpty()) {
            SyncerConfig.TargetConfig target = new SyncerConfig.TargetConfig();
            target.setName(props.getProperty("syncer.target.name", "nexus3"));
            target.setUrl(targetUrl);
            target.setRepositoryId(props.getProperty("syncer.target.repositoryid", "releases"));
            target.setUsername(props.getProperty("syncer.target.username"));
            target.setPassword(resolveProperty(props.getProperty("syncer.target.password")));
            cfg.setTargets(java.util.Collections.singletonList(target));
        }
        
        return cfg;
    }
    
    private SyncerConfig createDefaultConfig() {
        SyncerConfig cfg = new SyncerConfig();
        
        // Default source repositories to sync
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        source.setRepositories(java.util.Arrays.asList("releases", "snapshots"));
        cfg.setSource(source);
        
        // Default queue path
        SyncerConfig.QueueConfig queue = new SyncerConfig.QueueConfig();
        queue.setDbPath(workDir + "/syncer/queue.db");
        cfg.setQueue(queue);
        
        // Default worker settings
        SyncerConfig.WorkerConfig worker = new SyncerConfig.WorkerConfig();
        worker.setThreads(2);
        worker.setMaxRetries(5);
        worker.setRetryBackoffMs(1000);
        worker.setPollIntervalMs(1000);
        cfg.setWorker(worker);
        
        // No targets by default (just queue events)
        cfg.setTargets(java.util.Collections.emptyList());
        
        return cfg;
    }

    private String resolveProperty(String value) {
        if (value == null) return null;
        
        // Replace ${nexus.work} with actual path
        if (workDir != null) {
            value = value.replace("${nexus.work}", workDir);
        }
        
        // Replace ${env:VAR_NAME} with environment variable
        java.util.regex.Matcher envMatcher = 
            java.util.regex.Pattern.compile("\\$\\{env:([^}]+)}").matcher(value);
        StringBuffer sb = new StringBuffer();
        while (envMatcher.find()) {
            String envVar = envMatcher.group(1);
            String envValue = System.getenv(envVar);
            envMatcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                envValue != null ? envValue : ""));
        }
        envMatcher.appendTail(sb);
        
        return sb.toString();
    }
}
