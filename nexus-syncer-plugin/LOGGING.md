# 日志配置指南

Nexus Syncer 插件使用 SLF4J 日志框架，日志输出由 Nexus 2 的 Logback 配置统一管理。

## 插件日志分类

| Logger | 说明 |
|--------|------|
| `com.taovip.nexus.syncer` | 插件根日志 |
| `com.taovip.nexus.syncer.worker` | 同步工作线程日志 |
| `com.taovip.nexus.syncer.queue` | SQLite 队列操作日志 |
| `com.taovip.nexus.syncer.maintenance` | 数据库维护任务日志 |

## 调整日志级别

### 方法 1：通过 Nexus 管理界面

1. 登录 Nexus 2 管理控制台
2. 进入 **Administration** → **Logging**
3. 添加或修改 `com.taovip.nexus.syncer` 的日志级别

### 方法 2：修改 logback.xml

编辑 `$NEXUS_HOME/conf/logback.xml`，添加：

```xml
<!-- Syncer 插件日志配置 -->
<logger name="com.taovip.nexus.syncer" level="INFO" />

<!-- 调试模式 - 详细日志 -->
<!-- <logger name="com.taovip.nexus.syncer" level="DEBUG" /> -->

<!-- 仅记录警告和错误 -->
<!-- <logger name="com.taovip.nexus.syncer" level="WARN" /> -->
```

## 日志轮转

Nexus 2 默认使用 RollingFileAppender，日志轮转策略通常如下：

```xml
<appender name="FILE" class="ch.qos.logback.core.rolling.RollingFileAppender">
    <file>${nexus.log-config-dir}/../logs/nexus.log</file>
    <rollingPolicy class="ch.qos.logback.core.rolling.TimeBasedRollingPolicy">
        <fileNamePattern>${nexus.log-config-dir}/../logs/nexus-%d{yyyy-MM-dd}.log.gz</fileNamePattern>
        <maxHistory>30</maxHistory>
        <totalSizeCap>1GB</totalSizeCap>
    </rollingPolicy>
    <encoder>
        <pattern>%d{ISO8601} %-5level [%thread] %logger - %msg%n</pattern>
    </encoder>
</appender>
```

### 推荐配置

| 参数 | 推荐值 | 说明 |
|------|--------|------|
| `maxHistory` | 30 | 保留 30 天日志 |
| `totalSizeCap` | 1GB | 日志总大小上限 |

## 独立日志文件（可选）

如需将 Syncer 插件日志输出到独立文件：

```xml
<!-- Syncer 插件独立日志 -->
<appender name="SYNCER" class="ch.qos.logback.core.rolling.RollingFileAppender">
    <file>${nexus.log-config-dir}/../logs/syncer.log</file>
    <rollingPolicy class="ch.qos.logback.core.rolling.TimeBasedRollingPolicy">
        <fileNamePattern>${nexus.log-config-dir}/../logs/syncer-%d{yyyy-MM-dd}.log.gz</fileNamePattern>
        <maxHistory>60</maxHistory>
    </rollingPolicy>
    <encoder>
        <pattern>%d{ISO8601} %-5level [%thread] %logger{36} - %msg%n</pattern>
    </encoder>
</appender>

<logger name="com.taovip.nexus.syncer" level="INFO" additivity="false">
    <appender-ref ref="SYNCER" />
</logger>
```

## 常见问题

### Q: 日志太多怎么办？

将日志级别设为 `WARN`：
```xml
<logger name="com.taovip.nexus.syncer" level="WARN" />
```

### Q: 如何查看详细调试信息？

将日志级别设为 `DEBUG`：
```xml
<logger name="com.taovip.nexus.syncer" level="DEBUG" />
```

> ⚠️ **注意**：DEBUG 级别会产生大量日志，建议仅在排查问题时开启。
