# Nexus Syncer Plugin (Nexus 2)

跨地域 Nexus 包同步插件，将 Nexus 2 的包自动推送到 Nexus 3。

完整文档：
- `../README.md` (English)
- `../README.zh.md` (中文)

## 功能特性

- ⚡ **事件驱动**：包上传后立即触发同步，无轮询延迟
- 🔄 **指数退避重试**：失败自动重试，最多 5 次
- 💾 **持久化队列**：磁盘持久化（文件队列），重启不丢失任务
- 📊 **健康检查**：REST API 查看同步状态
- 🛡️ **死信队列**：多次失败的任务单独管理

## 架构

```
Nexus 2 ──(EventBus)──→ Syncer 插件 ──(REST API)──→ Nexus 3
                              │
                              ├── SyncEventListener (事件监听)
                              ├── SqliteTaskQueue (文件队列实现)
                              ├── SyncWorker (同步线程)
                              └── Nexus3HttpClient (HTTP 推送)
```

## 安装

1. 构建插件包：
```bash
cd nexus-syncer-plugin
./build-bundle.sh
```

2. 安装到 Nexus 2：
```bash
unzip -o target/nexus-syncer-plugin-1.0.0-SNAPSHOT-bundle.zip \
  -d $NEXUS_WORK/plugin-repository/
```

3. 创建配置文件：
```bash
cp syncer-config.yaml.example \
   $NEXUS_HOME/sonatype-work/nexus/conf/syncer-config.yaml
# 编辑配置文件，填入实际的 Nexus 地址和认证信息
```
配置目录由 `nexus.work` 决定。如果不确定路径，查看日志：
`ConfigLoader initialized with configDir=...`
支持的配置文件：
- `syncer-config.yaml` (推荐)
- `syncer-config.yml`
- `syncer.properties` (兼容旧格式，优先级最低)

4. 重启 Nexus 2

## 配置说明

```yaml
syncer:
  source:
    repositories:
      - releases      # 要同步的仓库列表
      - snapshots

  targets:
    - name: nexus3-primary
      url: http://nexus3:8081
      repositoryId: releases
      username: sync-user
      password: ${env:SYNC_PASSWORD}  # 支持环境变量

  worker:
    threads: 4
    maxRetries: 5
    retryBackoffMs: 1000
```

## REST API

### 状态查询
```bash
curl -u <user>:<password> http://nexus2:8081/nexus/service/local/syncer/status
```

响应：
```json
{
  "pending": 0,
  "processing": 0,
  "dlq": 0,
  "totalSynced": 100,
  "totalFailed": 2,
  "progress": 98.0,
  "ratePerMinute": 15.5,
  "status": "idle"
}
```

### Web 控制台
```
http://nexus2:8081/nexus/service/local/syncer/console
```

提供可视化界面，实时显示同步进度和 DLQ 管理。
包含最近成功同步记录列表。

## 项目结构

```
nexus-syncer-plugin/
├── pom.xml
├── syncer-config.yaml.example
└── src/main/java/com/taovip/nexus/syncer/
    ├── plugin/NexusSyncerPlugin.java    # 插件入口
    ├── event/SyncEventListener.java     # 事件监听
    ├── sync/SyncWorker.java             # 同步线程
    ├── sync/Nexus3HttpClient.java       # HTTP 客户端
    ├── queue/TaskQueue.java             # 队列接口
    ├── queue/SqliteTaskQueue.java       # 文件队列实现
    ├── config/SyncerConfig.java         # 配置模型
    ├── config/ConfigLoader.java         # 配置加载
    ├── model/SyncTask.java              # 任务模型
    ├── model/MavenArtifact.java         # 包信息模型
    └── rest/HealthResource.java         # 健康检查
```

## 开发

需要 Nexus 2.14 SDK，从 Sonatype 仓库获取：

```bash
mvn clean package -DskipTests
```

## License

MIT
