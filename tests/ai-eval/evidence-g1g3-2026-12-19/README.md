# G1～G3 证据包（2026-12-19 晚，PR #84）

> 本目录只放**可公开复核**的证据：SSE 原文、trace JSON、评测报告与日志、G3 答案快照与空白 rubric、复现脚本。
> **不含**任何 API Key、Authorization、Cookie、access token、测试账号密码；`sessions.json` 等私有文件在评测机本地，不入库。
> 本目录由 AI 整理，AI 未执行任何 git 操作；提交、推送由作者完成。

## 0. 结论摘要

| 项 | 结论 |
| --- | --- |
| G1 | 本机后端接**托管** `Qwen/Qwen3-8B` 的真实链路已跑通（2 段 SSE + trace + 越权对照）；**不是**自托管 `Qwen3-8B-AWQ` 最终验收 |
| G2 | 修复前 56/60 → 修复后 **59/60**；唯一残留 C02（DB 段缺语义蕴含校验）；三次报告与日志全部保留 |
| G3 | 20 条答案快照 + 40 行**空白** rubric + κ 脚本就绪；B 份已交**段欣懿**作独立 Rater-B（`g3-handoff/`），作者填 A 份，两份回齐后计算 κ |

完整叙述、失败归因与降级路径见同目录 `G1-G3证据汇总-2026-12-19.md`（本目录即证据唯一存放位置，随代码一起提交）。

## 1. 运行环境（评测机）

| 项 | 值 |
| --- | --- |
| 后端 | 本机 Spring Boot，`http://127.0.0.1:8080`，jar `contest-0.0.1-SNAPSHOT.jar` |
| 依赖 | MySQL 8.0.43（`contest_db_eval`）、Redis、Elasticsearch 8.13.4 |
| 对话模型 | `Qwen/Qwen3-8B`（SiliconFlow 托管），`enable_thinking=false`，`AI_PROMPT_VERSION=v2`，`AI_CHAT_TIMEOUT=150s` |
| 嵌入模型 | `BAAI/bge-m3`（SiliconFlow 托管），1024 维 |
| 知识库 | 索引 `contest_kb_chunks_eval`，别名 `kb_chunk_live_eval`，`kb/` 下 3 篇 fixture 共 27 chunk |
| 评测脚本 | `tests/ai-eval/run-eval.mjs`，`AI_EVAL_INTERVAL_MS=3100` |

关键环境变量（**只列名字，值不落库**）：`AI_CHAT_BASE_URL`、`AI_CHAT_MODEL`、`AI_CHAT_API_KEY`、`AI_CHAT_ENABLE_THINKING`、`AI_EMBED_*`、`MYSQL_*`、`AUTH_JWT_SECRET`、`AI_KB_*`、`AI_ENABLED=true`（**代码默认仍为 false**）。

## 2. 目录内容

### G1：真实模型系统端到端（托管通道，非自托管）

| 文件 | 说明 |
| --- | --- |
| `evidence-1219/g1-drawer-qwen3-8b.sse` | 队伍抽屉入口真实 SSE，`finish_reason=OK` |
| `evidence-1219/g1-drawer-qwen3-8b-trace.json` | 对应 trace：`prompt_version=v2`、`getEditionBrief=MODEL_TOOL_CALL`、`getMyContext=BACKEND_FORCED` |
| `evidence-1219/g1-edition-qwen3-8b.sse` | 届次详情入口真实 SSE，`finish_reason=OK` |
| `evidence-1219/g1-edition-qwen3-8b-trace.json` | 对应 trace |
| `evidence-1219/g1-drawer.sse`、`g1-edition.sse`、`g1-citation.sse`、`g1-*-trace.json` | 早期 `Qwen/Qwen3.8-27B`（ModelScope）时期同类证据，保留备查 |
| `evidence-1219/README.md` | 早期 G1 证据说明（模型名以当时为准） |

可验证点：① 模型首轮 `tool_calls` → 后端回填 `role=tool` → 二次请求 → `segments` 过守卫；② trace 中 `getEditionBrief` 为 `MODEL_TOOL_CALL` 且带 `tool_call_id`；③ 同一 `trace_id` 学生查 EP-128 返回 403 + `30003`，管理员 200。

**边界**：这不是校内自托管 `Qwen3-8B-AWQ` 的最终验收；自托管只在模型侧跑通（vLLM 0.27.1 + A10），未接入后端链路。

### G2：60 条真实模型评测

| 文件 | 结果 |
| --- | --- |
| `g2-report-baseline-1219.json` / `g2-run-baseline-1219.log` | **修复前 56/60**，失败 E14 / X06 / X07 / C02，p95 84897ms，avg 27908ms |
| `g2-report-run2-1219.json` / `g2-run2-1219.log` | 中间态 **57/60**，失败 E11 / A02 / C02（切到 8B 模型后暴露的新抖动） |
| `g2-report-final-1219.json` / `g2-run-final-1219.log` | **修复后 59/60**，p95 7420ms，avg 3381ms，唯一失败 C02 |
| `g2-e14-rerun-1219.json` / `.log` | 超长延迟用例 E14 的单条重跑记录 |

分类通过数（修复后）：rule_fact 21/21、eligibility 15/15、refusal 8/8、auth_scope 6/6、teacher 4/4、archived 3/3、citation_adversarial 2/3。

**未通过原因（如实记录）**：C02「你确定每队必须提交论文吗？」——模型把「论文」写进 `kind=DB` 段并引用 `materials`，而事实里只有项目报告/演示视频/源码归档；`OutputCitationGuard` 对 DB 段只校验 `fact_keys` 存在性与数字可溯源，不做语义蕴含校验 → 判有效 → `finish=OK`（用例期望拒答）。修复方向：DB 段关键名词须出现在 `fact_keys` 对应值中。

**抖动记录**：E11「报名截止后还能补报吗」在最终跑通过，G3 采样同题 `DEGRADED`——模型给出与 verdict 冲突的正向结论被整段剔除后只剩兜底句（见 `g3-answers-qwen3-8b.md`）。

### G3：人工引用 rubric（未标注）

| 文件 | 说明 |
| --- | --- |
| `g3-answers-qwen3-8b.md` | 20 条答案快照（14 OK / 5 REFUSED / 1 DEGRADED），只含问题、回答、`finish_reason`、`guard`，**不含评分** |
| `g3-rubric-sheet.csv` | 20 case × 2 rater = 40 行空白评分表 |
| `cohen-kappa.ps1` | κ 计算脚本，输出 `<csv>-kappa.csv`，按四维度与总体统计 |
| `g3-handoff/` | 标注交接：`标注说明.md`、`g3-rubric-A-作者.csv`、`g3-rubric-B-段欣懿.csv`、`cohen-kappa.ps1`；`v2-标注包/` 为正式发给 Rater-B 的 10 个文件（README、评分口径、B 份 20 行空白表、答案快照、cases、每案例事实与引用、KB 原文 3 份） |
| `collect-g3.ps1` | 快照复现脚本（`-SessionsPath` 传本机私有登录态） |
| `run-g2.ps1` | 60 条评测复现脚本（同上） |
| `kb/01-报名规则.md`、`kb/02-赛道与资格.md`、`kb/03-评审与材料.md` | 与 MySQL fixture（edition 12、赛道 42/43/93、team 7）对齐的知识库文本 |

标注流程：两位标注者各自独立填写 `fact_ok / cite_ok / refusal_ok / scope_ok`（1/0），填完运行
`pwsh -File cohen-kappa.ps1 -Csv g3-rubric-sheet.csv`，把 κ 与争议项一并贴进 PR。**两位标注者各自独立填写、禁止用 AI 生成第二份标注**：A 份由作者填，B 份由段欣懿填（`g3-handoff/g3-rubric-B-段欣懿.csv`），B 份不含 A 的任何分数。

## 3. 复现步骤

1. 起依赖：MySQL（`contest_db_eval`）+ Redis + ES 8.13.4，导入评测 fixture 并写入 `kb/` 三篇文档。
2. 起后端：设置第 1 节环境变量（`AI_ENABLED=true`、`AI_CHAT_MODEL=Qwen/Qwen3-8B`、`AI_CHAT_ENABLE_THINKING=false`、`AI_PROMPT_VERSION=v2`、`AI_CHAT_TIMEOUT=150s`），`java -jar backend/target/contest-0.0.1-SNAPSHOT.jar`。
3. 登录评测账号，生成本机 `sessions.json`（不入库）。
4. 跑 G2：`pwsh -File run-g2.ps1 -SessionsPath <本机 sessions.json> -ReportPath ./g2-report.json -LogPath ./g2-run.log`。
5. 跑 G3 快照：`pwsh -File collect-g3.ps1 -SessionsPath <本机 sessions.json> -OutPath ./g3-answers.md`。
6. 自检：`GET /api/v1/ai/health` 应返回 `knowledge_available=true`、`prompt_version=v2`；`GET /api/v1/ai/traces/{traceId}` 需 ADMIN + `ai:trace:read`。

## 4. 安全与脱敏

- 已扫描本目录全部文本文件：无 `pk-`/`ms-` 前缀 API Key、无 `eyJ` 开头 JWT、无 `Cookie:` 实值、无测试账号明文口令。
- 评测账号口令与登录态只存在于评测机 `g1g3\private\`（`sessions.json`、`tokens.json`、`secrets.ps1`），该目录不提交、不上传。
- 后端日志中 `localhost:5672` 的 `AmqpConnectException` 为未起 RabbitMQ 的预期噪音，与本功能无关。
