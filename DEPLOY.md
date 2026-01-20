# Nexus Syncer Plugin 部署指南

## 1. 构建插件

```bash
cd nexus-syncer-plugin

# 运行测试并构建
mvn clean package -DskipTests

# 生成的 JAR 包位于:
# target/nexus-syncer-plugin-1.0.0-SNAPSHOT.jar
```

## 2. 部署到 Nexus 2

### 2.1 停止 Nexus

```bash
# 在杭州 Nexus 服务器上执行
cd /path/to/nexus
./bin/nexus stop
```

### 2.2 复制插件

```bash
# 复制 JAR 到 plugin-repository 目录
cp target/nexus-syncer-plugin-1.0.0-SNAPSHOT.jar \
   /path/to/sonatype-work/nexus/plugin-repository/
```

### 2.3 创建配置文件

```bash
# 在 Nexus 工作目录下创建配置
vi /path/to/sonatype-work/nexus/conf/syncer-config.yaml
```

配置内容见下方 "配置文件示例"。

### 2.4 启动 Nexus

```bash
./bin/nexus start

# 查看日志确认插件加载
tail -f /path/to/sonatype-work/nexus/logs/nexus.log | grep -i syncer
```

## 3. 配置文件

配置文件路径: `$NEXUS_WORK/conf/syncer-config.yaml`

### 3.1 完整配置示例

```yaml
# Nexus Syncer Plugin Configuration

syncer:
  # 源 Nexus 2 配置 (杭州)
  source:
    url: http://localhost:8081/nexus
    repositories:
      - releases      # 发布版仓库
      - snapshots     # 快照版仓库
      - thirdparty    # 第三方依赖仓库

  # 目标 Nexus 3 配置 (新加坡)
  targets:
    - name: singapore-releases
      url: https://nexus-sg.your-company.com
      repositoryId: maven-releases    # Nexus 3 中的仓库名
      username: sync-admin
      password: ${env:NEXUS_SG_PASSWORD}  # 使用环境变量
      format: maven2

    - name: singapore-snapshots
      url: https://nexus-sg.your-company.com
      repositoryId: maven-snapshots
      username: sync-admin
      password: ${env:NEXUS_SG_PASSWORD}
      format: maven2

  # 同步线程配置
  worker:
    threads: 4              # 并发线程数
    maxRetries: 5           # 最大重试次数
    retryBackoffMs: 1000    # 重试间隔 (毫秒)
    pollIntervalMs: 100     # 队列轮询间隔

  # 持久化队列
  queue:
    type: sqlite
    dbPath: ${nexus.work}/db/syncer-queue.db
```

### 3.2 配置项说明

| 配置项 | 说明 | 示例值 |
|--------|------|--------|
| `targets[].url` | 新加坡 Nexus 3 地址 | `https://nexus-sg.company.com` |
| `targets[].repositoryId` | 目标仓库 ID | `maven-releases` |
| `targets[].username` | 认证用户名 | `sync-admin` |
| `targets[].password` | 认证密码 (支持环境变量) | `${env:NEXUS_SG_PASSWORD}` |
| `worker.threads` | 同步线程数 | `4` |
| `worker.maxRetries` | 失败重试次数 | `5` |

### 3.3 设置环境变量

```bash
# 在 Nexus 启动脚本或系统环境中设置
export NEXUS_SG_PASSWORD="your-password-here"
```

或者在 Nexus 启动脚本 (`bin/nexus`) 中添加:
```bash
NEXUS_SG_PASSWORD="your-password-here"
export NEXUS_SG_PASSWORD
```

## 4. 在 Nexus 3 (新加坡) 创建用户

登录新加坡 Nexus 3 管理界面:

1. **Security** → **Users** → **Create local user**
2. User ID: `sync-admin`
3. Password: 设置安全密码
4. Status: `Active`
5. Roles: 分配 `nx-repository-admin-maven2-*-*` 角色

## 5. 验证部署

### 5.1 检查插件加载

```bash
# 查看日志
grep -i syncer /path/to/sonatype-work/nexus/logs/nexus.log
```

应该看到:
```
INFO  [syncer] - Nexus Syncer Plugin starting...
INFO  [syncer] - SQLite queue initialized
INFO  [syncer] - Syncer plugin started successfully
```

### 5.2 访问管理控制台

浏览器访问:
```
http://杭州nexus地址:8081/nexus/service/local/syncer/console
```

### 5.3 检查健康状态

```bash
curl -u admin:admin123 \
  http://localhost:8081/nexus/service/local/syncer/status
```

响应:
```json
{
  "pending": 0,
  "processing": 0,
  "dlq": 0,
  "status": "idle"
}
```

## 6. 测试同步

### 6.1 上传测试构件到杭州 Nexus 2

```bash
mvn deploy:deploy-file \
  -DgroupId=com.test \
  -DartifactId=sync-test \
  -Dversion=1.0.0 \
  -Dpackaging=jar \
  -Dfile=test.jar \
  -DrepositoryId=releases \
  -Durl=http://杭州nexus:8081/nexus/content/repositories/releases
```

### 6.2 检查同步状态

```bash
# 查看队列状态
curl http://杭州nexus:8081/nexus/service/local/syncer/status
```

### 6.3 验证新加坡 Nexus 3

```bash
curl -u sync-admin:password \
  https://nexus-sg.company.com/service/rest/v1/search?repository=maven-releases&group=com.test
```

## 7. 故障排查

### 问题: 同步失败

1. 检查 DLQ:
   ```bash
   curl http://杭州nexus:8081/nexus/service/local/syncer/dlq
   ```

2. 查看错误日志:
   ```bash
   tail -100 /path/to/logs/nexus.log | grep -i error
   ```

3. 重推失败任务:
   ```bash
   curl -X POST http://杭州nexus:8081/nexus/service/local/syncer/dlq/retry-all
   ```

### 问题: 连接新加坡 Nexus 失败

1. 测试网络连通性:
   ```bash
   curl -v https://nexus-sg.company.com/service/rest/v1/status
   ```

2. 验证认证:
   ```bash
   curl -u sync-admin:password https://nexus-sg.company.com/service/rest/v1/status
   ```

### 问题: 队列积压

调整 `worker.threads` 增加并发数:
```yaml
worker:
  threads: 8  # 增加到 8 个线程
```
