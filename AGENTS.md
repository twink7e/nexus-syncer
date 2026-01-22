# Repository Guidelines

## Project Structure & Module Organization
- `nexus-syncer-plugin/` is the primary codebase (Nexus 2 plugin), with `src/main/java` for sources, `src/test/java` for JUnit tests, and `syncer-config.yaml.example` for config.
- `scripts/` and root `*.sh` files hold build/deploy and test workflows (bundle creation, integration, E2E, snapshot tests).
- `docker-compose.yml` provisions local Nexus 2/3 containers for integration/E2E.
- `monitor-ui/` contains a lightweight UI and server script for queue monitoring.
- `nexus-oss-src/` and `nexus-replication-plugin-reference/` are reference codebases; avoid editing unless the task requires it.

## Build, Test, and Development Commands
- `docker-compose up -d`: start Nexus 2/3 containers for local testing.
- `cd nexus-syncer-plugin && mvn clean package`: build the plugin JAR (Java 8, Maven 3.0.5 preferred).
- `./scripts/deploy-plugin.sh`: build, bundle, deploy to `nexus2-source`, and restart (use `--skip-build` or `--no-restart` as needed).
- `./integration-test.sh`: quick smoke test against local Nexus 2.
- `./e2e-test.sh` and `./snapshot-test.sh`: broader end-to-end and concurrency coverage.
- `./monitor.sh /path/to/syncer-queue.db 5`: terminal queue monitor; `monitor-ui/server.sh <db> [port]` for the UI.

## Coding Style & Naming Conventions
- Java style follows 4-space indentation, braces on the same line, and SLF4J logging.
- Packages use `com.taovip.nexus.syncer.*`; classes use `UpperCamelCase`, methods `lowerCamelCase`, constants `UPPER_SNAKE_CASE`.
- Tests end with `*Test` and live under `nexus-syncer-plugin/src/test/java`.

## Testing Guidelines
- Unit tests use JUnit 4 and Mockito; run with `mvn test`.
- No enforced coverage gate; add tests for new behavior and bug fixes.
- Use Docker-based scripts for integration/E2E validation when touching sync logic or deployment.

## Commit & Pull Request Guidelines
- Git history uses short, imperative summaries; optional conventional prefix for fixes (e.g., `fix: handle multipart body`).
- PRs should include: what changed, why, how to test (commands + results), and config/deploy notes if relevant.
- Include a screenshot or GIF when changing `monitor-ui/`.

## Configuration & Secrets
- Runtime config lives at `$NEXUS_WORK/conf/syncer-config.yaml`; prefer `${env:VAR}` for credentials.
- Avoid committing real credentials; `test-deploy.sh` contains example values that should stay local-only.
