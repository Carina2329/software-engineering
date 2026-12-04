# search-sync

全文检索一期 A 侧全量索引同步工具。MySQL 是事实源，Elasticsearch 是检索副本。

## 一期范围

- 创建版本化物理索引，例如 `contest_search_v1_20261204160000123_ab12cd34`。
- 使用公共 mapping `contest_search_v1.json`。
- 一条 Elasticsearch 文档对应一个 `contest_edition`。
- 通过 JDBC 按 `edition_id` keyset 分页读取 MySQL。
- 使用 `_bulk` 幂等写入，主键为 `edition_id`。
- 刷新索引并校验 MySQL/Elasticsearch 文档数。
- 全量成功后原子切换别名 `contest_search_live`。
- 校验失败时不切换别名，并删除失败的临时索引。
- 支持 `--keep-old-indices=true` 保留切换前索引。

一期不实现 Canal 增量消费。

## 环境变量

公共 `docker/.env.example` 已提供：

```text
MYSQL_URL
MYSQL_USERNAME
MYSQL_PASSWORD
SEARCH_ELASTICSEARCH_URIS
SEARCH_CONTEST_ALIAS
SEARCH_ES_CONNECT_TIMEOUT
SEARCH_ES_SOCKET_TIMEOUT
```

如 Elasticsearch 开启安全认证，可额外设置：

```text
SEARCH_ES_USERNAME
SEARCH_ES_PASSWORD
```

## 构建

```powershell
cd search-sync
mvn clean package
```

产物：

```text
search-sync/target/search-sync.jar
```

## 全量重建

先准备 `docker/.env` 并启动公共 MySQL 和 Elasticsearch：

```powershell
cd docker
docker compose --env-file .env up -d mysql elasticsearch
```

在当前 PowerShell 设置 `docker/.env` 中对应变量后执行：

```powershell
java -jar search-sync/target/search-sync.jar --batch-size=500
```

成功输出包含：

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

## 可重复的隔离联调环境

`scripts/prepare-search-it.ps1` 会创建或重建
`contest_search_it_20261204`，执行公共建表、认证、RBAC、多组织、分类基线，
然后应用 `integration/prepare-search-it.sql`。

脚本只操作显式指定的隔离数据库；不带 `-Recreate` 时如果数据库已存在会直接失败。

```powershell
pwsh -File search-sync/scripts/prepare-search-it.ps1 `
  -RootPassword root123 `
  -DockerExecutable "C:\Program Files\Docker\Docker\resources\bin\docker.exe" `
  -Recreate
```

准备完成后执行：

```powershell
$env:MYSQL_URL='jdbc:mysql://127.0.0.1:3306/contest_search_it_20261204?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false'
$env:MYSQL_USERNAME='root'
$env:MYSQL_PASSWORD='root123'
$env:SEARCH_ELASTICSEARCH_URIS='http://127.0.0.1:9200'
$env:SEARCH_CONTEST_ALIAS='contest_search_live'
java -jar search-sync/target/search-sync.jar --batch-size=2
```

隔离数据覆盖：

| 届次 | 状态 | visibility | 权限场景 |
| --- | --- | --- | --- |
| 2026年A大学统计建模校赛 | REGISTERING | SCHOOL | student_a 本校可见 |
| 2026年B大学统计建模校赛 | SUBMITTING | SCHOOL | student_b 本校可见 |
| 2026年四川省统计建模省赛 | REVIEWING | PROVINCE | 四川学生/省份管理员 |
| 2026年全国统计建模决赛 | PUBLISHING | PUBLIC | 所有登录用户 |
| 2026年四川省软件设计赛 | ARCHIVED | UNLISTED | 仅 EVENT scope |
| 2026年四川省软件设计赛-权限草稿 | DRAFT | DRAFT | 普通用户不可见 |

`search_reviewer` 同时具有 `REVIEWER + EVENT` 范围授权，用于验证未授权
UNLISTED 不返回、授权后可返回的真实权限链路。详细账号和范围会在全量同步完成后
由 A 交接给 B/C。

本地演示账号来自公共认证契约：

| 用户名 | 密码 | 用途 |
| --- | --- | --- |
| `student_a` | `StudentA#2026` | 四川 A 大学学生、普通用户 |
| `school_admin_a` | `StudentA#2026` | A 学校组织管理员 |
| `province_admin_sc` | `Admin#2026Demo` | 四川省范围管理员 |
| `national_admin` | `Admin#2026Demo` | 国家级主办组织管理员 |
| `search_reviewer` | `StudentA#2026` | REVIEWER + EVENT，仅绑定 UNLISTED 届次 |

## 验证

```powershell
Invoke-RestMethod 'http://127.0.0.1:9200/_alias/contest_search_live'
Invoke-RestMethod 'http://127.0.0.1:9200/contest_search_live/_count'
Invoke-RestMethod 'http://127.0.0.1:9200/contest_search_live/_search?size=3&pretty=true'
```

还可以检查 IK 分析器：

```powershell
Invoke-RestMethod -Method Post `
  -ContentType 'application/json' `
  -Uri 'http://127.0.0.1:9200/contest_search_live/_analyze' `
  -Body '{"analyzer":"contest_ik_smart","text":"全国大学生数学建模竞赛"}'
```

## 一致性边界

一期全量同步要求导入期间源数据不发生变化。程序会在导入前后比较 MySQL 文档数；如果发生变化，会中止且不切换别名，提示重新执行全量重建。持续变更由二期 Canal 增量链路处理。
