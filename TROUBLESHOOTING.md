# Nexus Syncer Troubleshooting Guide

This document captures specific issues encountered during development and their solutions.

---

## Issue #1: Plugin Not Loading (404 on Status API)

### Symptoms
```bash
$ curl -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/status
# Returns: 404 - Not Found
```

### Root Causes & Solutions

#### Cause A: Missing plugin.xml
```bash
# Check if plugin.xml exists in correct location
docker exec nexus2-source ls -la \
    /opt/sonatype/nexus/nexus/WEB-INF/plugin-repository/nexus-syncer-plugin-1.0.0-SNAPSHOT/META-INF/nexus/
# Should show: plugin.xml
```

**Fix**: Ensure plugin.xml is at `META-INF/nexus/plugin.xml` in bundle directory, NOT at bundle root.

#### Cause B: Deployed Only JAR (No Bundle)
```bash
# Check bundle structure
docker exec nexus2-source ls -la \
    /opt/sonatype/nexus/nexus/WEB-INF/plugin-repository/nexus-syncer-plugin-1.0.0-SNAPSHOT/
# Should show: JAR, META-INF dir, dependencies dir, and HTTP client JARs
```

**Fix**: Use `scripts/deploy-plugin.sh` to deploy complete bundle.

#### Cause C: Plugin Failed to Activate
```bash
# Check activation logs
docker logs nexus2-source 2>&1 | grep -E "syncer-plugin|FAILED|BROKEN"
```

**Fix**: Check for dependency issues or injection problems in the logs.

---

## Issue #2: Tasks Queued But Not Processing

### Symptoms
- Status shows `pending: N, processing: 0`
- No `>>> poll()` or `>>> Processing task` logs

### Root Causes & Solutions

#### Cause A: Workers Not Started
```bash
# Check if workers started
docker logs nexus2-source 2>&1 | grep "Started.*worker"
# Should show: "Started 2 sync worker threads"
```

**Fix**: Check SyncerPlugin initialization and SyncWorker.start() is called.

#### Cause B: Queue Instance Mismatch
Early versions had a bug where SyncEventListener and SyncWorker used different queue instances.

**Fix**: Ensure SqliteTaskQueue uses proper singleton pattern and both components get the same instance via DI.

---

## Issue #3: Tasks Stuck in "Processing" State

### Symptoms
- Status shows `pending: N, processing: 2` (never changes)
- No progress, no errors

### Root Causes & Solutions

#### Cause A: Missing HTTP Dependencies (MultipartEntityBuilder blocks)
```bash
# Check logs for where execution stops
docker logs nexus2-source --since 5m 2>&1 | grep "sync-worker.*Nexus3HttpClient" | tail -20

# If logs show "Creating MultipartEntityBuilder" but NOT "Adding Maven coordinates":
# => Missing httpmime or related dependencies
```

**Fix**: Bundle must include these JARs:
- `httpmime-4.5.13.jar`
- `httpclient-4.5.13.jar`
- `httpcore-4.3.3.jar`
- `commons-codec-1.8.jar`

And MANIFEST.MF must include them in `Bundle-ClassPath`.

#### Cause B: HTTP Request Blocking
```bash
# Check if logs show "Executing request" but NOT "Response status":
docker logs nexus2-source --since 5m 2>&1 | grep -E "Executing request|Response status"

# If "Executing request" appears but not "Response status":
# => Network/timeout issue with Nexus 3
```

**Fix**: 
1. Verify Nexus 3 is accessible: `curl http://localhost:8082/`
2. Check network between containers: `docker network inspect nexus-syncer_default`
3. Verify target URL in config matches container IP

#### Cause C: Felix Cache Has Old Classes
```bash
# Even if JAR MD5 matches, OSGi may cache old bytecode
docker exec -u root nexus2-source rm -rf /sonatype-work/felix-cache
docker restart nexus2-source
```

---

## Issue #4: JAR Not Being Updated

### Symptoms
- Deploy new code but behavior doesn't change
- MD5 shows different values for local vs container

### Root Causes & Solutions

#### Cause A: docker cp Permission Issue
```bash
# docker cp may fail to overwrite due to permissions
# ALWAYS delete first, then copy:
docker exec -u root nexus2-source rm -rf /path/to/plugin-directory
docker cp local/bundle nexus2-source:/path/to/plugin-repository/
```

#### Cause B: Copying to Wrong Location
```bash
# Verify correct path
docker exec nexus2-source ls -la \
    /opt/sonatype/nexus/nexus/WEB-INF/plugin-repository/ | grep syncer

# Should be ONE directory: nexus-syncer-plugin-1.0.0-SNAPSHOT
```

---

## Issue #5: Events Not Being Captured

### Symptoms
- Deploy artifacts to Nexus 2 but no "Queuing for sync" logs
- Status shows `pending: 0`

### Root Causes & Solutions

#### Cause A: EventSubscriber Not Registered
```bash
# Check if SyncEventListener is registered
docker logs nexus2-source 2>&1 | grep -E "SyncEventListener|EventSubscriber"
```

**Fix**: Ensure SyncEventListener implements `org.sonatype.nexus.events.EventSubscriber` and is annotated with `@Named` and `@Singleton`.

#### Cause B: Repository Filter Too Strict
Check `SyncEventListener.shouldProcess()` logic - it may be filtering out your repositories.

---

## Issue #6: Artifacts Not Found in Storage

### Symptoms
```
ERROR - Failed to load artifact content: /path/to/artifact.jar
```

### Root Causes & Solutions

#### Cause A: Wrong Storage Path
```bash
# Nexus 2 stores artifacts at:
# /sonatype-work/storage/{repositoryId}/{path}

# Verify file exists
docker exec nexus2-source ls -la /sonatype-work/storage/releases/com/example/...
```

**Fix**: Ensure `loadArtifactContent()` uses correct base path: `/sonatype-work/storage/`

#### Cause B: Backslashes in Stored Path
Some test scripts or events may generate `com\example\artifact` paths, which do not exist on Linux.

**Fix**:
- Ensure groupId-to-path conversion uses `/` (not `\`)
- Clear old queue entries if they were created with backslashes

```bash
# Clean queue for a fresh run
docker exec nexus2-source rm -rf /sonatype-work/syncer
docker restart nexus2-source
```

#### Cause C: Repository Uses Override Local Storage Location
If the repository has "Override Local Storage Location" set, Nexus stores artifacts under that custom path
(for example `file:/data/sonatype-work/nexus/storage/central`) instead of `/sonatype-work/storage/{repositoryId}`.
Older syncer builds assume the default path and will log `Artifact content not found`.

**Fix**:
- Use a build that resolves the repository's effective local storage path via Nexus configuration.
- Or disable the override and keep the default storage layout.

---

## Issue #7: Nexus 3 HTTP 400 "Version policy mismatch"

### Symptoms
- Sync log shows HTTP 400 from Nexus 3
- Nexus 3 error message: `Version policy mismatch`

### Root Causes & Solutions

#### Cause A: SNAPSHOT version pushed to release repo
Nexus 3 enforces repository version policy:

---

## Issue #8: Targets Configured = 0 (Config Not Loaded)

### Symptoms
- Logs show `>>> Targets configured: 0`
- No push attempts even though `targets` is configured

### Root Causes & Solutions

#### Cause A: Config directory mismatch (nexus.work points elsewhere)
```bash
# Check which directory the plugin is using
grep "ConfigLoader initialized" /path/to/nexus/logs/nexus.log | tail -5
# Example output:
# ConfigLoader initialized with configDir=/sonatype-work/conf, workDir=/sonatype-work
```

**Fix**: Ensure `nexus.work` points to the real data directory (e.g. `/data/sonatype-work/nexus`).
Common fixes:
- Add JVM arg `-Dnexus.work=/data/sonatype-work/nexus`
- Or set `NEXUS_WORK=/data/sonatype-work/nexus`
- Or symlink `/sonatype-work -> /data/sonatype-work/nexus`

#### Cause B: Old plugin build without YAML support
If logs show `Failed to load YAML configuration` or only read `syncer.properties`, the bundle is outdated.

**Fix**: Deploy a bundle that supports YAML (`syncer-config.yaml`/`.yml`) and clear `felix-cache`.
- `maven-releases`: no `-SNAPSHOT`
- `maven-snapshots`: must include `-SNAPSHOT`

**Fix**:
- Enable snapshots routing via `repositoryMapping.snapshots`
- Or point the target repository to a snapshots repo when syncing SNAPSHOT artifacts

```yaml
targets:
  - name: nexus3
    repositoryId: maven-releases
    repositoryMapping:
      snapshots: maven-snapshots
```

---

## Issue #8: Console shows XML parse error in browser

### Symptoms
- Browser shows: "Opening and ending tag mismatch: meta line X and head"

### Root Causes & Solutions

#### Cause A: Console served as XML
If the response `Content-Type` is `application/xml`, the browser XML parser fails on HTML5 tags.

**Fix**:
```bash
# Expect text/html;charset=UTF-8
curl -I -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/console
```
If not HTML, ensure the console resource returns `text/html` and restart Nexus.

---

## Diagnostic Commands Quick Reference

```bash
# Plugin activation
docker logs nexus2-source 2>&1 | grep -E "syncer-plugin|ACTIVATE|FAILED"

# Worker activity
docker logs nexus2-source --since 5m 2>&1 | grep -E "poll\(\)|Processing task"

# HTTP sync progress
docker logs nexus2-source --since 5m 2>&1 | grep "sync-worker.*Nexus3HttpClient"

# All trace logs
docker logs nexus2-source --since 5m 2>&1 | grep -E "\>\>\>"

# Errors only
docker logs nexus2-source --since 10m 2>&1 | grep -iE "error|exception|failed"

# Queue status
curl -s -u <user>:<password> http://localhost:8181/nexus/service/local/syncer/status

# Bundle structure
docker exec nexus2-source ls -laR \
    /opt/sonatype/nexus/nexus/WEB-INF/plugin-repository/nexus-syncer-plugin-1.0.0-SNAPSHOT/

# MD5 verification
md5 local.jar && docker exec nexus2-source md5sum /path/to/remote.jar
```

---

## Adding Debug Logging

When troubleshooting, add INFO-level logs at key points:

```java
// In Nexus3HttpClient.pushMavenArtifact():
log.info(">>> HTTP: Pushing artifact to {}", url);
log.info(">>> HTTP: Artifact details: groupId={}, artifactId={}, version={}", 
    artifact.getGroupId(), artifact.getArtifactId(), artifact.getVersion());
log.info(">>> HTTP: Got HTTP client, entering try block");
log.info(">>> HTTP: Creating HttpPost request");
log.info(">>> HTTP: Creating MultipartEntityBuilder");
log.info(">>> HTTP: Adding Maven coordinates");
log.info(">>> HTTP: Adding artifact body: {} bytes, filename={}", 
    artifact.getContent().length, artifact.getFilename());
log.info(">>> HTTP: Calling builder.build()...");
// HttpEntity entity = builder.build();
log.info(">>> HTTP: builder.build() completed, entity size: {}", entity.getContentLength());
log.info(">>> HTTP: Executing request to {}", url);
// response = httpClient.execute(request);
log.info(">>> HTTP: Response status: {}", statusCode);
```

These logs help identify exactly where execution blocks.
