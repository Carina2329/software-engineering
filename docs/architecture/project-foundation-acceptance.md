# 项目搭建与数据持久化验收汇总（3、4、5、8、10、13）

## 1. 范围与分工

本板块共 13 项：

- 刘负责：1、2、6、7、9、11、12。
- 谷负责：3、4、5、8、10、13。

本汇总只覆盖 3、4、5、8、10、13，不扩张到参数校验、REST、MyBatis-Plus、
数据库表设计或事务回滚。公共 OpenAPI、SQL、`application.yml`、`pom.xml` 未直接
修改；HikariCP 与存储环境变量配置在本文给出建议，由组长统一应用。

## 2. 指标与证据总表

| 指标 | 代码位置 | 实现原理 | 验证/演示方式 | 已知边界 |
| --- | --- | --- | --- | --- |
| 3 包、类设计 | `search-sync/.../config、db、canal、document、elasticsearch、service、state`；`stream/.../config、event、function、redis、window、sink`；`StorageService/LocalStorage/SeaweedStorage`；`CanalConnectorEventReader` | 分层职责、接口隔离、适配器、条件装配、静态工厂、过滤器链 | 结合真实类和调用关系说明，不为评分额外造模式 | 不把静态工厂写成完整工厂方法模式；`NoOpSink` 只是数据流终端辅助组件 |
| 4 公共组件 | 团队公共：`Result`、`ErrorCode`、`TraceContext`、`StorageService`、`TraceIdFilter`、`JwtAuthenticationFilter`；模块内部：`JsonSupport`、`SyncSettings`、`RedisRecommendationKeys`、`RedisClients`、`NoOpSink` | 统一响应、错误码、trace_id、存储抽象、配置与 Key 生成 | 分别说明公共能力与模块内部工具，验证调用链 | 不把团队已有公共能力写成个人从零实现 |
| 5 阿里巴巴规范 | 限定范围源码，不修改 `pom.xml` | 使用临时 P3C-PMD 2.1.1 规则集扫描 | 见第 6 节 | 非 IDEA 插件界面结果，不代表整个项目全部合规 |
| 8 过滤器 | `TraceIdFilter`、`JwtAuthenticationFilter`、`SecurityConfig`、`TraceContext` | `OncePerRequestFilter` 过滤器链、MDC trace、JWT+Redis 会话校验 | 过滤器与安全链测试 `11/11`、RBAC 回归 `14/14` 通过，见第 5 节 | 不把团队已有过滤器写成个人从零实现 |
| 10 连接池与并发 | HikariCP 显式配置建议；`FoundationHikariConfigTest`；既有 Redis/数据库/消息流并发控制 | Hikari 负责连接复用与资源限制；业务并发由 Redis、数据库、消息流分别控制 | 固定建议参数的真实 MySQL 测试及 `contest-hikari - Start completed` 日志，见第 7 节 | 测试验证建议配置可创建连接池并查询，不代表当前 `application.yml` 已应用；公共配置由组长统一修改 |
| 13 存储适配 | `StorageService`、`LocalStorage`、`SeaweedStorage` | 统一接口 + `@ConditionalOnProperty` 条件装配；本地磁盘与 S3 兼容对象存储可切换 | 真实 local/SeaweedFS 上传、读取、删除 `2/2` 通过，见第 8 节 | 测试使用隔离桶和 `target` 临时目录；配置环境变量化待组长应用 |

## 3. 第3项：包、类与设计方式

按代码事实记录：

1. **接口隔离**
   - `StorageService` 隔离本地磁盘与 SeaweedFS。
   - `SearchIndexClient` / `MutableSearchIndexClient` 隔离 Elasticsearch HTTP 细节。
   - `ContestSearchSource` / `IncrementalContestSource` 隔离 MySQL 读取。
   - `CanalEventReader` 隔离 Canal 客户端。
   - `SyncStateStore` 隔离 checkpoint 持久化。

2. **适配器**
   - `CanalConnectorEventReader` 将 Canal 的 `Entry/RowChange/RowData` 转为内部
     `CanalMutation`、`CanalBatch`，上层不依赖 Canal 原始协议。

3. **条件装配**
   - `LocalStorage`：`@ConditionalOnProperty(name="storage.type", havingValue="local", matchIfMissing=true)`。
   - `SeaweedStorage`：`@ConditionalOnProperty(name="storage.type", havingValue="seaweedfs")`。

4. **静态工厂**
   - `SyncSettings.fromEnvironment()`。
   - `DocumentChange.upsert()/delete()`。
   - `SyncCheckpoint.starting()`。
   - 这些是简单静态构造入口，不表述为“完整工厂方法模式”。

5. **过滤器链**
   - `TraceIdFilter` 设置 trace_id、MDC 与响应头。
   - `JwtAuthenticationFilter` 解析 JWT、检查 Redis 会话并写入 SecurityContext。
   - 二者通过 `OncePerRequestFilter` 接入请求处理链。

6. **说明边界**
   - Spring Bean 默认为单例，不额外编写伪单例。
   - `NoOpSink` 只是窗口副作用完成后的末端组件，不作为重要设计模式宣传。

## 4. 第4项：公共组件与模块内部工具

### 团队已有公共能力

| 组件 | 作用 |
| --- | --- |
| `Result` | 统一 `code/message/data/trace_id` |
| `ErrorCode` | 业务码、HTTP 状态、可重试标记 |
| `TraceContext` | 请求级 trace_id 与 MDC |
| `TraceIdFilter` | 每请求只执行一次并清理上下文 |
| `JwtAuthenticationFilter` | Bearer JWT 与 Redis 会话验证 |
| `StorageService` | 文件存储抽象，业务不依赖具体存储 |

### search-sync / stream 模块内部组件

| 组件 | 作用 |
| --- | --- |
| `JsonSupport` | 同步模块统一 Jackson 配置 |
| `SyncSettings` / `CanalSettings` | 配置读取和边界校验 |
| `RedisRecommendationKeys` | 集中生成推荐 Redis Key |
| `RedisClients` | Flink 任务内创建 Jedis 连接池 |
| `NoOpSink` | 窗口结果写 Redis 后提供末端 Sink |

以上公共能力属于团队已有实现。本次工作是梳理调用关系、补充验证和现场说明，
不将 `TraceIdFilter`、`JwtAuthenticationFilter`、`Result`、`ErrorCode`、
`StorageService` 写成个人从零实现。

## 5. 第8项：过滤器链

代码入口：

- `backend/src/main/java/com/campus/contest/common/trace/TraceIdFilter.java`
- `backend/src/main/java/com/campus/contest/common/trace/TraceContext.java`
- `backend/src/main/java/com/campus/contest/security/JwtAuthenticationFilter.java`
- `backend/src/main/java/com/campus/contest/security/SecurityConfig.java`

执行顺序：

```text
请求
→ TraceIdFilter（HIGHEST_PRECEDENCE、OncePerRequestFilter）
   生成 trace_id，写入 MDC 和 X-Trace-Id
→ Spring Security FilterChain
→ JwtAuthenticationFilter
   公开认证路径跳过；其余请求解析 JWT、验证 Redis 会话
→ Controller
→ @PreAuthorize
→ finally 清理 MDC
```

实际测试输出（JDK 17）：

```text
Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

覆盖类：

- `TraceIdFilterTest`：5 项；
- `AuthHttpEndToEndTest`：3 项；
- `JwtServiceTest`：2 项；
- `SecurityConfigTest`：1 项。

最新 `develop` 已为 `RbacHttpAccessTest` 提供 `ContestAuthorizationService` Mock Bean。
开启 `RUN_RBAC_HTTP_TESTS=true` 实际重跑结果：

```text
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## 6. 第5项：阿里巴巴规范扫描

### 扫描方式与范围

共享执行环境没有 IDEA，本次使用临时工程运行官方 `com.alibaba.p3c:p3c-pmd:2.1.1`
规则集，未修改项目 `pom.xml`。这不是 IDEA 插件界面扫描，不宣称整个项目全部合规。

扫描范围共 57 个源文件：

- `search-sync/src/main/java`；
- `stream/src/main/java`；
- 相关公共类：`TraceContext`、`TraceIdFilter`、`JwtAuthenticationFilter`、
  `SecurityConfig`、`StorageService`、`LocalStorage`、`SeaweedStorage`；
- 本次新增测试：`FoundationStorageSwitchTest`（以及同一范围的新增测试类）。

### 工具结果

```text
PMD version: 6.55.0
扫描文件: 57
有告警文件: 46
告警总数: 132
```

规则分布：

| 规则 | 数量 |
| --- | ---: |
| 接口方法缺少 Javadoc 参数/返回值说明 | 46 |
| 类注释缺少 `@author` | 44 |
| 魔法值 | 29 |
| `HashMap` 初始化未指定容量 | 4 |
| 注释未使用 Javadoc 格式 | 2 |
| Service 命名以 Impl 结尾建议 | 2 |
| 复杂条件表达式 | 1 |
| 枚举常量缺少注释 | 1 |
| `equals` 调用方顺序 | 1 |
| 方法超过80行 | 1 |
| `switch` 缺少 `default` | 1 |

主要结论：

- 没有发现阻断性的安全、异常吞噬或并发缺陷；
- 多数是文档、魔法值和命名建议；
- `LocalStorage` / `SeaweedStorage` 的 `Impl` 命名建议、`NoOpSink`、枚举穷举 switch
  等属于可解释的规则取舍，不为扫描清零而破坏接口或可读性；
- 后续可在 IDEA 中用 Alibaba Java Coding Guidelines 插件对同一范围复核。

工具限制：

- P3C-PMD 2.1.1 原始依赖较旧，本次临时工程由 Maven PMD Plugin 3.21.2 运行于
  PMD 6.55.0；
- 扫描出现 12 条 `maximum Iterations exceeded` 规则执行中止，以及部分旧 XPath 属性
  弃用警告。因此该结果可作为问题发现和规范证据，不等同于 IDEA 插件、Java 17 的
  完整合规结论；
- 未向 `backend/pom.xml` 添加 Checkstyle/P3C 插件。

## 7. 第10项：HikariCP 与业务并发

### HikariCP 现状

Spring Boot 默认已经使用 HikariCP。本次不是新引入连接池，而是把隐式默认配置
显式化、可测试化。

边界说明：`FoundationHikariConfigTest` 验证的是“文档中的建议配置可以创建
HikariCP 并查询 MySQL”，不代表当前 `application.yml` 已经应用这些参数。
公共 `application.yml` 仍由组长统一修改；应用后由组长再跑真实应用上下文验证。

实际运行日志：

```text
com.zaxxer.hikari.HikariDataSource : contest-hikari - Starting...
com.zaxxer.hikari.pool.HikariPool   : contest-hikari - Added connection com.mysql.cj.jdbc.ConnectionImpl
com.zaxxer.hikari.HikariDataSource : contest-hikari - Start completed.
```

连接池确认发生在实际执行 `SELECT 1` 时，不是只看到应用启动横幅就判断成功。

### 建议由组长应用的公共配置

文件：`backend/src/main/resources/application.yml`

```yaml
spring:
  datasource:
    hikari:
      pool-name: ${DB_POOL_NAME:contest-hikari}
      minimum-idle: ${DB_POOL_MIN_IDLE:2}
      maximum-pool-size: ${DB_POOL_MAX_SIZE:10}
      connection-timeout: ${DB_POOL_CONNECTION_TIMEOUT_MS:30000}
      idle-timeout: ${DB_POOL_IDLE_TIMEOUT_MS:600000}
      max-lifetime: ${DB_POOL_MAX_LIFETIME_MS:1800000}
      validation-timeout: ${DB_POOL_VALIDATION_TIMEOUT_MS:5000}
      leak-detection-threshold: ${DB_POOL_LEAK_DETECTION_MS:60000}
      register-mbeans: ${DB_POOL_REGISTER_MBEANS:true}
```

### 新增验证

文件：`backend/src/test/java/com/campus/contest/config/FoundationHikariConfigTest.java`

开启方式：

```powershell
$env:RUN_FOUNDATION_HIKARI_TESTS='true'
$env:FOUNDATION_MYSQL_URL='jdbc:mysql://127.0.0.1:3306/contest_db?...'
$env:FOUNDATION_MYSQL_USERNAME='<local-mysql-user>'
$env:FOUNDATION_MYSQL_PASSWORD='<local-mysql-password>'
mvn -B -Dtest=FoundationHikariConfigTest test
```

数据库账号和密码只从本地环境变量注入，不写入仓库、PR 或日志。

上述 Hikari 池参数在测试注解中固定为建议默认值，不读取 `DB_POOL_*` 环境变量，
因此运行环境即使设置了不同的池参数，也不会导致测试断言与实际配置不一致。

实际结果：

```text
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

断言包含：

- `DataSource` 为 `HikariDataSource`；
- pool-name、min-idle、max-pool-size、connection-timeout、idle-timeout、
  max-lifetime、validation-timeout、leak-detection-threshold、register-mbeans；
- 真实执行 `SELECT 1`；
- `HikariPoolMXBean` 可读取且 `totalConnections >= 1`。

### 数据库连接池与业务并发分开说明

- **HikariCP**：连接复用、最大连接数、获取超时、连接寿命和泄漏检测。
- **Redis 限流/幂等**：验证码/OTP一次性消费、认证限流、`Idempotency-Key`。
- **数据库并发控制**：事务、条件更新、乐观锁、名额约束。
- **Kafka/Flink**：`event_id + Redis SET NX` 去重、事件时间窗口、Lua 原子写。

这些机制解决不同层面的资源与并发问题，不混称为“连接池能力”。

## 8. 第13项：本地与 SeaweedFS 适配

代码：

- `StorageService`：统一接口；
- `LocalStorage`：本地磁盘、相对 root、路径穿越校验；
- `SeaweedStorage`：S3 兼容对象接口，匿名模式或静态密钥模式；
- `@ConditionalOnProperty` 根据 `storage.type` 只装配一个实现。

### 建议由组长应用的公共配置

文件：`backend/src/main/resources/application.yml`

```yaml
storage:
  type: ${STORAGE_TYPE:seaweedfs}
  root: ${STORAGE_ROOT:data/storage}
  seaweedfs:
    endpoint: ${SEAWEEDFS_ENDPOINT:http://127.0.0.1:8333}
    bucket: ${SEAWEEDFS_BUCKET:contest-files}
    region: ${SEAWEEDFS_REGION:us-east-1}
    access-key: ${SEAWEEDFS_ACCESS_KEY:}
    secret-key: ${SEAWEEDFS_SECRET_KEY:}
    temp-dir: ${SEAWEEDFS_TEMP_DIR:data/storage/seaweed-temp}
```

说明：

- 默认本地目录改为 `data/storage`，默认临时目录改为 `data/storage/seaweed-temp`，
  不再写死 `D:/codex/storage`；
- 当前 `.gitignore` 还没有忽略 `storage/`，默认写成 `storage/local` 会产生未跟踪
  运行文件，因此建议使用 `data/`；组长应用公共配置时会同步补充 `data/` 忽略规则；
- endpoint、bucket、region、temp-dir、access-key、secret-key 全部可环境覆盖；
- 本地 SeaweedFS 匿名模式时 access-key、secret-key 保持空；
- 不把真实密钥提交仓库。

### 新增验证

文件：`backend/src/test/java/com/campus/contest/storage/FoundationStorageSwitchTest.java`

开启方式：

```powershell
$env:RUN_FOUNDATION_STORAGE_TESTS='true'
$env:FOUNDATION_SEAWEEDFS_ENDPOINT='http://127.0.0.1:8333'
$env:FOUNDATION_SEAWEEDFS_BUCKET='contest-files-foundation-test'
$env:FOUNDATION_SEAWEEDFS_REGION='us-east-1'
$env:FOUNDATION_SEAWEEDFS_ACCESS_KEY=''
$env:FOUNDATION_SEAWEEDFS_SECRET_KEY=''
mvn -B -Dtest=FoundationStorageSwitchTest test
```

测试默认使用隔离桶 `contest-files-foundation-test`，不默认写入共享桶
`contest-files`；临时目录固定在
`target/foundation-storage-evidence/seaweed-temp`，不继承共享
`SEAWEEDFS_TEMP_DIR`。

实际结果：

```text
已创建 SeaweedFS 存储桶：contest-files-foundation-test
SeaweedFS 存储已启用：endpoint=http://127.0.0.1:8333，bucket=contest-files-foundation-test
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

验证内容：

- `storage.type=local` 时只装配 `LocalStorage`，`StorageService.type()==1`；
- `storage.type=seaweedfs` 时只装配 `SeaweedStorage`，`StorageService.type()==2`；
- local 使用相对 root 完成上传、读取、删除；
- SeaweedFS 使用隔离桶和本地无认证配置完成上传、读取、删除；
- 测试结束清理 `target/foundation-storage-evidence` 和 SeaweedFS 测试对象。

## 9. 已知边界与公共基线待协调项

1. `application.yml` 的 Hikari 和 storage 建议尚未直接应用，必须由组长统一修改
   后再以相同配置联合回归。Hikari 测试只证明了固定建议参数可以创建连接池并查询
   MySQL，不能表述为当前应用配置已经生效。
2. 共享环境没有 IDEA，本次规范扫描为 P3C-PMD CLI 临时执行，并且有旧规则兼容性
   警告；不能宣称整个项目全部符合阿里巴巴规范。
3. `SeaweedStorage` 与 `LocalStorage` 的 `Impl` 后缀建议、复杂条件、魔法值等属于
   既有公共实现与 P3C 规则偏好，不在本次为扫描清零而重命名公共类。
4. 本次新增的是验证测试与验收汇总，不把团队既有的过滤器、存储、Result/ErrorCode
   等公共能力写成本人从零实现。

## 10. 本次实际修改文件

```text
backend/src/test/java/com/campus/contest/config/FoundationHikariConfigTest.java
backend/src/test/java/com/campus/contest/storage/FoundationStorageSwitchTest.java
docs/architecture/project-foundation-acceptance.md
```

未修改：

```text
backend/src/main/resources/application.yml
backend/pom.xml
docs/api/**
docs/sql/**
```
