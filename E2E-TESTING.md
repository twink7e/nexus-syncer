# Nexus Syncer E2E Testing Guide

This document captures best practices, common pitfalls, and debugging techniques for end-to-end testing of the Nexus Syncer plugin.

## Table of Contents
- [Prerequisites](#prerequisites)
- [Bundle Deployment](#bundle-deployment)
- [Running E2E Tests](#running-e2e-tests)
- [Console & DLQ Operations](#console--dlq-operations)
- [Common Pitfalls](#common-pitfalls)
- [Debugging Guide](#debugging-guide)
- [Verification Checklist](#verification-checklist)

---

## Prerequisites

### Environment Setup
```bash
# Required containers
docker-compose up -d

# Verify containers are healthy
docker ps --filter "name=nexus2" --format "{{.Status}}"  # Should show "healthy"
docker ps --filter "name=nexus3" --format "{{.Status}}"  # Should show "healthy"

# Network verification (both containers should be on same network)
docker network inspect nexus-syncer_default --format '{{range .Containers}}{{.Name}}: {{.IPv4Address}}{{"\n"}}{{end}}'
```

### Build Tools
- **Java 8** (required for Nexus 2 compatibility)
- **Maven 3.0.5** (required for Plexus compatibility)

```bash
# Set Java 8
export JAVA_HOME=$(/usr/libexec/java_home -v 1.8)

# Use Maven 3.0.5
MVN="/tmp/apache-maven-3.0.5/bin/mvn"
```

### Credentials
Set these before running scripts:
```bash
export NEXUS2_USER="your-user"
export NEXUS2_PASSWORD="your-password"
export NEXUS3_USER="your-user"
export NEXUS3_PASSWORD="your-password"
```

---

## Bundle Deployment

> ⚠️ **CRITICAL**: Nexus 2 plugins require a specific bundle structure. Deploying just the JAR file WILL NOT WORK.

### Correct Bundle Structure
```
nexus-syncer-plugin-1.0.0-SNAPSHOT/
├── META-INF/
│   ├── MANIFEST.MF          # OSGi manifest with Bundle-ClassPath
│   └── nexus/
│       └── plugin.xml       # Plugin descriptor (REQUIRED!)
├── dependencies/             # Empty, deps go in root
├── nexus-syncer-plugin-1.0.0-SNAPSHOT.jar
├── httpmime-4.5.13.jar       # Required for MultipartEntityBuilder
├── httpclient-4.5.13.jar     # HTTP client
├── httpcore-4.3.3.jar        # HTTP core
└── commons-codec-1.8.jar     # Base64 encoding
```

### Build Complete Bundle Script
Use `scripts/deploy-plugin.sh` or run manually:

```bash
cd nexus-syncer-plugin

# 1. Build JAR
$MVN clean package -Dmaven.test.skip=true -Denforcer.skip=true -s /tmp/maven-settings.xml

# 2. Download dependencies
$MVN dependency:copy-dependencies -DoutputDirectory=target/deps -DincludeScope=compile

# 3. Create bundle structure
mkdir -p target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/META-INF/nexus
mkdir -p target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/dependencies

# 4. Copy JAR
cp target/nexus-syncer-plugin-1.0.0-SNAPSHOT.jar target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/

# 5. Extract plugin.xml from JAR
unzip -j target/nexus-syncer-plugin-1.0.0-SNAPSHOT.jar META-INF/nexus/plugin.xml \
    -d target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/
mv target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/plugin.xml \
    target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/META-INF/nexus/

# 6. Copy HTTP dependencies (CRITICAL for MultipartEntityBuilder!)
cp target/deps/httpmime-*.jar target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/
cp target/deps/httpclient-4.5.13.jar target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/
cp target/deps/httpcore-*.jar target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/
cp target/deps/commons-codec-*.jar target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/

# 7. Create MANIFEST.MF
cat > target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/META-INF/MANIFEST.MF << 'EOF'
Manifest-Version: 1.0
Bundle-SymbolicName: com.taovip.nexus.nexus-syncer-plugin
Bundle-Version: 1.0.0.SNAPSHOT
Bundle-ClassPath: nexus-syncer-plugin-1.0.0-SNAPSHOT.jar,httpmime-4.5.13.jar,httpclient-4.5.13.jar,httpcore-4.3.3.jar,commons-codec-1.8.jar
Require-Bundle: org.sonatype.nexus.plugin-api;resolution:=optional,org.sonatype.nexus.plugins.nexus-restlet1x-plugin;bundle-version=2.14.15
Bundle-ManifestVersion: 2
Export-Package: com.taovip.nexus.syncer,com.taovip.nexus.syncer.config,com.taovip.nexus.syncer.event,com.taovip.nexus.syncer.queue,com.taovip.nexus.syncer.sync,com.taovip.nexus.syncer.worker,com.taovip.nexus.syncer.rest,com.taovip.nexus.syncer.model

EOF
```

### Deploy to Container
```bash
# Remove old plugin
docker exec -u root nexus2-source rm -rf \
    /opt/sonatype/nexus/nexus/WEB-INF/plugin-repository/nexus-syncer-plugin-1.0.0-SNAPSHOT

# Copy new bundle
docker cp target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT \
    nexus2-source:/opt/sonatype/nexus/nexus/WEB-INF/plugin-repository/

# Clear OSGi cache (CRITICAL!)
docker exec -u root nexus2-source rm -rf /sonatype-work/felix-cache

# Optionally clear queue data for fresh test
docker exec nexus2-source rm -rf /sonatype-work/syncer

# Restart Nexus
docker restart nexus2-source
```

### Verify Deployment
```bash
# Wait for startup (typically 50-60 seconds)
sleep 60

# Check plugin loaded
docker logs nexus2-source 2>&1 | grep -E "syncer-plugin.*ACTIVATE"

# Check Status API responds
curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/status
```

---

## Running E2E Tests

### Quick Integration Test
```bash
./integration-test.sh
```

This script:
1. Checks Nexus 2 connectivity
2. Deploys 10 SNAPSHOT + 10 RELEASE packages
3. Monitors sync status

### Manual Test Flow
```bash
# 1. Check initial status
curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/status

# 2. Deploy a test artifact to Nexus 2
cd test-artifacts
mvn deploy -DaltDeploymentRepository=nexus2::default::http://localhost:8181/nexus/content/repositories/releases

# 3. Monitor status (should show pending increasing)
watch -n 2 'curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/status'

# 4. Check logs for sync activity
docker logs nexus2-source --since 1m 2>&1 | grep -E "\>\>\>"
```

---

## Console & DLQ Operations

### Console UI
The console is a live dashboard with DLQ actions:
```
http://localhost:8181/nexus/service/local/syncer/console
```
Capabilities:
- Status overview (progress, rate, ETA, queue size)
- DLQ filtering + detail panel
- Per-task retry/delete and bulk retry/clear

### DLQ API
Use these endpoints for automation or quick inspection:
```bash
# Status JSON
curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/status

# DLQ list (latest 50)
curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/dlq?limit=50

# Retry a single DLQ item
curl -s -u <user>:<password> -X POST \
  http://localhost:8181/nexus/service/local/syncer/dlq/123/retry

# Retry all DLQ items
curl -s -u <user>:<password> -X POST \
  http://localhost:8181/nexus/service/local/syncer/dlq/retry-all

# Delete a single DLQ item
curl -s -u <user>:<password> -X DELETE \
  http://localhost:8181/nexus/service/local/syncer/dlq/123

# Clear DLQ
curl -s -u <user>:<password> -X DELETE \
  http://localhost:8181/nexus/service/local/syncer/dlq
```

### Snapshot/Release Routing
The plugin routes SNAPSHOT versions to a snapshots repo automatically.
Optional explicit mapping in `syncer-config.yaml`:
```yaml
targets:
  - name: nexus3
    repositoryId: maven-releases
    repositoryMapping:
      snapshots: maven-snapshots
```

---

## Common Pitfalls

### 1. ❌ Deploying Only JAR (No Bundle)
**Symptom**: Plugin doesn't load, Status API returns 404

**Cause**: Missing `META-INF/nexus/plugin.xml` or dependencies

**Fix**: Always deploy complete bundle structure (see above)

### 2. ❌ Missing HTTP Dependencies
**Symptom**: Logs show `Creating MultipartEntityBuilder` then stop

**Cause**: `httpmime`, `httpclient`, `httpcore` not in bundle

**Fix**: Copy HTTP JARs to bundle root and update MANIFEST.MF Bundle-ClassPath

### 3. ❌ Old Classes in Felix Cache
**Symptom**: Code changes don't take effect, MD5 matches but behavior doesn't

**Cause**: OSGi caches compiled classes

**Fix**: Always clear Felix cache before restart:
```bash
docker exec -u root nexus2-source rm -rf /sonatype-work/felix-cache
```

### 4. ❌ docker cp Doesn't Overwrite
**Symptom**: Container has old JAR even after copy

**Cause**: docker cp may not overwrite existing files due to permissions

**Fix**: Delete first, then copy:
```bash
docker exec -u root nexus2-source rm -rf /path/to/plugin
docker cp local/bundle nexus2-source:/path/to/
```

### 5. ❌ Verifying JAR with MD5
Always verify the deployed JAR matches local:
```bash
# Local MD5
md5 target/bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/nexus-syncer-plugin-1.0.0-SNAPSHOT.jar

# Container MD5
docker exec nexus2-source md5sum /opt/sonatype/nexus/nexus/WEB-INF/plugin-repository/nexus-syncer-plugin-1.0.0-SNAPSHOT/nexus-syncer-plugin-1.0.0-SNAPSHOT.jar
```

---

## Debugging Guide

### Log Patterns to Watch

| Pattern | Meaning |
|---------|---------|
| `Queuing for sync:` | Event captured, task added to queue |
| `>>> poll() called. Queue size: N` | Worker polling queue |
| `>>> Processing task:` | Worker started processing |
| `>>> Syncing X -> Y (target: Z)` | Target resolved, about to push |
| `>>> HTTP: Pushing artifact to` | HTTP request starting |
| `>>> HTTP: Adding artifact body: N bytes` | Content loaded successfully |
| `>>> HTTP: Response status: 2xx` | **SUCCESS!** Upload completed |
| `Task moved to DLQ` | Failed after max retries |

### Trace Full HTTP Execution
```bash
docker logs nexus2-source --since 5m 2>&1 | grep "sync-worker.*Nexus3HttpClient" | tail -30
```

### Check Queue Status
```bash
curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/status | \
    grep -oE 'pending.*|processing.*|dlq.*'
```

### Check Plugin Activation
```bash
docker logs nexus2-source 2>&1 | grep -E "syncer-plugin|ACTIVATE|FAILED"
```

---

## Verification Checklist

Use this checklist for every deployment:

- [ ] Java 8 and Maven 3.0.5 used for build
- [ ] Bundle includes all HTTP dependency JARs
- [ ] `META-INF/nexus/plugin.xml` exists in bundle
- [ ] MANIFEST.MF `Bundle-ClassPath` includes all JARs
- [ ] Old plugin directory removed before copy
- [ ] Felix cache cleared before restart
- [ ] Container restarted after deployment
- [ ] Plugin activation log shows "was successful"
- [ ] Status API returns valid response (not 404)
- [ ] Console loads (HTTP 200, Content-Type text/html)
- [ ] DLQ endpoints respond (status + dlq list)
- [ ] MD5 of deployed JAR matches local JAR

---

## Quick Reference Commands

```bash
# Build and deploy
./scripts/deploy-plugin.sh

# Run integration test
./integration-test.sh

# Monitor status
watch -n 2 'curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/status'

# Check DLQ quickly
curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/dlq?limit=10

# View sync logs
docker logs nexus2-source --since 2m 2>&1 | grep -E "\>\>\>"

# Clear everything and restart fresh
docker exec -u root nexus2-source rm -rf /sonatype-work/felix-cache /sonatype-work/syncer
docker restart nexus2-source
```
