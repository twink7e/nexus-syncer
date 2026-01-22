# Nexus Syncer

Nexus Syncer is a Nexus 2 plugin that captures repository events and pushes artifacts to Nexus 3. It is designed for
cross-region replication and migration, with event-driven sync, retries, and DLQ management.

## Features

- Event-driven sync from Nexus 2 hosted repositories
- Automatic retries with exponential backoff and DLQ tracking
- Persistent queue on disk (survives restarts)
- Snapshot/release routing with repository mapping
- Status API and web console (DLQ actions + recent success search/details)

## How It Works

```
Nexus 2 (EventBus)
   -> SyncEventListener
   -> TaskQueue (disk persistence)
   -> SyncWorker
   -> Nexus 3 HTTP PUT
```

## Project Layout

- `nexus-syncer-plugin/`: main Nexus 2 plugin code and tests
- `scripts/`: build/deploy helpers and workflow scripts
- `monitor-ui/`: lightweight queue monitor UI
- `docker-compose.yml`: local Nexus 2/3 containers for E2E
- `nexus-oss-src/`, `nexus-replication-plugin-reference/`: reference codebases

## Documentation

- `README.zh.md`: Chinese overview
- `DEPLOY.md`: deployment guide (Nexus 2 + Nexus 3)
- `nexus-syncer-plugin/INSTALL.md`: installation + configuration details
- `E2E-TESTING.md`: end-to-end testing guide
- `TROUBLESHOOTING.md`: common issues and fixes
- `nexus-syncer-plugin/LOGGING.md`: logging configuration
- `CONTRIBUTING.md`: contribution guidelines

## Sync Behavior

- Event-driven: tasks are created when Nexus 2 receives a hosted artifact.
- Routing:
  - SNAPSHOT versions route to `repositoryMapping.snapshots` if present, else to a snapshot-like repo, else `maven-snapshots`.
  - Releases use `repositoryId` or explicit mapping for the source repo.
- Storage resolution:
  - Reads the effective repository storage path (supports "Override Local Storage Location").
  - Falls back to `${nexus.work}/storage/{repoId}` if needed.
- Retries:
  - Failed pushes are retried with exponential backoff.
  - After max retries, tasks go to DLQ.

## Requirements

- Nexus 2.14.x (plugin runtime)
- Nexus 3.x (target)
- Tested with Nexus 2.14.15-01 and Nexus 3.64.0-04
- Java 8
- Maven 3.0.5 (build)
  - Newer Maven/Java may fail with the Nexus 2 plugin packaging lifecycle.

## Quick Start

1. Build the plugin bundle:
```
cd nexus-syncer-plugin
./build-bundle.sh
```

2. Deploy to Nexus 2 (bundle directory is required, not just the JAR):
```
unzip -o target/nexus-syncer-plugin-1.0.0-SNAPSHOT-bundle.zip \
  -d $NEXUS_WORK/plugin-repository/
```

3. Create config at `${nexus.work}/conf/syncer-config.yaml` and restart Nexus 2.

> The config directory is derived from `nexus.work` (fallbacks: `nexus-work`, `NEXUS_WORK`).
> Check logs for `ConfigLoader initialized with configDir=...`.

## Build From Source

```bash
cd nexus-syncer-plugin
./build-bundle.sh
```

For local deployment to a Dockerized Nexus 2 instance:
```bash
./scripts/deploy-plugin.sh
```

## Configuration

Supported config files (priority order):
- `syncer-config.yaml` (recommended)
- `syncer-config.yml`
- `syncer.properties` (legacy)

Example:
```yaml
syncer:
  source:
    repositories:
      - releases
      - snapshots

  targets:
    - name: "nexus3-primary"
      url: "https://nexus3.example.com"
      username: "sync-user"
      password: "${env:NEXUS3_PASSWORD}"
      repositoryId: "maven-releases"
      repositoryMapping:
        snapshots: "maven-snapshots"

  worker:
    threads: 4
    maxRetries: 5
    retryBackoffMs: 1000
    pollIntervalMs: 100

  queue:
    dbPath: "${nexus.work}/syncer/queue.db"
```

Placeholders:
- `${env:VAR}` for environment variables
- `${nexus.work}` for the resolved Nexus work directory

Notes:
- `source.repositories` should list Nexus 2 hosted repositories (proxy/group are not recommended).

### Snapshot Routing

- If the artifact version ends with `-SNAPSHOT`, the plugin routes to:
  1) `repositoryMapping.snapshots`, if configured
  2) a repository whose ID contains `snapshot` (if using the default repositoryId)
  3) `maven-snapshots` as a final fallback
- Non-SNAPSHOT versions use `repositoryId` (or mapping for their source repo).

### Queue Storage

The queue is file-based (not a real SQLite DB). `queue.dbPath` is used to locate the queue directory. The actual files:

- `sync_queue.dat`
- `dlq.dat`

## Console and API

Console:
```
http://<nexus2>/nexus/service/local/syncer/console
```
Includes a "recent successes" table for the latest synced artifacts.
Click a row to view details (ID + GAV + version + target list), and use the search box to filter recent successes.

Key endpoints:
- `GET /service/local/syncer/status`
- `GET /service/local/syncer/dlq?limit=50`
- `POST /service/local/syncer/dlq/{id}/retry`
- `POST /service/local/syncer/dlq/retry-all`
- `DELETE /service/local/syncer/dlq/{id}`
- `DELETE /service/local/syncer/dlq`

`/syncer/status` includes a `recentSuccesses` array (latest entries, most recent first).
Each entry includes `id`, `repositoryId`, `path`, `targets`, and parsed `groupId/artifactId/version` when available.

## Scripts

- Build/deploy: `nexus-syncer-plugin/build-bundle.sh`, `scripts/deploy-plugin.sh`
- Smoke/E2E: `integration-test.sh`, `e2e-test.sh`, `snapshot-test.sh`
- Queue monitoring: `monitor.sh`, `monitor-ui/server.sh`
  - Note: these tools assume the legacy SQLite queue layout and are not compatible with the current file-based queue.

## Testing

### Local Docker E2E
```bash
docker-compose up -d
./e2e-test.sh
```

### Unit Tests
```bash
cd nexus-syncer-plugin
mvn test
```
Note: use Maven 3.0.5 and Java 8 for the Nexus 2 plugin lifecycle.

### Smoke Test (Nexus 2 only)
```bash
./integration-test.sh
```

### Snapshot/Concurrency Coverage
```bash
./snapshot-test.sh
```

### Manual Validation Checklist
- Verify plugin loads and logs: `ConfigLoader initialized with configDir=...`
- Confirm status API: `GET /service/local/syncer/status`
- Push a release and a snapshot artifact to Nexus 2
- Confirm Nexus 3 has both artifacts in the expected repositories

## Storage Override Support

If a Nexus 2 repository uses "Override Local Storage Location", the plugin resolves the effective storage path via
Nexus APIs. This avoids "artifact content not found" errors when storage is not under `${nexus.work}/storage/{repoId}`.

## Troubleshooting

See `TROUBLESHOOTING.md` for common issues and fixes.

## Contributing

See `CONTRIBUTING.md` for guidelines and the testing checklist.

## License

MIT. See `LICENSE`.
