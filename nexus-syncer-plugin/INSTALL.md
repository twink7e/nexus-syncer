# Nexus Syncer Plugin 安装与配置指南

## 概述

Nexus Syncer Plugin 是一个用于将 Nexus 2 仓库中的 Maven 构件自动同步到 Nexus 3 的插件。支持增量同步、失败重试、死信队列(DLQ)管理和维护调度。

---

## 系统要求

| 组件 | 版本要求 |
|-----|---------|
| Nexus 2 | 2.14.x (已测试 2.14.15-01) |
| Nexus 3 | 3.x (已测试 3.64.0-04) |
| Java | 1.8+ |
| 磁盘空间 | 至少 500MB (用于 SQLite 队列数据库) |

---

## 安装步骤

### 1. 构建插件

#### 方式一：使用打包脚本（推荐）

```bash
cd nexus-syncer-plugin
chmod +x build-bundle.sh
./build-bundle.sh
```

脚本会自动完成编译、打包并生成 bundle：
```
target/nexus-syncer-plugin-1.0.0-SNAPSHOT-bundle.zip
```

#### 方式二：使用 Maven 3.0.5 手动打包

由于 Nexus 2 插件需要特殊的 bundle 结构，需要使用 Maven 3.0.5：

```bash
# 下载 Maven 3.0.5 (如果需要)
wget https://archive.apache.org/dist/maven/maven-3/3.0.5/binaries/apache-maven-3.0.5-bin.tar.gz
tar xzf apache-maven-3.0.5-bin.tar.gz -C /tmp/

# 设置 Java 1.8
export JAVA_HOME=$(/usr/libexec/java_home -v 1.8)

# 编译打包
/tmp/apache-maven-3.0.5/bin/mvn clean package -Dmaven.test.skip=true

# 复制依赖
/tmp/apache-maven-3.0.5/bin/mvn dependency:copy-dependencies \
    -DoutputDirectory=target/deps -DincludeScope=provided

# 创建 bundle 目录
mkdir -p target/plugin-bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/META-INF

# 复制 JAR 文件
cp target/nexus-syncer-plugin-1.0.0-SNAPSHOT.jar \
   target/deps/sqlite-jdbc-3.36.0.3.jar \
   target/deps/snakeyaml-1.29.jar \
   target/deps/jersey-client-1.19.jar \
   target/deps/jersey-core-1.19.jar \
   target/deps/httpmime-4.5.13.jar \
   target/deps/httpclient-4.5.13.jar \
   target/deps/httpcore-4.3.3.jar \
   target/deps/commons-codec-1.8.jar \
   target/plugin-bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/

# 提取 plugin.xml
unzip -j target/nexus-syncer-plugin-1.0.0-SNAPSHOT.jar \
   META-INF/nexus/plugin.xml \
   -d target/plugin-bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/

# 创建 OSGI MANIFEST.MF (关键!)
cat > target/plugin-bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT/META-INF/MANIFEST.MF << 'EOF'
Manifest-Version: 1.0
Bundle-SymbolicName: com.taovip.nexus.nexus-syncer-plugin
Bundle-Version: 1.0.0.SNAPSHOT
Bundle-ClassPath: nexus-syncer-plugin-1.0.0-SNAPSHOT.jar,sqlite-jdbc-3.36.0.3.jar,snakeyaml-1.29.jar,jersey-client-1.19.jar,jersey-core-1.19.jar,httpmime-4.5.13.jar,httpclient-4.5.13.jar,httpcore-4.3.3.jar,commons-codec-1.8.jar
Require-Bundle: org.sonatype.nexus.plugin-api;resolution:=optional
Bundle-ManifestVersion: 2
Export-Package: com.taovip.nexus.syncer,com.taovip.nexus.syncer.config,com.taovip.nexus.syncer.event,com.taovip.nexus.syncer.queue,com.taovip.nexus.syncer.sync,com.taovip.nexus.syncer.worker

EOF

# 打包成 ZIP
cd target/plugin-bundle
zip -r ../nexus-syncer-plugin-1.0.0-SNAPSHOT-bundle.zip nexus-syncer-plugin-1.0.0-SNAPSHOT
```

### 2. 部署到 Nexus 2

#### Bundle 目录结构

```
nexus-syncer-plugin-1.0.0-SNAPSHOT/
├── META-INF/
│   └── MANIFEST.MF          # OSGI Bundle 头 (必须!)
├── plugin.xml               # Nexus 插件元数据
├── nexus-syncer-plugin-1.0.0-SNAPSHOT.jar
├── sqlite-jdbc-3.36.0.3.jar
├── snakeyaml-1.29.jar
├── jersey-client-1.19.jar
├── jersey-core-1.19.jar
├── httpmime-4.5.13.jar
├── httpclient-4.5.13.jar
├── httpcore-4.3.3.jar
└── commons-codec-1.8.jar
```

#### 部署命令

```bash
# 上传 bundle
scp target/nexus-syncer-plugin-1.0.0-SNAPSHOT-bundle.zip \
    root@nexus-server:/tmp/

# 在 Nexus 服务器上解压部署
ssh root@nexus-server
cd /path/to/sonatype-work/plugin-repository
rm -rf nexus-syncer-plugin-*
unzip /tmp/nexus-syncer-plugin-1.0.0-SNAPSHOT-bundle.zip
```

**Docker 部署方式：**

```bash
# 复制到 Docker 容器
docker cp target/plugin-bundle/nexus-syncer-plugin-1.0.0-SNAPSHOT \
   nexus2-container:/sonatype-work/plugin-repository/
```

### 3. 创建配置文件

在 Nexus 2 的 `conf` 目录下创建 `syncer-config.yaml`：

```bash
# 本地安装
/opt/nexus/conf/syncer-config.yaml

# Docker 安装 (挂载卷)
/nexus-data/conf/syncer-config.yaml
```
也支持：
- `syncer-config.yml`
- `syncer.properties` (旧格式，优先级最低)

> 配置目录由 `nexus.work` 决定。如果日志显示 `configDir=/sonatype-work/conf`，
> 请设置 `-Dnexus.work=/data/sonatype-work/nexus` 或 `NEXUS_WORK` 并重启。

### 4. 重启 Nexus 2

```bash
# 使用服务管理
systemctl restart nexus

# 或者使用 Nexus 脚本
/opt/nexus/bin/nexus restart

# Docker 方式
docker restart nexus2-container
```

---

## 配置说明

### 完整配置示例

```yaml
# syncer-config.yaml

syncer:
  # 源 Nexus 2 配置
  source:
    url: "http://localhost:8181/nexus"
    # 需要同步的仓库列表
    repositories:
      - "releases"
      - "snapshots"
      - "thirdparty"

  # 目标 Nexus 3 配置 (支持多个目标)
  targets:
    - name: "nexus3-primary"
      url: "http://nexus3.example.com:8081"
      username: "admin"
      password: "admin123"
      repositoryId: "maven-releases"
      # 仓库映射规则 (可选)
      repositoryMapping:
        releases: "maven-releases"
      snapshots: "maven-snapshots"
      thirdparty: "maven-thirdparty"
    # 超时设置 (毫秒)
    connectionTimeout: 30000
    socketTimeout: 60000

  - name: "nexus3-backup"
    url: "http://nexus3-backup.example.com:8081"
    username: "admin"
    password: "backup123"
    repositoryId: "maven-releases"

# 工作线程配置
worker:
  # 并发线程数
  threads: 4
  # 最大重试次数
  maxRetries: 3
  # 重试退避时间 (毫秒)
  retryBackoffMs: 5000
  # 队列轮询间隔 (毫秒)
  pollIntervalMs: 1000

# 队列配置
queue:
  # SQLite 数据库路径
  dbPath: "/nexus-data/syncer-queue.db"
  # 批量获取大小
  batchSize: 100

# 维护配置
maintenance:
  # 是否启用自动维护
  enabled: true
  # DLQ 保留天数
  dlqRetentionDays: 30
  # VACUUM 间隔 (小时)
  vacuumIntervalHours: 24
  # 数据库大小警告阈值 (字节)
  dbSizeWarningThreshold: 1073741824  # 1GB
```

### 配置项详解

#### source (源配置)

| 参数 | 类型 | 必填 | 说明 |
|-----|------|-----|------|
| url | String | 是 | Nexus 2 服务器 URL |
| repositories | List | 是 | 需要监控同步的仓库列表 |

#### targets (目标配置)

| 参数 | 类型 | 必填 | 说明 |
|-----|------|-----|------|
| name | String | 是 | 目标名称（用于日志和监控） |
| url | String | 是 | Nexus 3 服务器 URL |
| username | String | 是 | 认证用户名 |
| password | String | 是 | 认证密码 |
| repositoryId | String | 是 | 默认目标仓库 ID |
| repositoryMapping | Map | 否 | 源仓库到目标仓库的映射 |
| connectionTimeout | Integer | 否 | 连接超时 (默认 30000ms) |
| socketTimeout | Integer | 否 | 读取超时 (默认 60000ms) |

#### worker (工作线程配置)

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|-----|------|-----|-------|------|
| threads | Integer | 否 | 4 | 并发工作线程数 |
| maxRetries | Integer | 否 | 3 | 最大重试次数 |
| retryBackoffMs | Integer | 否 | 5000 | 重试间隔(毫秒) |
| pollIntervalMs | Integer | 否 | 1000 | 队列轮询间隔(毫秒) |

#### maintenance (维护配置)

| 参数 | 类型 | 默认值 | 说明 |
|-----|------|-------|------|
| enabled | Boolean | true | 是否启用自动维护 |
| dlqRetentionDays | Integer | 30 | DLQ 记录保留天数 |
| vacuumIntervalHours | Integer | 24 | SQLite VACUUM 间隔 |
| dbSizeWarningThreshold | Long | 1GB | 数据库大小警告阈值 |

---

## Nexus 3 准备工作

### 1. 配置仓库允许重新部署

对于 Snapshot 仓库，需要确保允许重新部署：

1. 登录 Nexus 3 管理界面
2. 进入 **Administration → Repositories**
3. 编辑 `maven-snapshots` 仓库
4. 确保 **Deployment policy** 设置为 `Allow redeploy`

### 2. 创建专用同步用户 (推荐)

1. 进入 **Administration → Security → Users**
2. 创建新用户 `syncer`
3. 赋予以下权限：
   - `nx-repository-view-maven2-*-add`
   - `nx-repository-view-maven2-*-edit`

---

## 验证安装

### 1. 检查插件加载

查看 Nexus 2 日志：
```bash
tail -f /opt/sonatype-work/nexus/logs/nexus.log | grep -i syncer
```

成功加载时会看到：
```
INFO  [SyncerPlugin] Nexus Syncer Plugin initialized
INFO  [SyncEventListener] Started monitoring repositories: [releases, snapshots]
```

### 2. 访问管理 API

```bash
# 获取同步状态
curl http://localhost:8181/nexus/service/local/syncer/status

# 获取队列统计
curl http://localhost:8181/nexus/service/local/syncer/queue/stats
```

### 3. 访问 Web 控制台

打开浏览器访问：
```
http://localhost:8181/nexus/service/local/syncer/console
```

---

## REST API 参考

### 状态接口

| 方法 | 路径 | 说明 |
|-----|------|------|
| GET | `/syncer/status` | 获取插件状态 |
| GET | `/syncer/queue/stats` | 获取队列统计信息 |
| GET | `/syncer/dlq?limit=100` | 获取死信队列任务 |

### 管理接口

| 方法 | 路径 | 说明 |
|-----|------|------|
| POST | `/syncer/dlq/retry/{id}` | 重试单个 DLQ 任务 |
| POST | `/syncer/dlq/retry-all` | 重试所有 DLQ 任务 |
| DELETE | `/syncer/dlq/{id}` | 删除 DLQ 任务 |
| POST | `/syncer/maintenance/vacuum` | 手动触发 VACUUM |
| POST | `/syncer/maintenance/cleanup?days=30` | 清理过期 DLQ |

---

## 日志配置

在 Nexus 2 的 `logback.xml` 中添加：

```xml
<!-- Syncer Plugin 日志 -->
<logger name="com.taovip.nexus.syncer" level="INFO" additivity="false">
    <appender-ref ref="FILE"/>
</logger>

<!-- 调试模式 (生产环境建议关闭) -->
<logger name="com.taovip.nexus.syncer" level="DEBUG" additivity="false">
    <appender-ref ref="FILE"/>
</logger>
```

---

## 故障排查

### 常见问题

#### 1. 同步任务卡住

**症状**: 队列中任务持续增长，但没有同步到 Nexus 3

**解决方案**:
```bash
# 检查 Nexus 3 连接
curl -u admin:password http://nexus3:8081/service/rest/v1/status

# 重启同步工作线程
curl -X POST http://localhost:8181/nexus/service/local/syncer/worker/restart
```

#### 2. DLQ 任务过多

**症状**: 死信队列中有大量失败任务

**解决方案**:
```bash
# 查看失败原因
curl http://localhost:8181/nexus/service/local/syncer/dlq?limit=10 | jq

# 修复问题后批量重试
curl -X POST http://localhost:8181/nexus/service/local/syncer/dlq/retry-all
```

#### 3. 数据库文件过大

**症状**: SQLite 数据库文件超过 1GB

**解决方案**:
```bash
# 手动触发 VACUUM
curl -X POST http://localhost:8181/nexus/service/local/syncer/maintenance/vacuum

# 清理过期 DLQ
curl -X POST http://localhost:8181/nexus/service/local/syncer/maintenance/cleanup?days=7
```

---

## 性能调优

### 高并发场景

```yaml
worker:
  threads: 8           # 增加线程数
  pollIntervalMs: 500  # 减少轮询间隔
  
queue:
  batchSize: 200       # 增加批量获取大小
```

### 低延迟场景

```yaml
worker:
  retryBackoffMs: 1000  # 减少重试间隔
  pollIntervalMs: 100   # 减少轮询间隔
```

### 资源受限场景

```yaml
worker:
  threads: 2            # 减少线程数
  pollIntervalMs: 5000  # 增加轮询间隔
  
maintenance:
  vacuumIntervalHours: 72  # 减少 VACUUM 频率
```

---

## 升级指南

### 从旧版本升级

1. 停止 Nexus 2
2. 备份配置文件和数据库
   ```bash
   cp /nexus-data/syncer-queue.db /backup/
   cp /nexus/conf/syncer-config.yaml /backup/
   ```
3. 替换 JAR 文件
4. 启动 Nexus 2
5. 验证同步功能

### 数据库迁移

SQLite 数据库会自动升级，无需手动操作。

---

## 技术支持

- **项目地址**: /Users/sean/work/taovip-code/nexus-syncer
- **问题反馈**: 创建 Issue 描述问题
- **日志收集**: 提供 `nexus.log` 中的相关错误信息

---

## 附录：Docker Compose 快速部署

```yaml
version: '3.8'

services:
  nexus2:
    image: sonatype/nexus:2.14.15-01
    container_name: nexus2-source
    ports:
      - "8181:8081"
    volumes:
      - nexus2-data:/sonatype-work
      - ./nexus-syncer-plugin-1.0.0-SNAPSHOT.jar:/sonatype-work/nexus/plugin-repository/nexus-syncer-plugin.jar
      - ./syncer-config.yaml:/sonatype-work/nexus/conf/syncer-config.yaml
    environment:
      - JAVA_OPTS=-Xmx1g

  nexus3:
    image: sonatype/nexus3:3.64.0
    container_name: nexus3-target
    ports:
      - "8082:8081"
    volumes:
      - nexus3-data:/nexus-data

volumes:
  nexus2-data:
  nexus3-data:
```

启动命令：
```bash
docker compose up -d
```
