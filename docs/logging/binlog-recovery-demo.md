# 日志追踪与 MySQL binlog 时点恢复演示

本文对应课程答辩中老师提出的第 `(4)` 条检查项：“能否根据日志恢复数据库数据”。演示脚本为 `scripts/logging/binlog-recovery-demo.ps1`，实际运行结果见 `docs/logging/evidence/2026-12-17-binlog-recovery/`。

## 1. 演示目标

演示使用 `trace_id` 和 `sys_oper_log` 定位误操作，再在隔离数据库中用“全量逻辑备份 + binlog 时点回放”恢复到误操作之前，同时保留备份之后、误操作之前的正常业务事务。

日志恢复链路如下：

```text
请求 trace_id
  → 查询 sys_oper_log：时间、模块、操作、请求路径、参数、目标记录
  → 确定 binlog 文件和时间/事务窗口
  → mysqlbinlog 解码确认误操作事务
  → 恢复逻辑备份并回放到误操作之前
  → 校验目标表数据和审计记录
```

`trace_id` 本身不会直接写入 MySQL binlog。它能帮助定位 `sys_oper_log` 及误操作时间、模块和目标记录；本项目把关键业务变更与审计记录放在同一数据库事务中，因此解码 binlog 时可以同时看到业务行事件和对应的 `sys_oper_log` 插入事件。

## 2. 隔离与安全边界

演示脚本创建两个独立临时 MySQL 容器：

- 容器 A：演示源库，真正执行正常业务事务和最后一条误操作事务；
- 容器 B：恢复目标库，只接收备份和复制出来的 binlog。

两个容器具有以下约束：

- 镜像默认使用 `percona:8.0`，与 MySQL 8.0 兼容，并自带容器内 `mysqlbinlog`；
- 使用 `--network none`，不发布任何宿主机端口；
- 只挂载本次运行创建的临时共享卷 `/recovery`，用于传入备份和复制 binlog；
- 两个容器中的数据库名都保持为 `contest_db`，不把源库 binlog 原样回放到另一个数据库名；
- 不连接开发库、测试库或正式库；
- 数据库密码在每次运行时随机生成，只存在脚本进程和临时容器环境中，不写入报告或文档；
- 演示结束或运行失败时自动删除两个临时容器和临时卷。

演示会先把项目基础表结构 `docs/sql/2026-11-08-contest-db-base.sql` 导入容器 A，再插入专门构造的演示竞赛数据，不使用真实用户数据。

## 3. 运行方式

环境要求：

- Docker Desktop 或 Docker Engine 可用；
- PowerShell 7 或 Windows PowerShell 5.1；
- 不需要宿主机安装 MySQL 客户端、`mysqldump` 或 `mysqlbinlog`；
- 首次运行前可以执行 `docker pull percona:8.0`。

在仓库根目录执行：

```powershell
pwsh -NoProfile -File .\scripts\logging\binlog-recovery-demo.ps1 `
  -OutputDirectory .\docs\logging\evidence\2026-12-17-binlog-recovery
```

如果只运行、不保存报告，可以省略 `-OutputDirectory`。调试脚本时可加 `-KeepContainers`，此时临时容器和卷会保留，便于检查；排查完成后应手动清理。

脚本不需要任何数据库密码参数，也不会读取 `.env` 中的开发库或正式库凭据。

## 4. 实际执行步骤

### 4.1 创建隔离源库和目标库

脚本先启动容器 A、B，并等待真实密码执行 `SELECT 1` 成功。随后只向容器 A 导入项目基础表结构和一条演示竞赛记录：

```text
contest.series_code = RECOVERY-DEMO-20261217
contest.intro       = 恢复前原始简介
```

### 4.2 逻辑备份并解析唯一回放起点

在容器 A 内执行：

```text
mysqldump --single-transaction --source-data=2 ...
```

若所用客户端不支持 `--source-data`，脚本自动降级为 `--master-data=2`。

脚本只从备份文件中解析恢复起点：

```text
SOURCE_LOG_FILE / SOURCE_LOG_POS
```

或：

```text
MASTER_LOG_FILE / MASTER_LOG_POS
```

实际运行环境中，即使命令使用 `--source-data=2`，部分 MySQL 8.0 客户端仍会在备份注释中输出 `MASTER_LOG_*`。本次证据中的 `embedded_position_marker` 为 `MASTER_LOG`，证明兼容解析逻辑已经实际命中。脚本不依赖备份额外执行 `SHOW MASTER STATUS` 来猜起点。

完成备份后，脚本会主动执行一次 `FLUSH BINARY LOGS`，让备份起点落在旧文件、正常事务和误操作落在新文件，以实际覆盖多 binlog 文件场景，而不是只验证单文件。

### 4.3 生成正常事务和最后一条误操作

逻辑备份之后，容器 A 依次执行：

1. 一条正常业务事务：更新竞赛简介和版本号，并同事务写入 `sys_oper_log`；
2. 在误操作之前记录安全停止位点；
3. 一条最后执行的误操作事务：再次覆盖竞赛简介，并写入唯一 `trace_id=trace-binlog-recovery-demo` 的 `sys_oper_log`。

误操作事务是容器 A 的最后一个业务事务，避免生产环境中“恢复某时点后，其后的其他正常事务也一起丢失”的歧义。

### 4.4 用 trace_id 定位误操作

脚本查询容器 A 的 `sys_oper_log`，得到：

- `trace_id`；
- 操作时间；
- 业务模块和操作名称；
- 请求路径；
- 脱敏后的请求参数；
- 对应目标表和业务键：`contest.series_code = RECOVERY-DEMO-20261217`。

随后执行 `FLUSH BINARY LOGS` 关闭当前 binlog 段，并把源容器的 `mysql-bin.*` 文件复制到共享卷，供容器 B 读取。

### 4.5 解码 binlog 确认误操作

在容器 B 内从备份起点文件依次解码到安全停止位点所在文件：

```text
mysqlbinlog --base64-output=DECODE-ROWS -vv \
  --start-position=<备份内嵌起点> \
  /recovery/binlog/mysql-bin.xxxxxx

mysqlbinlog --base64-output=DECODE-ROWS -vv \
  /recovery/binlog/mysql-bin.yyyyyy
```

第一条命令从备份内嵌起点开始，后续文件按 binlog 编号顺序继续解码；脚本不会只检查起始文件。

解码结果同时包含正常事务和误操作事务。误操作对应行事件中可以看到：

- `contest` 的错误更新行；
- `sys_oper_log` 插入行中的 `trace-binlog-recovery-demo`；
- 误操作内容与请求参数。

`--base64-output=DECODE-ROWS -vv` 只用于人工查看。它会把行事件输出为注释，不能直接用于恢复回放。脚本把“解码检查”和“实际回放”明确分成两条命令。

### 4.6 在容器 B 做时点恢复

先只还原逻辑备份，校验目标库仍是备份时点的原始值，且备份后的正常事务尚未出现。然后使用不带 `DECODE-ROWS/-vv` 的默认 `mysqlbinlog` 输出，按相同文件区间从备份内嵌起点回放到误操作之前的安全停止位点：

```text
mysqlbinlog --start-position=<备份内嵌起点> \
  --stop-position=<误操作前停止位点> \
  /recovery/binlog/mysql-bin.xxxxxx \
  | mysql --binary-mode=1 contest_db
```

这一步证明恢复不是只还原全量备份，而是使用了 binlog 的增量事务。

### 4.7 校验恢复结果

恢复正常需要同时满足：

- 容器 A 在误操作后，简介为“误操作覆盖：恢复时不应保留”，版本号为 `2`；
- 只还原逻辑备份时，容器 B 仍是“恢复前原始简介”、版本号 `0`，正常事务记录数 `0`；
- 完成 binlog 回放后，容器 B 是“正常业务更新：必须通过 binlog 回放保留”、版本号 `1`；
- 正常事务的 `sys_oper_log` 在容器 B 中存在 `1` 条；
- 误操作 `trace_id` 在容器 B 中为 `0` 条。
- 报告的 `multi_file_demo=true` 且 `replay_files` 包含备份起点文件到停止位点文件的完整区间。

本次实际运行中的上述检查全部通过。

## 5. 验收证据

本次实际运行的证据位于：

- `docs/logging/evidence/2026-12-17-binlog-recovery/report.json`：隔离方式、备份起点、trace 映射、恢复前后状态、全部检查结果和清理结果；
- `docs/logging/evidence/2026-12-17-binlog-recovery/decoded-trace-excerpt.txt`：binlog 解码片段，包含误操作 `trace_id` 和对应 `sys_oper_log` 行数据。

报告不包含数据库密码、容器环境变量或真实用户数据。

## 6. 生产环境注意事项

- `trace_id` 用于定位日志和缩小 binlog 时间/文件范围，不替代 DBA 对事务边界的确认；
- 全量备份必须包含固定的 binlog 起点，脚本采用备份内嵌的 `SOURCE_LOG_*` 或 `MASTER_LOG_*` 作为起点；
- 演示只做“恢复到误操作前时点”，不生成可执行的反向 SQL；
- 完整的时点恢复通常需要独立恢复库，不能直接在正式库上试跑；
- 若需要保留误操作之后的正常事务，需要另行做业务级选择性修复，不能直接用整库时点恢复；
- 源库与恢复目标库应保持相同数据库名，或由 DBA 使用明确的重写方案；本演示在两个临时容器中都使用 `contest_db`；
- 生产恢复必须使用独立、受控的数据库凭据，并保留备份文件、binlog 文件和操作审计。

## 7. 对应老师日志考核项

| 考核项 | 项目落地内容 |
| --- | --- |
| 操作日志、系统日志如何获取 | SLF4J + Logback；`operation.log`、`application.log`、`error.log`；业务审计写入 `sys_oper_log`；Nginx 与安全过滤器记录请求追踪信息 |
| 使用日志框架 | Logback 三路日志、滚动策略、MDC `traceId`、AOP 操作日志 |
| 根据日志快速定位异常和错误 | `trace_id`、错误分级、401/403/503 记录；EP-010/EP-122 查询接口与“日志审计”页面 |
| 根据日志恢复数据库数据 | 通过 `trace_id` 定位 `sys_oper_log`，结合逻辑备份和 binlog 回放到误操作之前；本目录提供脚本和实测证据 |
| AOP 技术 | `@OperationLog` 切面、参数脱敏、响应 ID 白名单、不改变业务返回和原始异常 |
