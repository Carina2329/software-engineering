# `sys_user.email` 数据库字段加密安全验收说明

## 1. 范围与结论

本分支只加密 `sys_user.email` 一个数据库字段，不修改 `sys_user.real_name`、`sys_user.student_no`，不扩展到其他表或其他字段。

> 本分支只处理 `sys_user.email`；Redis 会话中的 email 不在本次范围内，因此不能宣称“所有数据库和缓存中的邮箱均已加密”。

- 开发种子账号的 `sys_user.email` 为 `NULL`，不写入明文邮箱；开发环境使用邮箱 OTP 登录或找回密码时，需要使用注册流程创建的账号，或使用已经完成迁移的旧库账号。
- Redis 会话和邮箱 OTP 缓存中的 email 仍为明文邮箱，不属于本次数据库字段加密范围；邮件发送消息等既有链路也不在本次范围内。

## 2. 数据库目标与结构迁移

`sys_user` 目标字段：

```sql
email       VARCHAR(1024) NULL
email_hash  CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL
```

索引变更：

- 删除旧唯一索引 `uk_sys_user_email`；
- 新增唯一索引 `uk_sys_user_email_hash (email_hash)`。

相关 SQL：

- 新库初始化：`docs/sql/2026-11-08-contest-db-base.sql` 直接创建目标结构；
- 旧库结构迁移：`docs/sql/2026-12-19-sys-user-email-encryption.sql`，可重复执行；
- 开发种子：`2026-11-20-auth-dev-seed.sql`、`2026-11-18-multitenant-dev-seed.sql` 中的邮箱初始化为 `NULL`，不再写入明文邮箱。

旧库结构迁移脚本只改结构，不写明文、不生成密文。执行顺序为：补齐 `email_hash` 并建立 `uk_sys_user_email_hash` → 删除旧 `uk_sys_user_email` → 将 `email` 扩展为 `VARCHAR(1024)`。这样既避免旧索引超过 MySQL utf8mb4 索引键长度上限，也避免结构中缺少唯一约束。执行前必须备份并停止应用写入；结构迁移后必须运行 Java 迁移命令完成数据加密与校验。

## 3. 加密与盲索引设计

### 3.1 字段加密

- 算法：AES-256-GCM；
- 每次加密生成随机 12 字节 IV；
- GCM 认证标签：128 位，与密文一起保存；
- 密文格式：`v1:<iv>:<ciphertext+tag>`，IV 和密文部分使用标准 Base64 编码；
- 仅 `sys_user.email` 使用 `EncryptedEmailTypeHandler` 加密和解密；
- 数据库读取到非 `v1:` 历史明文时直接抛出 `EmailFieldCryptoException`，禁止静默回退明文；
- 空邮箱保持 `NULL`，不生成密文和盲索引。

### 3.2 盲索引

- `email_hash = HMAC-SHA256(indexKey, normalize(email))`；
- 规范化规则：去除首尾空白、转小写（`Locale.ROOT`）；
- 输出为 64 位小写十六进制字符串；
- `email_hash` 使用 `ascii_bin` 排序规则，保证盲索引精确比较；
- 所有按邮箱查询的登录、OTP、注册查重和找回密码路径统一按 `email_hash` 查询，不再对 `sys_user.email` 做明文精确查询。

### 3.3 密钥管理

后端只从进程环境变量读取两把独立密钥：

- `DB_FIELD_EMAIL_ENCRYPT_KEY`：AES-256-GCM 密钥；
- `DB_FIELD_EMAIL_INDEX_KEY`：HMAC-SHA256 盲索引密钥。

要求：

- 两把密钥均为 Base64 编码的 32 字节密钥；
- 不设置默认值，不从 `application.yml`、`application-secure.yml`、命令行参数等非环境变量来源读取；
- 缺失、Base64 非法或解码长度不是 32 字节时，应用启动失败，迁移命令也失败；
- 错误信息和日志不输出密钥值；
- 真实密钥不得写入仓库、日志、PR 或聊天记录；
- 部署脚本不得随机生成字段密钥，必须使用与库内密文/盲索引匹配的固定值；
- 本分支不做多版本密钥轮换；更换加密密钥或将索引密钥替换后需要单独的离线重加密/重建盲索引方案。

## 4. 业务链路适配

- 登录：`AuthUserLookupService.findByEmail` 按 `email_hash` 查询，读取后由 TypeHandler 解密邮箱；登录响应和 Redis 会话沿用既有逻辑（Redis 不在本次加密范围）；
- 邮箱 OTP：发送、找回密码申请和登录验证按盲索引判断账号是否存在；
- 注册：统一规范化邮箱，写入 `email`（由 TypeHandler 自动加密）和 `email_hash`；
- 找回密码：按盲索引定位账号，密码更新后撤销会话；
- 个人资料：`SysUserMapper` 读取 `SysUserDO` 时自动解密，未扩展到 `real_name`、`student_no`；
- 用户管理读取：通过 `SysUserDO` 的自动结果映射解密邮箱，不返回密文；
- 审计脱敏：`AuthAuditService`、`AccountAuditService` 将审计参数中的邮箱脱敏为 `s***@example.com`，不写入完整邮箱或 OTP。

## 5. Java 迁移命令

迁移命令入口：

`com.campus.contest.module.system.migration.SysUserEmailMigrationCommand`

支持的参数：

- `encrypt`：分批扫描 `sys_user`，跳过已以 `v1:` 开头的记录，加密明文邮箱并写入 `email_hash`；完成后删除旧索引 `uk_sys_user_email`；
- `verify`：检查结构（字段长度/类型、`email_hash` 字符集与排序规则、唯一索引、旧索引已删除）、密文格式与解密、盲索引一致性、记录数量和唯一性；
- `rollback`：预检解密、长度和规范化邮箱唯一性后，将明文写回 `email`，清理 `email_hash` 并恢复旧唯一索引 `uk_sys_user_email`，同时将 `email` 缩回 `VARCHAR(128)`。

在 `backend` 目录执行（环境变量由部署方在本机安全设置）：

```bash
mvn -B -Dmaven.test.skip=true spring-boot:run \
  -Dspring-boot.run.main-class=com.campus.contest.module.system.migration.SysUserEmailMigrationCommand \
  -Dspring-boot.run.arguments=encrypt

mvn -B -Dmaven.test.skip=true spring-boot:run \
  -Dspring-boot.run.main-class=com.campus.contest.module.system.migration.SysUserEmailMigrationCommand \
  -Dspring-boot.run.arguments=verify

# 仅在需要回滚且已停止应用写入时执行
mvn -B -Dmaven.test.skip=true spring-boot:run \
  -Dspring-boot.run.main-class=com.campus.contest.module.system.migration.SysUserEmailMigrationCommand \
  -Dspring-boot.run.arguments=rollback
```

命令读取 `SPRING_DATASOURCE_URL`（或 `MYSQL_URL`）、`SPRING_DATASOURCE_USERNAME`（或 `MYSQL_USERNAME`）、`SPRING_DATASOURCE_PASSWORD`（或 `MYSQL_PASSWORD`）以及两把字段密钥环境变量。

迁移日志只允许包含批次号、数量、用户 ID 和结果，禁止输出邮箱明文、邮箱密文、盲索引或密钥。迁移命令内部本身不做并发应用写入控制，执行期间必须停止应用写入。

## 6. 回滚边界

- 回滚前必须先停止新版应用，不能在新版应用仍读写密文/盲索引时回滚；
- 回滚会删除 `email_hash` 字段与唯一索引，并恢复明文和 `uk_sys_user_email`；
- 回滚后必须恢复旧版本应用，不能继续启动本分支的新版应用；
- 回滚前会检查解密失败、邮箱长度超过 128 字符和规范化后邮箱重复，发现异常时停止写回，避免破坏数据；
- 回滚命令可重复执行。

## 7. 验收检查项

1. 新库初始化 SQL 生成 `email VARCHAR(1024)`、`email_hash CHAR(64) ascii_bin` 和 `uk_sys_user_email_hash`，不包含旧 `uk_sys_user_email`；
2. 旧库迁移 SQL 可重复执行，不写入明文邮箱；
3. Java 迁移命令 `encrypt`、`verify`、`rollback` 可重复执行；
4. 迁移日志不包含邮箱明文、密文、盲索引和密钥；
5. 登录、邮箱 OTP、注册、找回密码、个人资料、用户管理读取通过真实 MySQL 回归；
6. `AuthAuditService`、`AccountAuditService` 审计邮箱脱敏为 `s***@example.com`；
7. 测试夹具和开发种子不写入明文邮箱；
8. 迁移、校验、回滚和业务回归全部通过前不合并 `develop`，也不修改共享数据库结构。

## 8. 相关文件

后端：

- `backend/src/main/java/com/campus/contest/module/system/crypto/EmailFieldCryptoService.java`
- `backend/src/main/java/com/campus/contest/module/system/crypto/EncryptedEmailTypeHandler.java`
- `backend/src/main/java/com/campus/contest/config/SysUserEmailMybatisConfig.java`
- `backend/src/main/java/com/campus/contest/module/system/migration/SysUserEmailMigrationService.java`
- `backend/src/main/java/com/campus/contest/module/system/migration/SysUserEmailMigrationCommand.java`
- `backend/src/main/java/com/campus/contest/module/system/entity/SysUserDO.java`
- `backend/src/main/java/com/campus/contest/module/system/service/AuthUserLookupService.java`
- `backend/src/main/java/com/campus/contest/module/system/service/impl/AccountServiceImpl.java`
- `backend/src/main/java/com/campus/contest/module/system/service/AuthAuditService.java`
- `backend/src/main/java/com/campus/contest/module/system/service/AccountAuditService.java`

测试与 SQL：

- `backend/src/test/java/com/campus/contest/module/system/crypto/EmailFieldCryptoServiceTest.java`
- `backend/src/test/java/com/campus/contest/module/system/crypto/EncryptedEmailTypeHandlerTest.java`
- `backend/src/test/java/com/campus/contest/module/system/migration/SysUserEmailMigrationCommandTest.java`
- `backend/src/test/java/com/campus/contest/module/system/migration/SysUserEmailMigrationMysqlTest.java`
- `backend/src/test/java/com/campus/contest/module/system/crypto/SysUserEmailMybatisMysqlTest.java`
- `docs/sql/2026-12-19-sys-user-email-encryption.sql`
- `docs/sql/2026-11-08-contest-db-base.sql`
- `scripts/validate-business-core.mjs`

## 9. 验证结果

本轮在隔离 MySQL 8.0 临时库（只创建和删除 `contest_email_field_test_*`，不修改共享 `contest_db`）完成验证：

- 邮箱字段专项单元测试：31 个测试通过，覆盖 AES-256-GCM 格式与随机 IV、篡改/错误密钥、盲索引、缺失/非法环境变量启动失败、TypeHandler、注册写入盲索引、登录按盲索引查询、审计邮箱脱敏和迁移命令参数校验；
- MySQL 迁移/校验/回滚回归：`SysUserEmailMigrationMysqlTest` 3/3 通过，覆盖结构 SQL 重复执行、`encrypt` 重复执行、`verify`、`rollback` 重复执行、尾部明文/密文/盲索引/索引校验、错误密钥、篡改密文、重复规范化邮箱恢复以及日志不含邮箱/密文/密钥；
- 真实 MyBatis-Plus Mapper/TypeHandler 回归：`SysUserEmailMybatisMysqlTest` 1/1 通过，覆盖插入自动加密、`selectById`/`selectList`/`selectPage` 自动解密、按 `email_hash` 查询、部分更新不破坏密文、历史明文读取失败以及唯一索引拦截重复邮箱；
- Java 迁移命令进程冒烟：在隔离临时库上以真实环境变量执行 `encrypt`、`verify`、`rollback`，退出码均为 0，密文/盲索引写入与回滚明文/索引恢复均符合预期，迁移日志未输出邮箱、密文或密钥；
- 后端全量回归（Surefire，启用 `RUN_EMAIL_FIELD_MYSQL_TESTS=true`）：`Tests run: 995, Failures: 0, Errors: 0, Skipped: 105`，`BUILD SUCCESS`；其中邮箱专项单元测试 31/31、MySQL 迁移/校验/回滚 3/3、MyBatis 集成 1/1 均通过；
- 业务契约校验：`node scripts/validate-business-core.mjs` 通过；
- `git diff --check` 通过。

说明：全量回归中的 105 个跳过项来自仓库既有的环境开关测试（Redis、真实 HTTP、外部存储等）；邮箱迁移/校验/回滚与 MyBatis 集成测试已在本轮全量回归中实际执行并通过。