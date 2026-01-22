# Nexus Syncer

Nexus Syncer 是一个 Nexus 2 插件，用于捕获仓库事件并将构件推送到 Nexus 3。适用于跨地域同步、
迁移与灾备场景，支持事件驱动同步、失败重试与 DLQ 管理。

## 功能特性

- 事件驱动同步（Nexus 2 hosted 仓库）
- 指数退避重试与 DLQ 追踪
- 磁盘持久化队列（重启不丢任务）
- Snapshot/Release 自动路由与仓库映射
- 状态 API 与控制台（支持 DLQ 操作）

## 工作原理

```
Nexus 2 (EventBus)
   -> SyncEventListener
   -> TaskQueue (磁盘持久化)
   -> SyncWorker
   -> Nexus 3 HTTP PUT
```

## 环境要求

- Nexus 2.14.x（插件运行）
- Nexus 3.x（目标端）
- Java 8
- Maven 3.0.5（构建）

## 快速开始

1. 构建插件包：
```
cd nexus-syncer-plugin
./build-bundle.sh
```

2. 部署到 Nexus 2（必须是 bundle 目录，而不是单独 JAR）：
```
unzip -o target/nexus-syncer-plugin-1.0.0-SNAPSHOT-bundle.zip \
  -d $NEXUS_WORK/plugin-repository/
```

3. 在 `${nexus.work}/conf/syncer-config.yaml` 创建配置并重启 Nexus 2。

> 配置目录由 `nexus.work` 决定（依次尝试 `nexus.work`、`nexus-work`、`NEXUS_WORK`）。
> 可在日志里查看 `ConfigLoader initialized with configDir=...`。

## 配置说明

支持的配置文件（优先级从高到低）：
- `syncer-config.yaml`（推荐）
- `syncer-config.yml`
- `syncer.properties`（旧格式）

示例：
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

占位符支持：
- `${env:VAR}` 读取环境变量
- `${nexus.work}` 读取实际工作目录

说明：
- `source.repositories` 建议填写 Nexus 2 的 hosted 仓库，proxy/group 不建议同步。

### Snapshot 路由规则

- 版本号以 `-SNAPSHOT` 结尾时，路由顺序为：
  1) `repositoryMapping.snapshots`
  2) `repositoryId` 包含 `snapshot` 的仓库
  3) `maven-snapshots` 作为最终兜底
- 非 SNAPSHOT 版本使用 `repositoryId` 或对应的映射。

### 队列存储说明

队列为**文件持久化**（非真正 SQLite）。`queue.dbPath` 用于定位队列目录，实际文件为：

- `sync_queue.dat`
- `dlq.dat`

## 控制台与 API

控制台：
```
http://<nexus2>/nexus/service/local/syncer/console
```
包含“最近成功同步”列表，展示最新同步记录。

常用接口：
- `GET /service/local/syncer/status`
- `GET /service/local/syncer/dlq?limit=50`
- `POST /service/local/syncer/dlq/{id}/retry`
- `POST /service/local/syncer/dlq/retry-all`
- `DELETE /service/local/syncer/dlq/{id}`
- `DELETE /service/local/syncer/dlq`

`/syncer/status` 会包含 `recentSuccesses` 数组（最新记录，按时间倒序）。

## 脚本与工具

- 构建/部署：`nexus-syncer-plugin/build-bundle.sh`、`scripts/deploy-plugin.sh`
- 验证/测试：`integration-test.sh`、`e2e-test.sh`、`snapshot-test.sh`
- 队列监控：`monitor.sh`、`monitor-ui/server.sh`
  - 说明：这些工具依赖旧的 SQLite 队列结构，与当前文件队列不兼容。

## 覆盖存储路径的支持

如果 Nexus 2 仓库开启了 "Override Local Storage Location"，构件会存放在自定义路径中。
插件会通过 Nexus API 解析实际存储路径，避免默认 `${nexus.work}/storage/{repoId}` 导致的读取失败。

## 排障

常见问题与修复方法见 `TROUBLESHOOTING.md`。

## License

MIT
