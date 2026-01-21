package com.taovip.nexus.syncer.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.Constructor;
import org.yaml.snakeyaml.introspector.PropertyUtils;

import javax.inject.Named;
import javax.inject.Singleton;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Loads configuration from YAML (preferred) or properties file.
 * 
 * Uses static singleton pattern for compatibility with Nexus 2's Sisu/Guice system.
 * Access via ConfigLoader.getInstance().getConfig()
 * 
 * YAML is preferred to align with docs and examples. Properties format is
 * supported as a fallback.
 */
@Singleton
@Named
public class ConfigLoader {

    private static final Logger log = LoggerFactory.getLogger(ConfigLoader.class);
    private static final String YAML_CONFIG_FILENAME = "syncer-config.yaml";
    private static final String YML_CONFIG_FILENAME = "syncer-config.yml";
    private static final String PROPERTIES_CONFIG_FILENAME = "syncer.properties";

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
        this.workDir = resolveWorkDir();
        this.configDir = workDir + "/conf";
        log.info("ConfigLoader initialized with configDir={}, workDir={}", configDir, workDir);
    }

    // Constructor for testing
    public ConfigLoader(String configDir, String workDir) {
        this.configDir = configDir;
        this.workDir = workDir;
    }

    public String getWorkDir() {
        return workDir;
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
        File yamlFile = new File(configDir, YAML_CONFIG_FILENAME);
        File ymlFile = new File(configDir, YML_CONFIG_FILENAME);
        File propsFile = new File(configDir, PROPERTIES_CONFIG_FILENAME);

        if (yamlFile.exists() || ymlFile.exists()) {
            File configFile = yamlFile.exists() ? yamlFile : ymlFile;
            try {
                config = loadFromYaml(configFile);
                log.info("Loaded YAML configuration from: {}", configFile.getAbsolutePath());
                return;
            } catch (Exception e) {
                log.error("Failed to load YAML configuration: {}", e.getMessage(), e);
                // Fallback to properties if present
            }
        }

        if (!propsFile.exists()) {
            log.info("Configuration file not found in {}. Using defaults.", configDir);
            config = createDefaultConfig();
            return;
        }

        try (InputStream is = new FileInputStream(propsFile)) {
            Properties props = new Properties();
            props.load(is);
            config = loadFromProperties(props);
            log.info("Loaded properties configuration from: {}", propsFile.getAbsolutePath());
        } catch (Exception e) {
            log.error("Failed to load properties configuration: {}", e.getMessage(), e);
            config = createDefaultConfig();
        }
    }

    private SyncerConfig loadFromYaml(File configFile) throws Exception {
        byte[] raw = Files.readAllBytes(configFile.toPath());
        if (raw.length == 0) {
            throw new IllegalArgumentException("Configuration file is empty");
        }
        String yamlText = new String(raw, StandardCharsets.UTF_8);

        SyncerConfig cfg = parseYamlWithRoot(yamlText);
        if (cfg == null) {
            cfg = parseYamlWithoutRoot(yamlText);
        }
        if (cfg == null) {
            throw new IllegalArgumentException("Invalid YAML configuration");
        }

        applyDefaults(cfg);
        resolvePlaceholders(cfg);
        return cfg;
    }

    private SyncerConfig parseYamlWithRoot(String yamlText) {
        Yaml yaml = buildYaml(SyncerConfigWrapper.class);
        SyncerConfigWrapper wrapper = yaml.loadAs(yamlText, SyncerConfigWrapper.class);
        return wrapper != null ? wrapper.getSyncer() : null;
    }

    private SyncerConfig parseYamlWithoutRoot(String yamlText) {
        Yaml yaml = buildYaml(SyncerConfig.class);
        return yaml.loadAs(yamlText, SyncerConfig.class);
    }

    private Yaml buildYaml(Class<?> rootType) {
        Constructor constructor = new Constructor(rootType);
        PropertyUtils propertyUtils = new PropertyUtils();
        propertyUtils.setSkipMissingProperties(true);
        constructor.setPropertyUtils(propertyUtils);
        return new Yaml(constructor);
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

    private void applyDefaults(SyncerConfig cfg) {
        if (cfg.getSource() == null) {
            cfg.setSource(new SyncerConfig.SourceConfig());
        }
        if (cfg.getSource().getRepositories() == null || cfg.getSource().getRepositories().isEmpty()) {
            cfg.getSource().setRepositories(java.util.Arrays.asList("releases", "snapshots"));
            cfg.setSource(cfg.getSource());
        }
        if (cfg.getQueue() == null) {
            cfg.setQueue(new SyncerConfig.QueueConfig());
        }
        if (cfg.getQueue().getDbPath() == null || cfg.getQueue().getDbPath().isEmpty()) {
            cfg.getQueue().setDbPath(workDir + "/syncer/queue.db");
        }
        if (cfg.getTargets() == null) {
            cfg.setTargets(java.util.Collections.emptyList());
        }
    }

    private void resolvePlaceholders(SyncerConfig cfg) {
        if (cfg == null) {
            return;
        }
        if (cfg.getSource() != null) {
            cfg.getSource().setUrl(resolveProperty(cfg.getSource().getUrl()));
            List<String> repos = cfg.getSource().getRepositories();
            if (repos != null) {
                List<String> resolved = new ArrayList<>(repos.size());
                for (String repo : repos) {
                    resolved.add(resolveProperty(repo));
                }
                cfg.getSource().setRepositories(resolved);
                cfg.setSource(cfg.getSource());
            }
        }
        if (cfg.getQueue() != null) {
            cfg.getQueue().setDbPath(resolveProperty(cfg.getQueue().getDbPath()));
            cfg.getQueue().setType(resolveProperty(cfg.getQueue().getType()));
        }
        if (cfg.getTargets() != null) {
            for (SyncerConfig.TargetConfig target : cfg.getTargets()) {
                if (target == null) {
                    continue;
                }
                target.setName(resolveProperty(target.getName()));
                target.setUrl(resolveProperty(target.getUrl()));
                target.setRepositoryId(resolveProperty(target.getRepositoryId()));
                target.setUsername(resolveProperty(target.getUsername()));
                target.setPassword(resolveProperty(target.getPassword()));
                target.setFormat(resolveProperty(target.getFormat()));
                Map<String, String> mapping = target.getRepositoryMapping();
                if (mapping != null && !mapping.isEmpty()) {
                    Map<String, String> resolved = new LinkedHashMap<>();
                    for (Map.Entry<String, String> entry : mapping.entrySet()) {
                        resolved.put(resolveProperty(entry.getKey()), resolveProperty(entry.getValue()));
                    }
                    target.setRepositoryMapping(resolved);
                }
            }
        }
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

    private static String resolveWorkDir() {
        String resolved = System.getProperty("nexus.work");
        if (resolved == null || resolved.trim().isEmpty()) {
            resolved = System.getProperty("nexus-work");
        }
        if (resolved == null || resolved.trim().isEmpty()) {
            resolved = System.getenv("NEXUS_WORK");
        }
        if (resolved == null || resolved.trim().isEmpty()) {
            resolved = "/sonatype-work";
        }
        return resolved;
    }

    public static class SyncerConfigWrapper {
        private SyncerConfig syncer;

        public SyncerConfig getSyncer() { return syncer; }
        public void setSyncer(SyncerConfig syncer) { this.syncer = syncer; }
    }
}
