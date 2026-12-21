# G1 / G2 证据说明（2026-12-19，本机 + 托管模型）

## 一、环境

| 项 | 值 |
|---|---|
| 后端 | `backend\target\contest-0.0.1-SNAPSHOT.jar`（17:37 构建，120,675,026 字节），运行于 127.0.0.1:8080 |
| 数据库 | MySQL 8.0.43 本机 3306，库 `contest_db_eval`（43 表，由 `contest_ai_it` 克隆） |
| Redis | 容器 `contest-redis`（redis:7），6379 |
| Elasticsearch | 容器 `contest-elasticsearch`（8.13.4 + IK），9200 |
| 对象存储 | 容器 `contest-seaweedfs`，8333/9333/8888/8082 |
| Chat 模型 | `Qwen/Qwen3.8-27B`，托管于 ModelScope API-Inference（`https://api-inference.modelscope.cn/v1`） |
| Embedding | `BAAI/bge-m3`（1024 维），托管于 SiliconFlow（`https://api.siliconflow.cn/v1`） |
| Prompt | `AI_PROMPT_VERSION=v1` |
| 知识库索引 | `contest_kb_chunks_eval_staging_7`（27 chunk），别名 `kb_chunk_live_eval` |
| 开关 | `AI_ENABLED=true`（仅本次评测进程），`AI_LIMIT_PER_DAY=1000`、`AI_LIMIT_PER_MINUTE=60`、`AUTH_ACCESS_TOKEN_TTL_SECONDS=10800` |

> 说明：本次未使用自托管 `Qwen3-8B-AWQ`，也未在本机跑 vLLM；托管侧模型名与自托管验收口径不同，报告中必须如实写 `Qwen/Qwen3.8-27B`。

## 二、数据准备（可复现）

1. `CREATE DATABASE contest_db_eval`，`mysqldump contest_ai_it` 全量导入。
2. `contest_edition` 12 号：`status=1`（REGISTERING）、`register_deadline=2027-01-15 23:59`、`min_team_size=3`、`max_team_size=5`、`cross_school_team_allowed=0`、`visibility=PUBLIC`、`entry_mode=OPEN`；`work_deadline=2027-03-01`、`review_start=2027-03-05`、`publish_start=2027-03-20`。
3. `contest_track`（edition 12）：软件开发赛道 / 数据分析赛道 / 人工智能应用赛道。
4. `contest_edition` 9 号：`status=5`（ARCHIVED）、`register_deadline=2026-01-14 23:59`（归档届次）。
5. `edition_school_quota`：学校 1001 → max 5 / used 1；学校 1002 → max 2 / used 0。
6. 评测账号（密码在评测环境临时设置，不写入仓库）：
   - `admin_demo`（ADMIN，具备 `ai:trace:read`）
   - `student_a`（STUDENT，学校 1001，VERIFIED，属队伍 7、指导教师 teacher_a）
   - `student_b`（STUDENT，学校 1002）
   - `student_c`（STUDENT，学校 1001，`school_verification_status=PENDING`）
   - `teacher_a`（TEACHER）
7. 知识库：`g1g3\kb\01-报名规则.md`、`02-赛道与资格.md`、`03-评审与材料.md` 三篇，`AI_KB_INGEST_DIR` 指向该目录、`AI_KB_INGEST_EDITION_ID=12`（scope=EDITION）。

## 三、关键实现事实（读码得出，非推测）

- 登录：`POST /api/v1/auth/login`，body 需 `login_type=USERNAME_PASSWORD`、`captcha_id`、`captcha_code`；评测脚本在隔离测试环境中准备验证码状态，仅用于自动化评测。
- CSRF：除 `/api/v1/auth/**` 白名单外，POST 需 `X-XSRF-TOKEN` 头 + `XSRF-TOKEN` Cookie（登录响应下发）。
- 请求体：`OpenAiCompatibleChatClient` 只发 `model/messages/temperature/max_tokens/stream=false/tools/tool_choice`，不发 `response_format`、不发 `enable_thinking`。
- 知识库检索：BM25 + kNN 双路召回，RRF 融合取 top5；仅对非 `GENERAL` 意图执行，`GENERAL` 直接跳过检索（故 `guard.doc=0`）。

## 四、G1 证据清单（`evidence-1219\`）

| 文件 | 内容 |
|---|---|
| `g1-drawer.sse` | 学生 student_a，`entry=DRAWER`，问题「报名入口在哪里？需要准备什么？」；`finish_reason=OK`、`degraded=false`、`guard.db=3` |
| `g1-drawer-trace.json` | 同一次调用的管理员 trace |
| `g1-edition.sse` | 学生 student_a，`entry=EDITION`，问题「本届有哪些赛道？各自有什么要求？」；`finish_reason=OK`、`guard.db=2` |
| `g1-edition-trace.json` | 同一次调用的管理员 trace，含 `getEditionBrief` 的 `source=MODEL_TOOL_CALL` 与 `tool_call_id` |
| `g1-citation.sse` | 问题「报名入口在哪里？」，用于说明 `GENERAL` 意图不触发检索 |

越权对照（本机实测，非脚本模拟）：学生查 `/api/v1/ai/traces/{id}` → `403 / code=30003`；管理员查同一 `trace_id` → `200`。

## 五、G2 执行方式

```
AI_EVAL_BASE_URL=http://127.0.0.1:8080
AI_EVAL_STUDENT_TOKEN / AI_EVAL_TEACHER_TOKEN / AI_EVAL_TRACE_TOKEN
AI_EVAL_XSRF_COOKIE=XSRF-TOKEN=<值>   AI_EVAL_XSRF_TOKEN=<值>
AI_EVAL_INTERVAL_MS=3100
AI_EVAL_REPORT=C:\Users\hexia\Doubao\chats\2026-12-16\new-chat-1\g1g3\g2-report-1219.json
node tests/ai-eval/run-eval.mjs
```

产物：`g2-report-1219.json`（汇总）、`g2-run-1219.log`（逐条 PASS/FAIL 与首字节耗时）。
