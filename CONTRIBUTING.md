# Contributing

Thanks for helping improve Nexus Syncer! This repo hosts a Nexus 2 plugin that syncs artifacts to Nexus 3.

## Quick Start

1. Requirements:
   - Java 8
   - Maven 3.0.5 (newer versions may fail with the Nexus 2 plugin lifecycle)
2. Build the plugin bundle:
   - `cd nexus-syncer-plugin`
   - `./build-bundle.sh`
3. Unit tests:
   - `mvn test`
4. Integration/E2E:
   - `docker-compose up -d`
   - `./integration-test.sh`
   - `./e2e-test.sh`
   - `./snapshot-test.sh`

## Coding Style

- 4-space indentation, braces on the same line.
- Use SLF4J logging.
- Packages use `com.taovip.nexus.syncer.*`.
- Tests live under `nexus-syncer-plugin/src/test/java` and end with `*Test`.

## Documentation Expectations

- Keep `README.md` and `README.zh.md` aligned for user-facing changes.
- Update config examples when adding or changing options.
- Avoid editing `nexus-oss-src/` and `nexus-replication-plugin-reference/` unless the change explicitly requires it.

## Pull Request Checklist

- Explain what changed and why.
- List tests run (commands + results).
- Note any config or deployment considerations.

## Security and Secrets

- Do not commit real credentials.
- Prefer `${env:VAR}` placeholders in config samples.
