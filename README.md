# contest-agent-platform

AI 大学生学科竞赛全流程智能服务平台。

## 技术栈

- 后端：Java 17 + Spring Boot 3 + MyBatis-Plus + MySQL 8 + Redis + RabbitMQ + SeaweedFS + Kafka
- 实时链路：Kafka（行为事件流）+ Flink（窗口聚合）+ Redis（偏好特征）
- 前端：Vue 3 + TypeScript + Vite + Element Plus + Pinia

## 环境要求

| 软件 | 版本 |
| --- | --- |
| JDK | 17（在 IDEA 项目结构中选择，命令行 java 版本不影响） |
| Node.js | 20 或更高（开发机实测 24 可用） |
| pnpm | 12.x（`npm i -g pnpm` 安装，全组统一同一大版本） |
| Maven | 3.8+（IDEA 自带亦可） |
| Docker Desktop | 最新 |

## 推荐：Docker 一键部署

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\deploy-docker.ps1 -Tag local
```

- 部署 profile：`docker compose -p contestdeploy -f docker/docker-compose.yml --profile deploy up -d`；
- 开发 profile（基础设施 + 开发 Nginx）：`docker compose -f docker/docker-compose.yml --profile dev up -d`；
- 部署脚本固定使用项目名 `contestdeploy`；手工查看、停止或清理部署容器时必须带 `-p contestdeploy`；
- 默认 `docker compose up -d` 只启动基础设施；
- 首次空卷自动执行 `docker/init` 清单，无需再手工拼接历史 SQL；
- `-FromImages` 会在 `docker load` 前校验离线包 SHA-256；
- `-Clean` 必须输入 `DELETE` 确认，只清理当前 Compose 项目卷；
- 正式部署只传 `JASYPT_ENCRYPTOR_PASSWORD`，MySQL 应用密码必须与 `ENC(...)` 明文一致，不传 `SPRING_DATASOURCE_PASSWORD`。

详细说明见 `docs/deploy/DOCKER_DEPLOY.md`。

## 本机开发启动与手工调试

```bash
# 1. 启动 MySQL、Redis、Mailpit、认证邮件 RabbitMQ、SeaweedFS、Kafka 和 Flink
cd docker && docker compose --profile dev up -d

# 2. 初始化全新的开发数据库
#    当前完整建表脚本已包含 RBAC、业务核心和多组织字段，不要再叠加历史增量。
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-08-contest-db-base.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-20-auth-dev-seed.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-15-business-core-permissions-seed.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-19-cn-province-dictionary-seed.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-18-multitenant-permissions-seed.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-18-multitenant-dev-seed.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-24-team-registration-foundation.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-24-team-registration-permissions-seed.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-28-contest-category-foundation.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-29-contest-track-content-preflight.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-29-contest-track-content-foundation.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-29-contest-track-content-backfill.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-11-29-contest-track-content-cleanup.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-06-work-submission-foundation.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-06-work-submission-permissions-seed.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-09-work-review-scoring-preflight.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-10-work-review-scoring-foundation.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-10-work-review-scoring-backfill.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-10-work-review-stage3.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-10-work-review-stage3-permissions-seed.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-12-work-review-stage4.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-19-work-review-scoring-legacy-url-integrity.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-10-work-review-scoring-cleanup.sql
mysql -uroot -proot123 contest_db < ../docs/sql/2026-12-16-operation-log-permission-seed.sql

# 3. 启动后端：用 IDEA 打开 backend/，运行 ContestApplication
#    或命令行：cd backend && mvn spring-boot:run
#    服务器/容器运行建议设置 TZ=Asia/Shanghai 和 -Duser.timezone=Asia/Shanghai 作为双保险；
#    业务时间仍统一由应用 Clock 按 Asia/Shanghai 计算，不依赖 JVM 默认时区。

# 4. 启动前端
cd frontend && pnpm install && pnpm dev
```
### 配置加密与数据库密码

默认启用的 profile 为 `dev,secure`。`application-secure.yml` 中的 `spring.datasource.password` 使用 Jasypt `ENC(...)` 加密，因此默认启动后端前必须配置 `JASYPT_ENCRYPTOR_PASSWORD`，并且必须与仓库中固定 `ENC(...)` 对应的主密钥一致。Jasypt starter 直接读取该环境变量，不需要另写 `jasypt.encryptor.password`。不得将真实密钥写入仓库、日志或提交到 Git，部署脚本也不能随机生成该密钥。

在 `dev,secure` 下，`MYSQL_PASSWORD` 不再覆盖 `application-secure.yml` 中的加密密码：

- 临时覆盖本地数据库密码：设置 `SPRING_DATASOURCE_PASSWORD`；
- 长期更换数据库密码：重新加密后更新 `application-secure.yml`。

### 团队学号字段级加密

`PATCH /api/v1/teams/{team_id}` 的 `members[].student_no` 请求字段使用字段级 AES-256-GCM 密文对象：

```json
{
  "iv": "base64",
  "ciphertext": "base64"
}
```

- 后端只从环境变量 `PAYLOAD_CRYPTO_KEY` 读取 Base64 编码的 32 字节密钥；缺失或非法时启动失败，没有默认值；
- 前端表单仍保存明文 `studentNo`，只在提交队伍更新请求前加密；构建期密钥通过 `VITE_PAYLOAD_CRYPTO_KEY` 提供（示例见 `frontend/.env.example`），换密钥后必须重新构建前端；
- 前端构建期共享密钥会进入前端包并可被提取，不是保密密钥；本方案只避免请求体中该字段明文直接展示，不抗恶意客户端，也不替代 HTTPS；
- Web Crypto API 需要 `localhost` 或 HTTPS 安全上下文，通过局域网 HTTP 访问时浏览器无法使用前端加密功能；
- 本方案只作用于 `TeamMemberInput.studentNo`，不修改全局 Jackson、不加密整个请求体、不扩展到其他 DTO，也不改变数据库存储；成员响应中的 `student_no` 仍为普通字符串。

详见 `docs/security/团队学号字段加密验收说明.md`。

### `sys_user.email` 数据库字段加密与迁移

`sys_user.email` 使用 AES-256-GCM 加密，随机 12 字节 IV，密文格式为 `v1:<iv>:<ciphertext+tag>`；`sys_user.email_hash` 保存规范化邮箱的 HMAC-SHA256 盲索引。唯一约束由 `uk_sys_user_email` 切换为 `uk_sys_user_email_hash`。

后端启动和迁移命令只从环境变量读取以下两把独立密钥，二者都必须是 Base64 编码的 32 字节密钥，缺失或非法时启动失败，没有默认值：

- `DB_FIELD_EMAIL_ENCRYPT_KEY`：AES-256-GCM 字段加密密钥；
- `DB_FIELD_EMAIL_INDEX_KEY`：HMAC-SHA256 盲索引密钥。

真实密钥不得写入仓库、日志或提交到 Git；部署脚本不得随机生成这两把密钥，必须与数据库中的密文和盲索引保持一致。本分支不提供多版本密钥轮换；更换任一密钥都需要单独设计离线重加密/重建盲索引方案。

新库由 `docs/sql/2026-11-08-contest-db-base.sql` 直接创建目标结构，开发种子不再写入明文邮箱。旧库升级必须备份并停止应用写入，在隔离库演练后按以下顺序执行：

```bash
# 1. 结构迁移：扩展 email、增加 email_hash、切换唯一索引
mysql -uroot -proot123 contest_db < docs/sql/2026-12-19-sys-user-email-encryption.sql

# 2. 设置迁移进程的数据库连接和两把字段密钥环境变量后，在 backend 目录执行
#    SPRING_DATASOURCE_URL / SPRING_DATASOURCE_USERNAME / SPRING_DATASOURCE_PASSWORD
#    DB_FIELD_EMAIL_ENCRYPT_KEY / DB_FIELD_EMAIL_INDEX_KEY
mvn -B -Dmaven.test.skip=true spring-boot:run \
  -Dspring-boot.run.main-class=com.campus.contest.module.system.migration.SysUserEmailMigrationCommand \
  -Dspring-boot.run.arguments=encrypt

# 3. 必须校验通过后再启动新版后端
mvn -B -Dmaven.test.skip=true spring-boot:run \
  -Dspring-boot.run.main-class=com.campus.contest.module.system.migration.SysUserEmailMigrationCommand \
  -Dspring-boot.run.arguments=verify
```

需要回滚时，先停止新版应用写入，再执行 `-Dspring-boot.run.arguments=rollback`；回滚命令会解密回写明文、恢复 `uk_sys_user_email`、删除 `email_hash` 并把 `email` 缩回 `VARCHAR(128)`，回滚后必须恢复旧版本应用。迁移命令日志只记录批次号、数量、用户 ID 和结果，不打印邮箱明文、密文或密钥。

登录、邮箱 OTP、注册、找回密码、个人资料和用户管理读取已适配密文与盲索引；认证、注册和找回密码审计中的邮箱统一脱敏为 `s***@example.com`。完整说明见 `docs/security/sys-user-email-field-encryption-acceptance.md`。

> 本分支只处理 `sys_user.email`；Redis 会话中的 email 不在本次范围内，因此不能宣称“所有数据库和缓存中的邮箱均已加密”。

### 旧数据库升级

只有数据库仍是旧结构或缺少尚未执行的增量时，才按实际缺失顺序升级。不要对当前完整库重复执行全部历史增量。升级前必须备份，并在独立测试库先演练。

```bash
# 在仓库根目录执行
mysql -uroot -proot123 contest_db < docs/sql/2026-11-03-rbac-auth-foundation.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-15-business-core-foundation.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-18-multitenant-foundation.sql

mysql -uroot -proot123 contest_db < docs/sql/2026-10-29-file-sha256-storage-unique.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-10-30-upload-task-expected-sha256.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-20-auth-dev-seed.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-15-business-core-permissions-seed.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-19-cn-province-dictionary-seed.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-18-multitenant-permissions-seed.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-18-multitenant-dev-seed.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-24-team-registration-foundation.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-24-team-registration-permissions-seed.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-28-contest-category-foundation.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-29-contest-track-content-preflight.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-29-contest-track-content-foundation.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-29-contest-track-content-backfill.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-11-29-contest-track-content-cleanup.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-12-06-work-submission-foundation.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-12-06-work-submission-permissions-seed.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-12-16-sys-oper-log-result-int-and-index.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-12-16-operation-log-permission-seed.sql
mysql -uroot -proot123 contest_db < docs/sql/2026-12-19-remove-unused-placeholder-tables.sql
```

> 若旧库 `sys_user` 仍保存明文 `email` 且存在旧索引 `uk_sys_user_email`，还必须在停止写入后执行 `docs/sql/2026-12-19-sys-user-email-encryption.sql`，并运行上文的 Java 迁移命令 `encrypt`、`verify`；迁移和校验未通过前不要启动新版后端。

> 若旧库已经存在 `team` 数据，`2026-11-24-team-registration-foundation.sql` 会因非空断言失败。此时改用 `docs/sql/2026-11-29-team-registration-existing-data.sql` 完成带老数据的迁移，再执行报名组织权限种子。

> `2026-12-16-sys-oper-log-result-int-and-index.sql` 只用于尚未包含该变更的旧库。新库已经由 `2026-11-08-contest-db-base.sql` 直接创建 `INT` 字段和日志查询索引，不要再次执行旧库迁移。两份 `2026-12-16` SQL 均可重复执行，但旧库升级时仍应先备份并在隔离测试库演练。

> 新库使用的 `2026-11-08-contest-db-base.sql` 已不再创建 `ai_precheck`、`ai_precheck_report`、`result_publication`、`appeal` 4 张未使用占位表。只有由旧版基础脚本创建、仍保留这 4 张表的旧库才需要执行 `2026-12-19-remove-unused-placeholder-tables.sql`；脚本仅在 4 张表全部为空时删除，任一张非空都会中止，并且不会删除历史兼容表 `team_registration_attachment`。

数据库名称由命令中的 `contest_db` 参数选择。不要把整套历史增量重复应用到由当前 `2026-11-08-contest-db-base.sql` 新建的数据库。

## 日志与数据库恢复演示

日志功能覆盖 SLF4J + Logback 三路日志、`trace_id`、Nginx 与安全错误日志、AOP 操作日志、`sys_oper_log` 审计以及 EP-010/EP-122 日志审计页面。

数据库恢复演示使用两个独立临时 MySQL 8.0 兼容容器，在容器内完成逻辑备份、binlog 解码和恢复，不连接开发库或正式库，也不要求宿主机安装 MySQL 客户端：

```powershell
pwsh -NoProfile -File .\scripts\logging\binlog-recovery-demo.ps1 `
  -OutputDirectory .\docs\logging\evidence\2026-12-17-binlog-recovery
```

完整步骤、安全边界和老师五项日志考核对照见 `docs/logging/binlog-recovery-demo.md`，本次实测结果见 `docs/logging/evidence/2026-12-17-binlog-recovery/report.json`。

## 验证

1. 按“启动步骤”的全新库顺序执行完整建表和种子脚本；
2. 浏览器访问 `http://localhost:8080/api/v1/auth/captcha?scene=LOGIN`，返回图片验证码和 `trace_id`；
3. 接口文档：`http://localhost:8080/doc.html`；
4. 打开 `http://localhost:5173/#/login`，登录页应能加载真实验证码。
5. RabbitMQ 管理页面：`http://localhost:15672`，本地默认账号见 `.env.example`；
6. Nginx 基础入口：`http://localhost:8088`，健康检查为 `/nginx-health`。认证接口限流由组员 A 在基础配置上实现。

> 直接访问后端 `8080` 调试时，`APP_TRACE_TRUST_PROXY_HEADERS` 必须保持 `false`。通过 Nginx 访问的部署环境应设置为 `true`，并确保 Nginx 强制覆盖 `X-Request-ID` 和 `X-Real-IP`。

## 认证高并发保护

- 仅认证邮件 OTP 允许使用 RabbitMQ；其他业务不得自行接入 MQ。
- 邮件 OTP 接口返回 HTTP 202 只表示任务已成功入队，不代表邮件已送达。
- RabbitMQ 不可用只影响新的 OTP 发送任务；用户名密码登录和已有 OTP 校验不依赖 MQ。
- Nginx 只限制登录、图片验证码、邮件 OTP 和找回密码申请等敏感认证路径，不影响普通页面、普通 API 和文件上传下载。
- Nginx 直接返回 429 时使用统一 JSON，trace_id 必须真实展开 `$request_id` 并与 `X-Trace-Id` 一致。
- Redis 连接和命令超时默认 3 秒、可通过 `REDIS_CONNECT_TIMEOUT` 和 `REDIS_COMMAND_TIMEOUT` 调整；Redis 不可用时认证依赖返回 HTTP 503 + `50003`。
- 高并发任务边界和集成顺序见 `docs/auth-rbac/high-concurrency-task-briefs.md` 与 `docs/auth-rbac/high-concurrency-integration-plan.md`。

高并发公共基线验证命令：

```powershell
cd docker
docker compose config
docker compose up -d nginx rabbitmq redis
Invoke-WebRequest -UseBasicParsing http://127.0.0.1:8088/nginx-health

cd ..\backend
$env:RUN_REDIS_TESTS='true'
$env:RUN_AUTH_HTTP_TESTS='true'
$env:RUN_RBAC_HTTP_TESTS='true'
mvn -B test
```

## 真实邮箱（可选）

开发环境默认使用 Mailpit，不会向外部邮箱发信。需要在演示时发送真实邮件时，在启动后端前设置 SMTP 环境变量。QQ 邮箱示例：

```powershell
$env:MAIL_HOST='smtp.qq.com'
$env:MAIL_PORT='465'
$env:MAIL_USERNAME='你的QQ邮箱'
$env:MAIL_PASSWORD='QQ邮箱生成的SMTP授权码'
$env:MAIL_FROM='你的QQ邮箱'
$env:MAIL_SMTP_AUTH='true'
$env:MAIL_SMTP_STARTTLS='false'
$env:MAIL_SMTP_SSL_ENABLE='true'
```

`MAIL_PASSWORD` 必须是邮箱服务商生成的授权码，不是 QQ 登录密码。授权码只应通过本机环境变量或服务器密钥提供，不得提交 Git。

## 目录说明

| 目录 | 说明 |
| --- | --- |
| `backend/` | Spring Boot 后端 |
| `frontend/` | Vue 3 前端 |
| `docs/` | 需求、设计、规范等课程文档 |
| `scripts/` | 种子数据、验收脚本与日志恢复演示脚本 |
| `docker/` | Docker Compose 与数据库初始化 SQL |

## 开发约定

- 分支模型与提交规范见 `docs/AI学科竞赛系统-前后端工程规划与命名规范-V0.1.md`；
- 禁止直接提交 `main`；功能开发从 `develop` 拉 `feature/xxx` 分支；
- 密钥、真实数据、`.env` 禁止进仓库。

## 更新记录
