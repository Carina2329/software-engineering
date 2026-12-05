# 全文检索最终联合验收结果

## 1. 结论

验收通过。MySQL、Elasticsearch、Canal、search-sync、后端和前端均在本机真实运行并完成联调。

最终数据已恢复到基线：

- MySQL 文档数：`6`
- Elasticsearch 文档数：`6`
- 最终物理索引：`contest_search_v1_20261205124537923_6169bade`
- checkpoint：`READY`，位点 `mysql-bin.000001:806330`
- 代码基线：`feature/business-core@7307d6a`

## 2. 最终环境

| 项目 | 值 |
| --- | --- |
| 主机 | `谷` |
| Windows 用户 | `谷\mm315` |
| 后端 | `http://127.0.0.1:8080` |
| API 前缀 | `http://127.0.0.1:8080/api/v1` |
| 前端 | `http://127.0.0.1:5173` |
| Canal | `127.0.0.1:11111` |
| Elasticsearch | `http://127.0.0.1:9200` |
| MySQL | `127.0.0.1:3306` |
| 测试数据库 | `contest_search_acceptance_it_20261205` |
| ES alias | `contest_search_acceptance_20261205` |
| 最终物理索引 | `contest_search_v1_20261205124537923_6169bade` |
| checkpoint 阶段 | `READY` |
| checkpoint 位点 | `mysql-bin.000001:806330` |

最终进程：

| 进程 | PID |
| --- | ---: |
| search-sync | `35220` |
| backend | `31044` |
| Canal | `27100` |
| Vite | `65596` |

机器可读状态见 `system-state.json`。

## 3. 构建与自动测试

### 后端

```powershell
mvn -DskipTests package
```

结果：`BUILD SUCCESS`，耗时约 57 秒。完整日志见 `backend-build.log`。

### search-sync

```powershell
$env:RUN_SEARCH_ES_TESTS='true'
mvn clean package
```

结果：

```text
Tests run: 20, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

完整日志见 `search-sync-build.log`。

### 前端

```powershell
pnpm run build
```

结果：

```text
vue-tsc -b && vite build
2388 modules transformed
BUILD SUCCESS
```

## 4. 基础数据

验收开始和结束均为 MySQL/ES `6/6`。

基线数据：

| edition_id | contest_id | 状态 | 可见范围 |
| ---: | ---: | --- | --- |
| 1 | 1 | REGISTERING | SCHOOL |
| 2 | 1 | SUBMITTING | SCHOOL |
| 3 | 1 | REVIEWING | PROVINCE |
| 4 | 1 | PUBLISHING | PUBLIC |
| 5 | 2 | ARCHIVED | UNLISTED |
| 6 | 2 | DRAFT | DRAFT |

完整前后数据见：

- `data-before.json`
- `data-after.json`

## 5. EP-109、EP-110 与权限矩阵

证据阶段说明：

- `backend-evidence.json` 中的 32 个请求、trace_id 和七账号权限矩阵，是最终 bootstrap 重建前的中间索引 `contest_search_v1_20261205113058845_1cc3d156` 上采集的。
- 该中间阶段以检查 point `mysql-bin.000001:758672` 结束。
- 上述请求结论继续有效，但最终索引和 checkpoint 结论只使用 `data-after.json`、`system-state.json` 和本报告第 1 节中的最终状态。
- 两个阶段已在 `backend-evidence.json` 的 `capturePhase` 与 `finalAcceptanceState` 字段中明确拆分，不再混用。

### EP-109

| 账号 | 查询 | 结果 |
| --- | --- | --- |
| student_a | `统计` | CONTEST 1；EDITION 1、3、4 |
| student_b | `统计` | CONTEST 1；EDITION 2、3、4 |
| search_reviewer | `软件` | CONTEST 2；EDITION 5 |

EDITION 联想均展示所属 `contest_name`。截图见 `frontend-suggestions.png`。

### EP-110

| 账号 | 关键字 | matched edition_id | trace_id |
| --- | --- | --- | --- |
| student_a | `统计` | 1、3、4 | `f19d18f9f13d4c29bf3e8a4885c02524` |
| student_b | `统计` | 2、3、4 | `8908de07bcfb416ea1aebcbf7a5c0d13` |
| school_admin_a | `统计` | 1 | `84c707a3bc054762b63ac3e3a6b1001c` |
| province_admin_sc | `统计` | 3 | `d523bcc406ee4f459a2127b08c3adc58` |
| national_admin | `统计` | 4 | `6fc79834b3ac46c6830b0f221ed485f2` |
| search_reviewer | `软件` | 5 | `dd59ebe541214b3a9d4d70b7b90c30be` |
| admin_demo | `统计` | 1、2、3、4 | `3f5c921d24f54f07aa379640f5afeef1` |

UNLISTED 验证：

- student_a 查询“软件”：0 条。
- search_reviewer 查询“软件”：仅 edition 5。
- DRAFT edition 6 对所有普通用户不可见。

### 错误响应

| 场景 | HTTP | code | trace_id |
| --- | ---: | ---: | --- |
| 未登录 | 401 | 30001 | `ce161b566e494a5e8c080911a654ddd7` |
| `q=数` | 400 | 10001 | `b06bb57351594dcaa02434dd6af46026` |
| 非法 `search_after` | 400 | 10001 | `401548b2dc86466299bd7890e8f16b3a` |

全部请求、响应与 trace_id 在：

- `backend-evidence.json`
- `trace-ids.csv`
- `permission-matrix.json`

## 6. 增量数据变更

### 竞赛名称修改

- 修改前：`全国大学生统计建模大赛`
- 修改后：`全国大学生统计建模大赛-验收修改`
- 后端和 ES 均实时读取到新值
- 恢复后再次实时读取原值

### 届次新增与物理删除

- 临时新增 edition_id：`9`
- ES 数量：`6 → 7`
- 新增文档可读取
- 物理删除后 ES 数量：`7 → 6`
- 文档 GET 返回 not found

### 分类展示名修改

- 修改前：`数学建模类`
- 修改后：`数学建模类-验收修改`
- ES 中受影响文档数：`4`
- ES 的 `category_name` 同步更新
- 恢复后重新为 `数学建模类`

### 取消发布

- edition 4 更新为 `DRAFT/DRAFT`
- ES 文档立即反映 DRAFT
- 等搜索刷新后，student_a 的 matched editions 为 `1,3`，不包含 `4`
- 恢复为 `PUBLISHING/PUBLIC` 后重新可检索

## 7. ES 故障与恢复

仅对测试索引设置 `index.blocks.write=true`，不改 MySQL：

```text
初始 checkpoint：757110
故障后 checkpoint：757110
failure_count：1
retry_count：3
恢复后 checkpoint：757876
```

故障期间 MySQL 写入成功，checkpoint 未推进；解锁后从同一事件恢复并追平。

该故障注入发生在最终 bootstrap 重建前的中间索引阶段，因此位点 `757110 → 757876` 只证明故障恢复语义，不代表最终 READY 位点。最终验收结束后重新执行 bootstrap，最终位点为 `mysql-bin.000001:806330`。

证据见 `es-failure-recovery.json`。

## 8. 前端交互验收

### 联想

- 查询：`统计`
- 返回 4 条：1 个 CONTEST，3 个 EDITION
- EDITION 均显示所属竞赛名
- `aria-expanded=true`
- `aria-activedescendant=contest-search-option-0`

![联想与键盘选择截图](frontend-keyboard-selection.png)

### 单字符

- 输入 `数`
- 页面显示“至少输入 2 个字符”

![单字符提示](frontend-single-char.png)

### 结构化高亮

- 最终复测页面渲染 3 个 `mark.highlight-mark`
- 不使用 HTML 高亮字符串
- 计数以 `document.querySelectorAll('mark.highlight-mark').length` 的最终 DOM 实测为准
- 早期 `real-merged-smoke` 中的 14 个 `mark` 属于更长查询词的独立 smoke，不纳入本报告最终结论

![结构化高亮](frontend-search-1280.png)

### 加载更多

- 临时准备 21 个可检索竞赛
- 首次显示：20 个竞赛
- 点击“加载更多”后：21 个竞赛
- 唯一标题：21
- 末页按钮：`没有更多结果`，disabled

截图：

- `frontend-load-more-before.png`
- `frontend-load-more-after.png`

### 跨页去重

临时为一个竞赛增加 20 个额外届次：

- 首页去重后只有 1 张竞赛卡
- `next_search_after` 仍非 null
- 点击加载更多后自动继续翻页
- 最终仍只有 1 张卡，无重复竞赛
- 到达末页后显示“没有更多结果”

截图：

- `frontend-dedup-before.png`
- `frontend-dedup-after.png`

### URL 恢复

- URL：`#/contests?q=统计`
- 刷新后输入框恢复“统计”
- 结果卡恢复 1 条

### 空、错误和重试

- 空结果：`frontend-empty.png`
- ES 停止：`frontend-error.png`
- ES 恢复后点击“重试”：`frontend-retry-success.png`

### 四种宽度

- `frontend-search-375.png`
- `frontend-search-768.png`
- `frontend-search-1024.png`
- `frontend-search-1280.png`

使用 Chrome DevTools Protocol `Emulation.setDeviceMetricsOverride`，`deviceScaleFactor=1`，逐档设置准确 CSS 视口。没有沿用窗口外框尺寸，也没有 `1.2` 页面缩放。

| 目标 CSS 宽度 | 实测 innerWidth | documentElement.clientWidth | body scrollWidth | 横向溢出 |
| ---: | ---: | ---: | ---: | --- |
| 375 | 375 | 360 | 360 | false |
| 768 | 768 | 768 | 768 | false |
| 1024 | 1024 | 1024 | 1024 | false |
| 1280 | 1280 | 1280 | 1280 | false |

375 档的 `clientWidth=360` 来自 15px 垂直滚动条；`bodyScrollWidth=360`，小于 `innerWidth=375`，不存在横向溢出。

### 防抖、取消旧请求与乱序保护

| 场景 | 实测结果 |
| --- | --- |
| 防抖 | 间隔 100ms 输入“统计”→“软件”，只产生 1 个最终值“软件”的联想请求；首个输入请求数为 0 |
| 取消旧请求 | 慢请求“统计”收到 `net::ERR_ABORTED`，服务端记录 `clientClosedBeforeResponse=true`；“软件”请求返回 200 |
| 乱序保护 | 禁用传输层 XHR abort、允许旧响应晚到后，最终输入仍为“软件”，页面只展示软件相关的 2 条联想，旧“统计”响应没有覆盖新结果 |

### 键盘与外部点击

| 操作 | 实测结果 |
| --- | --- |
| 初始联想 | `aria-expanded=true`，`aria-activedescendant=contest-search-option-0` |
| ArrowDown | 活动项变为 `contest-search-option-1` |
| ArrowUp | 活动项恢复为 `contest-search-option-0` |
| Enter | 回填“全国大学生统计建模大赛”，关闭联想，执行 EP-110，页面显示 1 张结果卡 |
| Escape | `aria-expanded=false` |
| 点击外部 | 真实鼠标点击页面标题区域非交互位置，`aria-expanded=false`，弹层移除，焦点回到 `BODY` |

完整机器可读记录见 `frontend-interactions.json`，精确视口记录见 `frontend-responsive.json`。

最终结果页以 `frontend-search-1280.png` 为准。

## 9. 证据索引

- `backend-evidence.json`：完整 HTTP 请求、响应、trace_id、前后数据
- `trace-ids.csv`：所有请求 trace_id
- `permission-matrix.json`：账号权限矩阵
- `data-before.json` / `data-after.json`：MySQL/ES 前后数据
- `es-failure-recovery.json`：ES 故障与 checkpoint
- `frontend-interactions.json`：防抖、取消旧请求、乱序保护、键盘和外部点击证据
- `frontend-responsive.json`：准确 CSS 视口与横向溢出实测
- `frontend-summary.json`：前端断言汇总
- `screenshot-manifest.json`：截图尺寸、大小、SHA256
- `search-sync-build.log`
- `backend-build.log`

公开结果包不包含运行时 stdout/stderr、PID 或任何原始进程日志；必要的运行证据已经转换为上述结构化 JSON。

## 10. 临时数据清理

以下临时资源已在验收结束前删除，并重新执行最终 bootstrap：

- 21 个分页验收竞赛
- 21 个对应届次
- 20 个跨页去重届次
- 临时修改的竞赛名、分类名和 DRAFT 状态均已恢复

最终 MySQL/ES 文档数恢复为 `6/6`，checkpoint 为 `READY`。

## 11. 秘密泄露返修

- 已确认旧包中的 `canal.err.log` 含 Canal `reportPasswd` 明文。
- 新结果包完全排除 `canal.err.log` 和全部运行时 stdout/stderr。
- Canal 测试账号 `canal_acceptance` 已在原验收清理阶段删除，不存在可继续复用的有效账号；若后续重建该账号，必须生成新随机密码。
- 当前仓库树中已删除 `frontend.pid`；正式 ZIP 也不包含任何运行时 stdout/stderr 或 PID 文件。
- 使用旧包中的原始泄露值扫描当前 `C:\ruanjan` 工作树，排除 `.git` 和二进制产物后，复用命中数为 `0`。
- 最终包在打包后执行 `reportPasswd`、JWT、Bearer token 和常见凭据字段扫描，扫描通过。
- force-push 只替换了分支引用，没有清除 GitHub 旧公开提交 `2b66dfdc60d4f44e495cb603d8409148b1ea0a1f` 的不可达 Git 对象、缓存归档或提交 URL。当前状态不得表述为“GitHub 历史已清除”。
- 若必须使旧对象不可访问，应继续执行 GitHub 敏感数据清除流程，或将仓库设为私有。
