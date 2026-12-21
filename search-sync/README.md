# search-sync

全文检索 A 侧同步工具。MySQL 是事实源，Elasticsearch 是检索副本。

## 范围

- 创建版本化物理索引，例如 `contest_search_v1_20261205120000123_ab12cd34`。
- 使用公共 mapping `contest_search_v1.json`。
- 一条 Elasticsearch 文档对应一个 `contest_edition`，文档 `_id` 固定为 `edition_id`。
- 通过 JDBC 按 `edition_id` keyset 分页执行全量读取。
- 全量开始前记录 MySQL `SHOW MASTER STATUS` 的 binlog file 和 position。
- 通过 Canal Client 1.1.8 消费 `contest`、`contest_edition`、`sys_dict_type`、`sys_dict_item`。
- Canal 行事件只用于识别业务主键；收到事件后回查 MySQL，重新组装完整文档。
- 全量完成后补消费增量，确认 MySQL/ES 收敛后才切换目标 alias。
- ES 成功后原子持久化 checkpoint，随后 ACK Canal batch。
- ES 或 Canal 失败时有限重试，不 ACK 未完成批次，不推进 checkpoint。

## 运行模式

`--mode=bootstrap`

- 保留原全量重建行为。
- 要求全量期间源数据不变化。
- 全量计数校验通过后切换 alias。

`--mode=bootstrap-then-incremental`

- 先打开 Canal 订阅并压住首个未 ACK 批次，锚定全量期间的 replay 窗口。
- 记录并持久化 binlog 起点。
- 创建 staged 索引并执行全量导入。
- 从起点补消费增量。
- 校验 MySQL/ES 数量后切换目标 alias。
- 切换后继续在线增量消费。

`--mode=incremental`

- 读取已有 checkpoint，复用同一 Canal destination 和物理索引。
- 从 Canal 最后成功 ACK 的位置继续补消费。
- 要求 checkpoint、destination、alias 和物理索引保持一致。

## 全量和增量衔接

```text
打开 Canal 订阅并预取首批
→ 记录 MySQL binlog file + position
→ 持久化 FULL_LOADING checkpoint
→ 全量导入 staged 索引
→ 从记录位点补消费
→ 校验数量收敛
→ 切换 alias
→ checkpoint 进入 READY
→ 持续增量
```

启动顺序不能反过来。位点必须在全量开始前取得。

## 增量文档重建规则

| Canal 事件 | 回查和写 ES |
| --- | --- |
| `contest` INSERT/UPDATE/DELETE | 回查该 `contest_id` 下全部有效届次，upsert 全部有效文档，并删除已失效的历史 `edition_id` |
| `contest_edition` INSERT/UPDATE/DELETE | 回查对应 `edition_id`；有效则 upsert，不存在或逻辑删除则 delete |
| `sys_dict_type` / `sys_dict_item` | 回查全部有效分类文档并重新 upsert，确保 `category_name` 与字典最新值一致 |

规则说明：

- 逻辑删除和物理删除都会移除 ES 文档。
- 取消发布后按 MySQL 最新状态写入 `DRAFT`；普通用户是否可见由 B 侧统一权限过滤器决定。
- 重复事件重复处理时仍写入同一个 `_id=edition_id`，结果幂等。
- 不把 binlog 行直接写 ES，避免缺字段和跨表关联失真。

## Checkpoint

默认状态文件：

```text
search-sync-state.json
```

可通过 `SEARCH_CANAL_CHECKPOINT_FILE` 指定绝对路径。文件使用同目录临时文件写完后再原子替换。

保存内容：

- 阶段 `FULL_LOADING`、`INCREMENTAL` 或 `READY`；
- destination、目标 alias 和物理索引；
- 最后成功 binlog file、position；
- 最后事件 ID 和事件时间；
- 成功、失败、重试次数；
- 最近失败原因。

checkpoint 只在对应事件的全部 ES upsert/delete 成功后写入。Canal ACK 在 checkpoint 持久化后执行。

## Canal 语义

Canal Client 1.1.8 的 `clientId` 固定为 `1001`，不能通过当前公共 API 配置。因此：

- 一个 destination 只能由一个 search-sync 消费者独占。
- 不要用同一个 destination 启动第二个消费者。
- 修改过滤规则后，应确认该 destination 的 client meta 不会与旧过滤规则冲突。
- 测试使用独立 destination 或独立 Canal data/meta 目录，禁止和 live 同步消费者共用。

服务启动时已打开 Canal 订阅。正常停机或重启后，Canal Server 从该 destination 最后成功 ACK 的位置 replay；本地 checkpoint 用于业务状态、审计和一致性判断。

## 环境变量

MySQL 和 Elasticsearch：

```text
MYSQL_URL
MYSQL_USERNAME
MYSQL_PASSWORD
SEARCH_ELASTICSEARCH_URIS
SEARCH_CONTEST_ALIAS
SEARCH_ES_CONNECT_TIMEOUT
SEARCH_ES_SOCKET_TIMEOUT
SEARCH_ES_USERNAME
SEARCH_ES_PASSWORD
```

Canal：

```text
SEARCH_CANAL_HOST
SEARCH_CANAL_PORT
SEARCH_CANAL_DESTINATION
SEARCH_CANAL_USERNAME
SEARCH_CANAL_PASSWORD
SEARCH_CANAL_FILTER_REGEX
SEARCH_CANAL_BATCH_SIZE
SEARCH_CANAL_IDLE_TIMEOUT
SEARCH_CANAL_MAX_RETRIES
SEARCH_CANAL_RETRY_BACKOFF
SEARCH_CANAL_CHECKPOINT_FILE
SEARCH_CANAL_IDLE_EXIT_COUNT
```

`SEARCH_CANAL_FILTER_REGEX` 是客户端请求的 Java 正则。在 PowerShell 单引号中应写成单反斜杠：

```powershell
$env:SEARCH_CANAL_FILTER_REGEX='contest_db\.(contest|contest_edition|sys_dict_type|sys_dict_item)'
```

`SEARCH_CANAL_IDLE_EXIT_COUNT` 默认为 `0`，表示持续运行。测试时可设为正整数，在连续空轮询后退出。

## 构建

项目要求 JDK 17：

```powershell
$env:JAVA_HOME='C:\Users\mm315\.jdks\ms-17.0.20.1'
$env:Path="$env:JAVA_HOME\bin;$env:Path"

cd search-sync
mvn clean package
```

产物：

```text
search-sync/target/search-sync.jar
```

## 首次全量加增量

公共 Docker 基线已采用 `canal/canal-server:v1.1.8`，使用双 listener、独立 Canal 账号和 `contest_db` 过滤规则。

准备 `docker/.env` 后启动公共基础设施：

```powershell
cd docker
docker compose --env-file .env up -d mysql elasticsearch canal-server
```

执行：

```powershell
java -jar search-sync/target/search-sync.jar `
  --mode=bootstrap-then-incremental `
  --batch-size=500
```

输出包含：

```json
{
  "physical_index": "contest_search_v1_...",
  "alias": "contest_search_live",
  "mysql_document_count": 6,
  "elasticsearch_document_count": 6,
  "batch_count": 1,
  "previous_indices": []
}
```

全量已完成的环境只启动增量：

```powershell
java -jar search-sync/target/search-sync.jar --mode=incremental
```

## 状态和监控日志

服务输出：

- Canal 连接状态；
- 当前 destination；
- 最后成功 binlog file + position；
- 最近处理事件时间；
- 成功、失败、重试次数；
- 当前同步延迟秒数。

日志不输出 MySQL 密码、Canal 密码或 ES 认证信息。

## 失败和恢复

- 单事件失败采用有限指数退避。
- 超过重试上限时回滚当前 Canal batch，不 ACK，不推进 checkpoint。
- 失败原因、事件 ID、binlog 位点和重试次数写入状态文件。
- ES 故障不阻止 MySQL 业务提交。
- ES 恢复后，使用同一位点重跑增量即可追平。
- Canal Server 中断后，从最后成功 ACK 的位置恢复。
- 如果状态阶段仍是 `FULL_LOADING`，不要直接进入增量模式；重新执行 `bootstrap-then-incremental`。

## 隔离联调环境

`scripts/prepare-search-it.ps1` 创建隔离数据库，执行公共建表、认证、RBAC、多组织、分类基线，然后应用 `integration/prepare-search-it.sql`。

```powershell
pwsh -File search-sync/scripts/prepare-search-it.ps1 `
  -Database contest_search_incremental_it_20261205 `
  -RootPassword $env:MYSQL_ROOT_PASSWORD `
  -Recreate
```

PR-S2 必须使用独立：

- MySQL database；
- Elasticsearch alias；
- 临时物理索引；
- Canal destination 或独立 Canal data/meta 目录；
- checkpoint 文件。

禁止在增量测试中切换 `contest_search_live` 或修改 B/C 的 `contest_search_it_20261204`。

`integration/canal/` 提供隔离 Canal 的 instance template、TCP 参数和 Maven 依赖描述，用于在无法获取 Docker 镜像时启动官方 Canal 1.1.8 Server。不得把渲染后的密码文件提交 Git。

## 测试

```powershell
mvn test
```

默认测试覆盖：

- Canal `RowChange` 和列映射；
- 业务主键回查重建规则；
- contest/edition/dictionary 文档变更；
- checkpoint 原子写和位点不回退；
- ES 成功后写 checkpoint 再 ACK；
- 有限重试和失败回滚；
- 同一批次重复处理仍使用同一文档 `_id`。

真实 ES 测试：

```powershell
$env:RUN_SEARCH_ES_TESTS='true'
mvn test
```

真实 Canal/MySQL/ES 联调至少覆盖：

- 全量开始前取得位点；
- 全量期间 DML 后补消费；
- contest 变化重建全部届次；
- edition 更新、新增、物理删除、逻辑删除；
- 分类字典更新；
- 同一 `_id` 重复 upsert；
- 同步进程停机和 Canal Server 重启恢复；
- ES 写失败不推进位点，恢复后追平；
- 临时数据库、索引和 alias 清理。

## 已知边界

- checkpoint 文件与 Elasticsearch 不在同一事务中。
- ES 写成功后、checkpoint 落盘前进程崩溃时，事件会重放；固定 `_id` 保证最终幂等。
- checkpoint 落盘后、ACK 前进程崩溃时，事件会重放；同样由固定 `_id` 保证幂等。
- Canal Client 没有任意指定 TCP 起点的方法，因此首次全量采用“先订阅并压住批次”的机制；已运行环境依赖 Canal 持久化 ACK、业务 checkpoint 和幂等写入共同恢复。
- 如果 Canal binlog 已清理，启动时明确失败，要求重新执行全量，不静默跳到最新位点。
