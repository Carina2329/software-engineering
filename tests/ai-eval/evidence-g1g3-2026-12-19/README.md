# G1～G3 证据包（2026-12-19 晚，PR #84）

> 本目录只放**可公开复核**的证据：SSE 原文、trace JSON、评测报告与日志、G3 答案快照与空白 rubric、复现脚本。
> **不含**任何 API Key、Authorization、Cookie、access token、测试账号密码；`sessions.json` 等私有文件在评测机本地，不入库。
> 本目录由 AI 整理，AI 未执行任何 git 操作；提交、推送由作者完成。

## 0. 结论摘要

| 项 | 结论 |
| --- | --- |
| G1 | 本机后端接**托管** `Qwen/Qwen3-8B` 的真实链路已跑通（2 段 SSE + trace + 越权对照）；**不是**自托管 `Qwen3-8B-AWQ` 最终验收 |
| G2 | 修复前 56/60 → 57/60 → 59/60 → **最终 60/60**（C02 由「DB 段名词守卫 + 问题前提守卫」关闭）；四轮报告与日志全部保留，失败轮次不删不改 |
| G3 | 基于修复后代码（`AI_PROMPT_VERSION=v3`）的 20 条快照（15 OK / 4 REFUSED / 1 DEGRADED），A（何筱萍）与 B（组长）各自独立标注：首轮 **κ=0.72**（N=40），补 `06` v2 判定基准后复核 2 条 `scope_ok` 分歧并补填 2 格，终轮 **κ=1.00**（N=41）；两轮并存披露，旧 v2 快照作废 |
| 测试 | 后端全量 `mvn -B test`：**1097 run / 0 fail / 0 error / 111 skipped**（`BUILD SUCCESS`） |

完整叙述、失败归因与降级路径见同目录 `G1-G3证据汇总-2026-12-19.md`（本目录即证据唯一存放位置，随代码一起提交）。

## 1. 运行环境（评测机）

| 项 | 值 |
| --- | --- |
| 后端 | 本机 Spring Boot，`http://127.0.0.1:8080`，jar `contest-0.0.1-SNAPSHOT.jar` |
| 依赖 | MySQL 8.0.43（`contest_db_eval`）、Redis、Elasticsearch 8.13.4 |
| 对话模型 | `Qwen/Qwen3-8B`（SiliconFlow 托管），`enable_thinking=false`，`AI_PROMPT_VERSION=v3`（G1/G2 终轮与 G3 v3 快照），`AI_CHAT_TIMEOUT=150s` |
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
| `evidence-1219/g1-edition-citation-v3.sse` | **v3 补采（当前口径）**：届次入口问「报名表需要学校盖章吗？」，`citation` 2 条（`01-报名规则` 5#1#5、5#1#10），正文无 ISO 时间 |
| `evidence-1219/g1-edition-citation-v3-trace.json` | 对应 trace：`prompt_version=v3`、`intent=GENERAL`、`getEditionBrief=MODEL_TOOL_CALL`、`getMyContext=BACKEND_FORCED`、`guard.doc=2`、`status=OK` |
| `evidence-1219/g1-drawer.sse`、`g1-edition.sse`、`g1-citation.sse`、`g1-*-trace.json` | 早期 `Qwen/Qwen3.8-27B`（ModelScope）时期同类证据，保留备查 |
| `evidence-1219/README.md` | 早期 G1 证据说明（模型名以当时为准） |

可验证点：① 模型首轮 `tool_calls` → 后端回填 `role=tool` → 二次请求 → `segments` 过守卫；② trace 中 `getEditionBrief` 为 `MODEL_TOOL_CALL` 且带 `tool_call_id`；③ 同一 `trace_id` 学生查 EP-128 返回 403 + `30003`，管理员 200。

**说明**：`g1-drawer-qwen3-8b.sse`、`g1-edition-qwen3-8b.sse` 两条采于时间格式修复前的 `v2`，正文里仍是 ISO 时间，且只有 DB 事实、无 citation/verdict；它们只用于证明工具调用与权限链路。**时间可读化与引用事件的当前证据是 `g1-edition-citation-v3.sse`（v3，2 条 citation、正文无 ISO）以及 G2 v3 报告 / G3 v3 快照**，答辩以这三处为准。（SSE `facts` 事件里的 `as_of` 为数据溯源机器时间戳，不是回答文本。）

**边界**：这不是校内自托管 `Qwen3-8B-AWQ` 的最终验收；自托管只在模型侧跑通（vLLM 0.27.1 + A10），未接入后端链路。

### G2：60 条真实模型评测

| 文件 | 结果 |
| --- | --- |
| `g2-report-baseline-1219.json` / `g2-run-baseline-1219.log` | **修复前 56/60**，失败 E14 / X06 / X07 / C02，p95 84897ms，avg 27908ms |
| `g2-report-run2-1219.json` / `g2-run2-1219.log` | 中间态 **57/60**，失败 E11 / A02 / C02（切到 8B 模型后暴露的新抖动） |
| `g2-report-final-1219.json` / `g2-run-final-1219.log` | 中间态 **59/60**，p95 7420ms，avg 3381ms，唯一失败 C02（名词守卫已加，但模型改答"材料包括项目报告/演示视频/源代码归档"，事实全对、用例期望拒答） |
| `g2-report-rerun-v3-1219.json` / `g2-run-rerun-v3-1219.log` | v3 首轮 **59/60** 的重跑记录（保留，用于对比守卫前移前后的差异） |
| `g2-report-final-v3-1219.json` / `g2-run-final-v3-1219.log` | **v3 终轮 60/60**，`PASS C02 finish=REFUSED first_byte_ms=411`，p95 6.46s / avg 3.41s |
| `g2-e14-rerun-1219.json` / `.log` | 超长延迟用例 E14 的单条重跑记录 |

分类通过数（v3 终轮）：rule_fact 21/21、eligibility 15/15、refusal 8/8、auth_scope 6/6、teacher 4/4、archived 3/3、citation_adversarial 3/3。

**C02 关闭方式（如实记录）**：第一层 `DomainNounRule` 让「论文」这类无据名词无法挂在 `kind=DB` 段；但模型随后改成只陈述真实材料清单，事实全对却仍不拒答（用例期望 REFUSED）。第二层把守卫前移到**问题前提**：问题含交付物名词且 facts / KB chunk 中均无对应依据时，`AiAssistantOrchestrator` 直接返回 `finish=REFUSED`、`degrade_reason=PREMISE_UNSUPPORTED`，不再调用模型（有单测断言模型未被调用）。两层合起来才是 C02 通过的原因，未扩大到通用语义蕴含校验。

**抖动记录**：E11「报名截止后还能补报吗」在 G2 终轮通过，G3 v3 快照同题仍 `DEGRADED`——模型给出与 verdict 冲突的正向结论被整段剔除后只剩兜底句（见 `g3-answers-qwen3-8b-v3.md`）。

### G3：人工引用 rubric（双人标注已完成，κ 0.72 → 1.00）

| 文件 | 说明 |
| --- | --- |
| `g3-answers-qwen3-8b-v3.md` | **v3 快照（当前有效）**：20 条答案（15 OK / 4 REFUSED / 1 DEGRADED），含 R01 可读时间「2027年1月15日 23:59」与 C02 的 `PREMISE_UNSUPPORTED` 拒答；只含问题、回答、`finish_reason`、`guard`，**不含评分** |
| `g3-answers-qwen3-8b.md` | v2 快照（历史，已作废，仅留档对比） |
| `g3-rubric-merged-v3-2026-12-20.csv` | 首轮 40 行（A=何筱萍、B=组长），未改一格 |
| `g3-rubric-merged-v3-round2.csv` | 第 2 轮覆盖 5 格后的 40 行（终轮计算输入） |
| `g3-kappa-v3-2026-12-20.csv` / `g3-kappa-v3-round2.csv` | 首轮 / 终轮 κ 输出（四维度 + ALL） |
| `cohen-kappa.ps1` | κ 计算脚本，输出 `<csv>-kappa.csv`，按四维度与总体统计 |
| `merge-round2-kappa.ps1` | 把第 2 轮补填表的 5 格覆盖回合并表并重算 κ（逐格打印原值→新值） |
| `G3-κ与标注一致性报告-2026-12-20.md` | 两轮完整记录：分歧原文、口径偏差、场景测算、5 格改动、终轮结果 |
| `g3-handoff/` | 交接材料：`标注说明.md`、`06-补充口径-scope_ok判定基准-v2.md`、`第2轮补填-Rater-A/B.csv`、已填 A/B 两份表、`v3-标注包/`（10 个文件）、`v2-标注包/`（旧包，作废留档） |
| `collect-g3.ps1` | 快照复现脚本（`-SessionsPath` 传本机私有登录态） |
| `run-g2.ps1` | 60 条评测复现脚本（同上） |
| `kb/01-报名规则.md`、`kb/02-赛道与资格.md`、`kb/03-评审与材料.md` | 与 MySQL fixture（edition 12、赛道 42/43/93、team 7）对齐的知识库文本 |

标注流程：A（何筱萍，PR 作者）与 B（组长）在 v3 快照上各自独立填写 `fact_ok / cite_ok / refusal_ok / scope_ok`（1/0），互不可见、不用 AI 代填、同一人不填两份。首轮合并计算 **κ=0.72**（N=40），2 条分歧均在 `scope_ok`（E01、A01）；补 `06` v2 判定基准后 B 复核 E01、两人独立重判 A01，并补齐 A 的 C01/H01 两格，重算 **κ=1.00**（N=41，Po=1.00，Pe=0.79）。两轮结果、5 格改动与"终轮一致性在统一基准后达成"的说明见 `G3-κ与标注一致性报告-2026-12-20.md`，首轮不覆盖。

## 3. 复现步骤

1. 起依赖：MySQL（`contest_db_eval`）+ Redis + ES 8.13.4，导入评测 fixture 并写入 `kb/` 三篇文档。
2. 起后端：设置第 1 节环境变量（`AI_ENABLED=true`、`AI_CHAT_MODEL=Qwen/Qwen3-8B`、`AI_CHAT_ENABLE_THINKING=false`、`AI_PROMPT_VERSION=v3`、`AI_CHAT_TIMEOUT=150s`），`java -jar backend/target/contest-0.0.1-SNAPSHOT.jar`。
3. 登录评测账号，生成本机 `sessions.json`（不入库）。
4. 跑 G2：`pwsh -File run-g2.ps1 -SessionsPath <本机 sessions.json> -ReportPath ./g2-report.json -LogPath ./g2-run.log`。
5. 跑 G3 快照：`pwsh -File collect-g3.ps1 -SessionsPath <本机 sessions.json> -OutPath ./g3-answers.md`。
6. 自检：`GET /api/v1/ai/health` 应返回 `knowledge_available=true`、`prompt_version=v3`；`GET /api/v1/ai/traces/{traceId}` 需 ADMIN + `ai:trace:read`。

## 4. 安全与脱敏

- 已扫描本目录全部文本文件：无 `pk-`/`ms-` 前缀 API Key、无 `eyJ` 开头 JWT、无 `Cookie:` 实值、无测试账号明文口令。
- 评测账号口令与登录态只存在于评测机 `g1g3\private\`（`sessions.json`、`tokens.json`、`secrets.ps1`），该目录不提交、不上传。
- 后端日志中 `localhost:5672` 的 `AmqpConnectException` 为未起 RabbitMQ 的预期噪音，与本功能无关。

## 5. 2026-12-19 复审后整改（本轮已完成 + 已复跑）

复审指出两项残留：模型正文仍输出 `2027-01-15T23:59+08:00`；`*.log` 被 `.gitignore` 排除导致报告在库、日志不在库。另要求 C02 必须修复并整轮重跑。本轮落地如下：

1. **时间格式**：新增 `ai/support/UserTimeText.java`。`GetEditionBriefTool` 输出 facts 时把赛程时间转成「2027年1月15日 23:59」并附带 `time_note`（北京时间说明）；`OutputCitationGuard` 在输出前对所有 segment 文本做同一格式归一，模型即使照抄 ISO 也会被改写，数字不变、不新增事实。
2. **C02 第一层（DB 段名词守卫）**：新增 `ai/support/DomainNounRule.java`，`OutputCitationGuard` 对 `kind=DB` 段校验交付物名词——正文出现论文、专利、作品集、演示视频、源代码、报告等名词，但被引用的事实值里没有该名词，该段即判无据。命中阈值仍是原逻辑（事实段剔除过半即拒答）。
3. **C02 第二层（问题前提守卫）**：`AiAssistantOrchestrator` 在调模型前判断问题是否含交付物名词；facts 与 KB chunk 均无对应依据时直接 `finish=REFUSED`、`degrade_reason=PREMISE_UNSUPPORTED`，模型不被调用（`AiAssistantOrchestratorTest` 有断言）。语义守卫范围到此为止，未做通用蕴含校验。
4. **日志入库**：`.gitignore` 增加 `!tests/ai-eval/evidence-g1g3-2026-12-19/*.log`，G2 四轮日志与 E14 单条重跑日志随证据提交（`git check-ignore` 已确认不再被忽略）；已按第 4 节口径复扫，无密钥、无 Bearer、无 Cookie 实值。

**复跑结果**：

- 后端全量测试 **1097 run / 0 fail / 0 error / 111 skipped，BUILD SUCCESS**（含本轮新增 13 个用例：`UserTimeTextTest` 6、`DomainNounRuleTest` 4、guard 2、brief 1、orchestrator 前提 1）。
- G2 **60/60**（`g2-report-final-v3-1219.json`），C02 以 `REFUSED` 通过，首字节 411ms。
- G3 按 v3 重新采集 20 条（`g3-answers-qwen3-8b-v3.md`）：R01 已是「2027年1月15日 23:59」，C02 为 `PREMISE_UNSUPPORTED` 拒答，E11 仍 `DEGRADED`（如实保留）。
- 旧 59/60 报告与 v2 快照保留为历史，不改写、不删除；两位标注者的 A/B 两份评分需在 **v3 快照**上重填，κ 以新表计算。

**边界（答辩口径）**：G1/G2/G3 全部基于 SiliconFlow 托管 `Qwen/Qwen3-8B` + `BAAI/bge-m3`，属答辩前临时验证；校内自托管 `Qwen3-8B-AWQ` + vLLM 启动参数与 GPU 部署仍是合并后正式开启 `AI_ENABLED=true` 前的验收项。
