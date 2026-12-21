# 项目 Docker 部署完善方案（答辩交付修订版 v1.1）

> 文档状态：本文件保留为实施前的设计草案。最终行为以 `scripts/deploy-docker.ps1`、`docs/deploy/DOCKER_DEPLOY.md` 和 `docs/deploy/DEMO_RUNBOOK.md` 为准；下文涉及早期“随机生成团队密钥”“交互输入 Jasypt”“未来 AI SSE”等假设已由后续合并与实现取代。

## 1. 定位与结论

本方案用于完成《软件工程》期末答辩“系统部署”10 分项，并为“整体设计”中的稳定性、安全性和完整演示提供支撑。

实施基线为最新 `origin/develop`。方案继续使用单机 Docker Compose，不引入 Kubernetes、Docker Swarm、服务网格或新的业务基础设施，不修改业务规则，不复制接口字段和数据库定义。

交付目标：

- 在只安装 Docker 的目标电脑上，通过离线镜像包和一条部署命令启动完整系统；
- 空数据卷首次启动时自动完成建表、权限、基础字典、演示数据和 Canal 账号初始化；
- 浏览器只通过 Nginx 网关访问系统，由 Nginx 完成静态资源返回、API 代理、WebSocket 代理和双后端负载均衡；
- MySQL、Redis、RabbitMQ、Elasticsearch、SeaweedFS、Kafka、Flink、Canal 和 Mailpit 使用同一份 Compose 编排；
- search-sync 和 Flink 推荐作业进入第一阶段，保证检索和推荐功能有真实数据链路；
- 现场演示能够看到初始化、组件状态、Nginx 策略、双后端命中、单后端故障和业务登录，不隐藏关键过程。

完整落实并通过空卷验收后，目标是评分表的 8～10 分档。只完成容器启动、却交付不了镜像文件，或者演示页面大量为空，都不算完成本方案。

## 2. 相对原方案的修订重点

| 原风险 | 修订后的要求 |
| --- | --- |
| 镜像导出放在第二阶段且标为可选 | 离线镜像包列为第一阶段硬性交付物，与一键启动和自动验收一起完成 |
| 第一阶段不包含 search-sync 和推荐作业 | 两者进入评分演示范围，避免搜索和推荐页面无数据 |
| 后端使用 MySQL `root` | 应用使用独立低权限账号，`root` 仅用于首次初始化和维护 |
| 前端镜像与 gateway 的关系不明确 | gateway 直接复用前端最终镜像，不再创建第二个用途重叠的 Nginx 镜像 |
| 部署 Nginx 可能复制现有认证限流配置 | 抽取开发与部署共用的代理片段，限流、429 和 trace 配置保持单一来源 |
| 依赖“能启动”判断就绪 | 区分常驻服务、一次性任务、进程就绪和业务可用，验收必须请求真实 API 和页面 |
| 容易把密钥写进启动脚本或镜像 | 随机密钥首次生成后持久保存，Jasypt 主密钥由操作人提供，任何情况下都不进入镜像或离线包 |

## 3. 总体拓扑

```text
浏览器
  -> contest-gateway / Nginx :8088
       -> /、/assets/       gateway 容器内的前端静态文件
       -> /api/             代理到 backend-a、backend-b
       -> /ws/              WebSocket 代理到 backend-a、backend-b

backend-a、backend-b
  -> MySQL
  -> Redis
  -> RabbitMQ
  -> Elasticsearch
  -> SeaweedFS
  -> Kafka
  -> Mailpit

Canal -> MySQL binlog
search-sync -> Canal + MySQL + Elasticsearch

Kafka -> Flink recommendation-stream -> Redis 实时偏好
```

只在宿主机发布 gateway 的业务入口。MySQL、Redis、RabbitMQ、Kafka、Elasticsearch、SeaweedFS、Canal、Flink UI 和 Mailpit 的管理端口仅供本机诊断，统一绑定 `127.0.0.1`，不暴露到局域网。

## 4. 镜像设计

所有项目自建镜像使用统一版本标签 `APP_TAG`，禁止使用 `latest`。建议 `APP_TAG` 使用发布日期加短提交号，例如 `20261219-a1b2c3d`。

### 4.1 后端镜像

新增：

```text
backend/Dockerfile
backend/.dockerignore
```

要求：

- Maven 多阶段构建，运行阶段固定为 JRE 17；
- 创建非 root 用户运行，应用目录和日志目录权限明确；
- 默认 `JAVA_OPTS` 为 `-Xms128m -Xmx384m`，允许部署时覆盖；
- 只复制最终 JAR，不把源码、Maven 缓存、测试产物和本地日志带入运行镜像；
- 健康检查先使用容器内对 `127.0.0.1:8080` 的 TCP 探测，不为此临时增加公共依赖；
- 若后续由公共配置维护人提供正式 readiness 接口，再把健康检查切换到该接口。该变更涉及 `backend/pom.xml` 或公共配置时，应先由段欣懿确认。

### 4.2 gateway 与前端镜像

新增或调整：

```text
frontend/Dockerfile
.dockerignore
docker/nginx/conf.d/deploy.conf
docker/nginx/snippets/backend-proxy.inc
```

gateway 的最终镜像就是前端项目的运行镜像，不再另建一个没有静态文件的 Nginx 服务。

- 构建阶段使用 Node 22、固定的 pnpm 版本和 `pnpm install --frozen-lockfile`；
- 在 `frontend/package.json` 写入已验证的 `packageManager`，避免本机 pnpm 漂移；
- 运行阶段使用固定版本的 `nginx:1.27-alpine`；
- 镜像内同时包含 `frontend/dist`、统一的 `nginx.conf` 和部署专用 server 配置；
- 因构建需要读取 `frontend` 和 `docker/nginx` 两处内容，gateway 的构建上下文设为仓库根目录，由仓库根 `.dockerignore` 排除无关模块、依赖目录和构建产物；
- 部署镜像只放入 `deploy.conf`，不再复制开发用的 `default.conf`，避免同一容器加载两个默认 server；
- `nginx.conf` 继续作为限流域、日志格式和公共 include 的唯一来源。

### 4.3 search-sync 镜像

新增：

```text
search-sync/Dockerfile
search-sync/.dockerignore
search-sync/docker-entrypoint.sh
```

要求：

- Maven 多阶段构建，运行阶段使用 JRE 17 和非 root 用户；
- 运行镜像只包含 `search-sync.jar` 与启动脚本；
- checkpoint 固定写入命名卷中的绝对路径 `/state/search-sync-state.json`；
- 无 checkpoint 或状态仍为 `FULL_LOADING` 时，执行 `bootstrap-then-incremental`；
- checkpoint 为 `READY` 或有效的增量状态时，执行 `incremental`；
- 启动脚本不得把损坏或不可读的 checkpoint 当成“首次安装”后静默重建，应输出明确错误并以非零状态退出；
- search-sync 只能有一个运行实例，不能通过 `deploy.replicas` 扩容。

### 4.4 推荐作业镜像

新增：

```text
stream/Dockerfile
stream/.dockerignore
```

要求：

- Maven 构建 `recommendation-stream.jar`；
- 提交镜像基于固定的 `flink:1.18.1-scala_2.12-java11`，JAR 固化在镜像中；
- `flink-job-submit` 不再挂载宿主机的 `stream/target`；
- 提交命令继续使用现有主类 `com.campus.contest.recommendation.stream.RecommendationStreamJob`；
- 作业名固定为 `recommendation-stream`，重复执行提交任务时只允许一个 `RUNNING` 实例；
- Flink JobManager、TaskManager 可以继续使用固定版本官方运行时镜像，checkpoint 保存在现有命名卷 `flink-checkpoints`。

### 4.5 Elasticsearch 中文分词镜像

现有 `docker/search/elasticsearch/Dockerfile` 生成的
`contest-agent-platform/elasticsearch:8.13.4-ik` 属于自建镜像，不能假设新电脑可以从公共仓库拉取。镜像导出清单必须包含它，或者交付包同时包含经过验证的离线构建依赖；答辩交付优先采用直接导出镜像。

## 5. Docker Compose 编排

继续使用 `docker/docker-compose.yml`，不创建第二套独立部署项目。

### 5.1 profile 设计

```text
docker compose -f docker/docker-compose.yml up -d
  基础设施：MySQL、Elasticsearch、Canal、Redis、RabbitMQ、Mailpit、
  SeaweedFS、Kafka、Kafka 初始化、Flink 集群

docker compose -f docker/docker-compose.yml --profile dev up -d
  基础设施 + 开发 Nginx

docker compose -p contestdeploy -f docker/docker-compose.yml --profile deploy up -d
  基础设施 + backend-a + backend-b + gateway + search-sync
  + Flink 作业提交
```

约束：

- 开发 Nginx 保留在 `dev` profile，容器名继续使用 `contest-nginx`；
- 部署网关使用 `deploy` profile，服务名和容器名均为 `contest-gateway`；
- `dev` 与 `deploy` 互斥，验证脚本发现两个 profile 同时启用时直接报错；
- `backend-a` 与 `backend-b` 必须由同一份镜像启动，环境变量除实例标识外保持一致；
- `kafka-init`、`flink-checkpoint-init`、`flink-job-submit` 是一次性任务，允许且要求最终 `exited(0)`；
- 常驻服务必须为 `running`，具备健康检查的服务必须为 `healthy`。

### 5.2 端口和网络

- gateway 发布 `${GATEWAY_HTTP_PORT:-8088}:80`，这是唯一面向用户和局域网的入口；
- 所有基础设施和 Flink UI 的主机端口只绑定 `127.0.0.1`；
- backend-a、backend-b、search-sync 不向宿主机发布端口；
- 所有内部通信使用 Compose 服务名，不使用 `host.docker.internal` 完成部署链路通信。

### 5.3 数据卷

保留并继续使用：

```text
mysql-data
elasticsearch-data
canal-data
redis-data
rabbitmq-data
kafka-data
seaweedfs-data
flink-checkpoints
```

新增：

```text
search-sync-state
```

`docker compose -p contestdeploy ... down` 不得删除上述数据。只有部署者明确传入 `-Clean` 时，脚本才允许执行 `down -v`，并在执行前打印将删除的卷并再次确认目标。

### 5.4 启动依赖和健康检查

- MySQL 使用 TCP 健康检查，避免把初始化阶段的临时实例误判为最终可用实例；
- Elasticsearch、RabbitMQ、SeaweedFS、MySQL 和 gateway 使用其自带工具完成健康检查；
- Redis、Kafka、Flink JobManager 至少检查对应服务端口或官方诊断命令；
- backend 使用应用端口就绪检查，业务可用性由验证脚本通过真实 HTTP 请求确认；
- search-sync 等待 MySQL、Canal、Elasticsearch 健康后启动；
- Flink 作业提交等待 Kafka 初始化完成、JobManager 和 TaskManager 可用后执行；
- gateway 在两个 backend 服务已创建并进入健康检查流程后启动。重新创建 backend 导致地址变化时，部署脚本执行一次 gateway 配置重载，保证 upstream 重新解析。

### 5.5 后端容器环境

环境变量名称以现有公共配置为事实源。部署容器至少注入：

```text
SPRING_PROFILES_ACTIVE=dev,secure
MYSQL_URL=jdbc:mysql://mysql:3306/contest_db?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false
MYSQL_USERNAME=contest_app
MYSQL_PASSWORD=${MYSQL_APP_PASSWORD}
JASYPT_ENCRYPTOR_PASSWORD=<operator-provided>
SPRING_DATA_REDIS_HOST=redis
RABBITMQ_HOST=rabbitmq
RABBITMQ_USERNAME=${RABBITMQ_USERNAME}
RABBITMQ_PASSWORD=${RABBITMQ_PASSWORD}
KAFKA_BOOTSTRAP_SERVERS=kafka:29092
SEARCH_ELASTICSEARCH_URIS=http://elasticsearch:9200
SEARCH_CONTEST_ALIAS=contest_search_live
SEAWEEDFS_ENDPOINT=http://seaweedfs:8333
STORAGE_TYPE=seaweedfs
MAIL_HOST=mailpit
AUTH_JWT_SECRET=${AUTH_JWT_SECRET}
APP_TRACE_TRUST_PROXY_HEADERS=true
JAVA_OPTS=-Xms128m -Xmx384m
TZ=Asia/Shanghai
```

正式 `dev,secure` 部署不传 `SPRING_DATASOURCE_PASSWORD`，避免覆盖
`application-secure.yml` 中的 `ENC(...)` 而绕过 Jasypt。Jasypt starter 直接从
`JASYPT_ENCRYPTOR_PASSWORD` 读取主密钥；MySQL 容器中的
`MYSQL_APP_PASSWORD` 必须与 `ENC(...)` 解密出的明文完全一致。

## 6. 配置、账号与密钥

### 6.1 `.env` 生成和持久化

部署脚本管理 `docker/.env`，但仓库只提交 `.env.example`。

- 首次部署由安全随机源生成：`MYSQL_ROOT_PASSWORD`、`RABBITMQ_PASSWORD`、`CANAL_DB_PASSWORD`；
- `MYSQL_APP_PASSWORD` 必须与 `application-secure.yml` 的 `ENC(...)` 明文一致；`AUTH_JWT_SECRET`、Jasypt、字段加密和盲索引密钥由团队提供，不能随机生成；
- 如果从 `.env.example` 手工复制后仍存在 `replace-with-local-secret`，部署脚本会自动替换这三个本地占位密码；
- `.env` 已存在时默认复用，不得因为重复运行部署脚本而轮换密钥；
- 脚本只输出“已生成”或“已复用”，不得把密码、JWT 密钥输出到终端、日志或测试报告；
- `.env`、导出的镜像和部署压缩包互相独立，`.env` 不进入离线包；
- 本地 `.env` 文件应限制为当前用户可读写。

`JASYPT_ENCRYPTOR_PASSWORD` 不能随机生成，也不能写进仓库或镜像。Jasypt starter 会从该环境变量直接读取主密钥，部署脚本按以下顺序取得：

1. 使用操作人预先设置的进程环境变量；
2. 没有设置时读取本地 `docker/.env`；
3. 仍为空时立即停止，并明确提示该值必须与受保护配置匹配。

不得把主密钥作为命令行明文参数传入，避免进入 Shell 历史和进程列表。

### 6.2 数据库账号

- `MYSQL_USER=contest_app` 和 `MYSQL_PASSWORD=${MYSQL_APP_PASSWORD}` 由 MySQL 首次初始化创建应用账号；
- backend 只使用 `contest_app`，不得使用 `root`；
- `root` 仅用于空库初始化、Canal 账号创建和维护脚本；
- Canal 使用独立的 `canal` 账号和独立密码；
- 默认验收输出只显示账号名和权限类别，不打印口令。

### 6.3 HTTP 演示边界

答辩可在隔离电脑的 `http://localhost:8088` 使用本地 HTTP 模式，此时明确设置
`AUTH_COOKIE_SECURE=false`，且只允许绑定本机或受控答辩网络。教材演示配置不等于生产配置；生产环境仍按仓库约束使用 HTTPS、HSTS、安全 Cookie 和受限 CORS。

当前 `develop` 基线不存在 `PAYLOAD_CRYPTO_KEY` 契约。若后续合并字段加密代码，应单独评审密钥边界，不得把一个可以被浏览器提取的值描述为服务端秘密后直接打进公开前端镜像。

## 7. Nginx 部署策略

### 7.1 单一配置来源

不要把认证限流和代理 location 在 `default.conf`、`deploy.conf` 中各复制一份。重构为：

```text
docker/nginx/nginx.conf
  限流域、连接域、日志格式、conf.d include

docker/nginx/snippets/backend-proxy.inc
  认证限流 location、普通 API 代理、429 统一响应、trace 头和 WebSocket 代理

docker/nginx/conf.d/default.conf
  开发 server：引用 backend-proxy.inc，静态请求代理到宿主机 Vite

docker/nginx/conf.d/deploy.conf
  部署 server：引用 backend-proxy.inc，静态请求由本容器直接返回
```

开发与部署只在上游地址、静态资源和是否启用部署验证头方面不同。完成重构后，现有开发 Nginx 回归必须通过。

### 7.2 负载均衡

部署配置声明两个真实后端：

```nginx
upstream contest_backend {
    least_conn;
    server backend-a:8080 max_fails=3 fail_timeout=10s;
    server backend-b:8080 max_fails=3 fail_timeout=10s;
    keepalive 32;
}
```

配合：

- `proxy_http_version 1.1` 和正确的 `Connection` 头，API 复用上游长连接；
- WebSocket location 使用 `Upgrade` 和 `Connection "upgrade"`，不套用普通 API 的空连接头；
- 仅在部署验证环境增加 `X-Contest-Upstream: $upstream_addr` 响应头或等价访问日志，用于证明两个后端都命中；生产发布关闭该诊断头；
- passive health check 需要累计失败次数，停止一个后端后的前若干请求允许出现短暂失败。验收口径是在 `max_fails × fail_timeout` 检测窗口后新请求稳定由存活实例处理；
- 不为掩盖应用状态问题而增加会话粘滞。登录会话、WebSocket ticket 和共享状态按现有 Redis/应用设计工作。停止节点时已有 WebSocket 会断开，验收要求客户端能够重连到存活节点。

### 7.3 静态资源、API 和 WebSocket

- `/assets/` 由 Nginx 直接返回，设置长期缓存；缺失资源返回 404，不回退到 `index.html`；
- `/` 使用 history fallback 到 `index.html`；
- `/api/` 和全部认证限流路径代理到 `contest_backend`；
- `/ws/` 正确升级并设置长连接超时；
- 保留 2GB 上传限制、关闭请求缓冲、认证路径限流、HTTP 429 的统一 JSON、数字业务码 `40001` 和真实展开的 `$request_id`；
- AI 模块合并后存在 `/api/v1/ai/chat` SSE 路径；部署网关关闭该路径的响应缓冲，并设置 180 秒读写超时。

## 8. 数据库自动初始化

新增部署资产：

```text
docker/init/fresh-install-files.txt
docker/init/01-apply-schema.sh
docker/init/02-demo-data.sh
docker/init/03-create-canal-user.sh
```

执行原则：

- `fresh-install-files.txt` 只列空库所需的正式基线、权限和必要种子文件，严格按依赖顺序执行；
- rollback 和旧库专用迁移不进入空库清单；赛道和评审的 preflight、foundation、backfill、cleanup 必须按依赖顺序进入，用于清理旧开发种子字段并建立当前目标结构；
- 文件顺序和来源以 `docs/sql` 中的公共脚本为事实源，部署文档不复制表结构；
- 不在 `docker/init` 中重新实现一套建表或权限定义；
- 每次新增或调整公共 SQL 后，由维护人同步确认空库执行顺序；
- `03-create-canal-user.sh` 使用 `CANAL_DB_USERNAME`、`CANAL_DB_PASSWORD` 创建最小复制权限账号；
- MySQL 官方入口脚本只在空数据目录执行初始化。已有卷重启不重跑初始化，也不得自动清库。

演示数据要求：

- 只使用合成身份、合成业务数据和 BCrypt 哈希，不放真实用户、真实邮箱或明文口令；
- 优先复用已经审核的公共开发种子，只为“演示页面不空”补充部署专用演示数据；
- 覆盖学生、教师、学校管理员、赛事管理员等主要演示角色，并让竞赛系列、届次、分类、报名、作品、评审、搜索等已有真实页面对应到可见数据；
- 演示数据不伪造第二套业务逻辑，不直接写 Elasticsearch 索引或 Redis 推荐结果来冒充处理链路；
- 提供演示账号清单和预期可见页面矩阵，账号口令只进入答辩交付说明，不写进代码和镜像。

## 9. 搜索同步与实时推荐

### 9.1 search-sync

启动顺序：

```text
空库初始化并写入演示数据
-> MySQL、Elasticsearch、Canal 健康
-> search-sync 首次 bootstrap-then-incremental
-> contest_search_live 别名可查询且文档数大于 0
-> checkpoint 进入 READY 后继续增量
```

部署要求：

- checkpoint 保存在 `search-sync-state:/state`；
- 容器重启时不重复全量，除非 checkpoint 仍处于 `FULL_LOADING` 或经明确恢复流程清空；
- 验证脚本同时检查 MySQL 中应被索引的演示竞赛数、Elasticsearch live 别名文档数和一次真实检索响应；
- 不要求 search-sync 反向阻止 MySQL 业务提交，但评分验收必须等搜索链路就绪后再开始页面演示。

### 9.2 Flink 推荐作业

- `kafka-init` 创建 `contest-behavior`；
- `flink-job-submit` 使用包含 JAR 的 stream 镜像提交；
- 提交后必须确认恰有一个 `recommendation-stream` 作业处于 `RUNNING`；
- 重复执行部署脚本不产生第二个同名运行作业；
- 通过真实业务 API 产生少量学生行为事件，验证 Kafka 消费、Flink 处理和 Redis 偏好键生成；
- 推荐页面展示真实处理结果后，才满足“无空数据异常”的现场演示要求。

## 10. 脚本与离线交付包

新增：

```text
scripts/build-deploy-images.ps1
scripts/export-deploy-package.ps1
scripts/deploy-docker.ps1
scripts/verify-docker-deploy.ps1
scripts/verify-demo-data.ps1
docs/deploy/DOCKER_DEPLOY.md
docs/deploy/DEMO_RUNBOOK.md
```

### 10.1 构建和导出

`build-deploy-images.ps1`：

- 要求显式提供 `APP_TAG`；
- 构建 backend、gateway、search-sync、stream 四个项目镜像；
- 确认自建 Elasticsearch 镜像已经存在；
- 记录本地镜像 ID，不在日志中输出构建参数中的任何秘密。

`export-deploy-package.ps1` 生成可复制到答辩电脑的完整包。建议结构：

```text
contest-docker-deploy-<tag>/
  images/
    images.sha256.txt
    contest-images.tar
  app/
    docker/
    docs/sql/
    scripts/deploy-docker.ps1
    scripts/verify-docker-deploy.ps1
    scripts/verify-demo-data.ps1
  DOCKER_DEPLOY.md
  DEMO_RUNBOOK.md
  Start-Contest.cmd
  START_HERE.txt
```

`contest-images.tar` 包含运行所需的全部镜像：

```text
backend 自建镜像
gateway 自建镜像
search-sync 自建镜像
stream 作业提交自建镜像
contest-agent-platform/elasticsearch:8.13.4-ik
mysql:8.0
canal/canal-server:v1.1.8
redis:7
axllent/mailpit:v1.21
chrislusf/seaweedfs:4.51
rabbitmq:3.13-management
apache/kafka:3.7.2
flink:1.18.1-scala_2.12-java11
nginx:1.27-alpine
```

基础构建镜像、Maven 缓存、Node 缓存、`node_modules`、`target`、Git 元数据、`.env`、Jasypt 主密钥、日志和测试截图不进入离线镜像包。答辩电脑无需联网拉取镜像或重新构建。

### 10.2 一键部署

首次部署推荐命令：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\deploy-docker.ps1 -FromImages -PackageRoot . -Tag <APP_TAG>
```

`Start-Contest.cmd` 只是调用该 PowerShell 命令的薄包装。答辩操作人先放好单独的 `app\docker\.env`，再直接双击。脚本以 Windows 自带 Windows PowerShell 5.1 为最低版本，不依赖 PowerShell 7、外部 PowerShell 模块、JDK、Maven、Node 或 pnpm。

脚本职责：

1. 检查 Docker Engine、Compose v2、宿主机架构和端口冲突；
2. 校验镜像包 SHA-256，执行 `docker load`，核对所需镜像标签全部存在；
3. 检查离线包中已单独放好的 `app\docker\.env` 和五个团队密钥；
4. 执行 `docker compose -p contestdeploy -f app/docker/docker-compose.yml --env-file app/docker/.env --profile deploy up -d`，离线模式不传 `--build`；
5. 等待常驻服务健康、一次性任务成功退出；
6. 在 backend 重建后重载 gateway；
7. 调用 `verify-docker-deploy.ps1` 完成容器、数据库、检索、Flink 与演示数据验收；
8. 输出脱敏摘要和日志目录，失败时返回非零退出码。

`-Clean` 只供部署者明确要求重建演示环境时使用。脚本必须先展示目标 Compose 项目、卷名和影响范围，再要求确认；默认部署永远不删除卷。

## 11. 验收标准

### 11.1 干净环境与一次性初始化

- 答辩电脑为受支持的 Windows x64 环境，安装 Docker Desktop 和 Compose v2，由系统自带 Windows PowerShell 5.1 和 CMD 执行脚本，不依赖 PowerShell 7、外部 PowerShell 模块、JDK、Maven、Node、pnpm 或 MySQL；
- 断网状态下可以从交付包加载全部镜像并启动，不访问镜像仓库；
- 目标环境没有旧的 `contest-*` 容器、绑定端口和 Compose 卷，或使用独立的 Compose 项目名；
- 首次启动后 MySQL 自动完成建表和演示数据初始化，日志中无 SQL 失败；
- backend、gateway、search-sync 等常驻服务为 `running + healthy`，初始化任务为 `exited(0)`；
- 浏览器访问 `http://localhost:8088` 可以打开前端并完成登录；
- `docker compose -p contestdeploy ... down` 后再次启动数据仍在，不重复执行初始化；显式清卷后才重新初始化。

### 11.2 Nginx 和双后端

- `nginx -t` 在 gateway 镜像中通过；
- `/assets/` 请求由 gateway 直接返回，API 请求头或访问日志能看到上游地址；
- 在并发或连续请求中观察到 backend-a、backend-b 都被命中；
- 停止一个后端后，经过 passive health check 检测窗口，新 API 请求由存活后端处理；
- 重新启动或重建被停后端后，重载 gateway，两个后端重新参与负载均衡；
- 停止节点时已有 WebSocket 断开属于预期，新连接和客户端重连在存活后端成功；
- 现有 `verify-nginx.ps1` 增加 gateway 容器参数后通过：认证路径 429、业务码 `40001`、统一 JSON、真实 trace_id、普通路径不受低频限流误伤。

### 11.3 数据与真实业务链路

- MySQL 中存在演示角色、竞赛系列、届次、分类及当前开放业务所需的数据；
- Elasticsearch `contest_search_live` 别名存在，文档数大于 0，真实检索请求返回结果；
- Flink 恰有一个 `recommendation-stream` 作业 `RUNNING`；
- 通过真实学生行为产生事件后，Kafka 有记录，Flink 无异常，Redis 生成对应偏好数据，推荐区域有内容；
- 文件上传写入 SeaweedFS，重启容器后仍能下载；
- 按角色登录后检查主要页面，不出现因缺少基础数据导致的大面积空列表或空图表。

### 11.4 安全与交付卫生

- backend 数据库账号不是 `root`；
- 基础设施端口未暴露到非回环网卡；
- `.env`、数据库密码、Jasypt 主密钥、JWT 密钥没有进入 Git、镜像层、离线包、验收截图和普通日志；
- 重复执行部署不会更换已有随机密钥；
- 缺少 Jasypt 主密钥时脚本快速失败，不启动一个表面健康但实际无法完成认证的应用；
- 离线包内每个镜像和关键配置都有校验值，文件清单与实际内容一致。

### 11.5 交付证据

交付结果至少包含：

1. 分支名、提交哈希和完整改动文件清单；
2. `APP_TAG`、镜像清单、离线包文件清单和校验值；
3. 空卷首次部署的完整脱敏命令与输出；
4. `docker compose -p contestdeploy -f docker/docker-compose.yml --env-file docker/.env --profile deploy ps` 汇总、MySQL 初始化日志和数据库对象计数；
5. Nginx 配置检查、双后端命中、单后端故障和恢复记录；
6. 登录、搜索、推荐、上传的接口响应或截图；
7. 后端测试、前端构建、stream 和 search-sync 构建结果；
8. 密钥扫描、镜像检查、Git 状态和未解决问题清单。

## 12. 答辩现场演示脚本

建议把现场展示控制在 8～10 分钟：

1. 展示离线包目录、镜像校验和空卷状态，说明只需要 Docker；
2. 执行一条 `deploy-docker.ps1 -FromImages` 命令；
3. 在等待期间展示 MySQL 初始化日志，说明建表、权限、字典、演示数据和 Canal 账号自动完成；
4. 展示 Compose 状态，区分常驻服务和一个已成功退出的一次性任务；
5. 展示 MySQL 演示数据、Elasticsearch live 别名和 Flink 唯一 RUNNING 作业；
6. 展示 gateway 中的 upstream、静态资源、API、WebSocket 和认证限流配置；
7. 展示 `X-Contest-Upstream` 或等价证据，证明两个后端都命中；停止一个后端，等待检测窗口后再次请求成功；
8. 浏览器从 8088 登录，依次展示搜索、推荐、业务数据和 SeaweedFS 文件；
9. 最后展示 `docker compose -p contestdeploy -f docker/docker-compose.yml --env-file docker/.env --profile deploy down` 后数据仍保留，或展示已提前录制的空卷二次初始化证据与校验值。

现场不要执行未经确认的 `down -v`。完整空卷重建应在答辩前至少成功演练两次，并保留脱敏录像或命令日志。

## 13. 实施顺序与工作量

### 第一阶段：答辩交付最小完整闭环

1. 从最新 `origin/develop` 建立独立部署分支，确认公共配置和当前分支差异；
2. 完成 backend、gateway、search-sync、stream 的镜像和忽略文件；
3. 抽取共用 Nginx 片段，增加部署上游、静态资源与 WebSocket 配置；
4. 调整 Compose profile、健康检查、端口绑定、应用账号、搜索同步和 Flink 提交；
5. 整理空库 SQL 顺序，完成部署专用演示数据和 Canal 账号初始化；
6. 完成离线镜像构建、导出、一键加载、部署、自动验收脚本；
7. 在全新电脑和全新卷上完成断网验收，再完成答辩演示彩排。

预计 4～6 个有效人日。双后端、search-sync checkpoint、Flink 提交和首次完整验收应按半天到一天排障预留时间。

### 第二阶段：运维完善，不作为答辩阻断项

- `mysqldump --single-transaction --routines --triggers` 逻辑备份；
- 数据库恢复时停止会写入的 backend、search-sync 和 Canal，恢复 MySQL 后清空 search-sync checkpoint，重新 bootstrap Elasticsearch，再恢复应用；
- 明确该备份只覆盖 MySQL 逻辑数据，不宣称对 Redis、Elasticsearch 和 SeaweedFS 做了一致性快照；
- 生产 HTTPS、HSTS、安全 Cookie、外部密钥托管和镜像签名；
- 版本回滚手册和更细粒度监控。

## 14. 需要协调的事项

- 如果需要正式后端 readiness 接口，会涉及 `backend/pom.xml` 或公共配置，由段欣懿决定是否增加；本方案默认使用 TCP 就绪探测加真实 API 验收，不把它作为阻断项。
- 如果演示数据需要新增或调整公共 SQL、权限种子或业务字段，停止实现并交由段欣懿处理。部署仓库只维护执行清单和部署专用合成演示数据，不自行扩展公共脚本。
- 如果 search-sync 或推荐代码在实施时发生接口、checkpoint 或镜像入口变化，以对应任务卡和模块 README 为准，不在部署文档中复制一套运行契约。
