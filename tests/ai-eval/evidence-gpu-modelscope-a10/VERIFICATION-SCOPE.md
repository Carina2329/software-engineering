# 验证范围分层与部署模型选型说明

> 本文用于回应 PR #84 第 2 点评审意见：
> 「GPU 侧目前测的是 Qwen3-8B-AWQ 和自定义 check_eligibility，还没验证后端实际的 getEditionBrief、OpenAI 客户端和引用校验全链路。请把"模型侧验证"和"系统端到端验证"继续分开写清楚，并最终确定部署模型是 Qwen2.5-7B 还是 Qwen3-8B-AWQ。」
>
> 同目录 `README.md` 为完整的部署与验证过程记录，`vllm.log` / `evidence-model.txt` 为原始证据。

---

## 一、部署模型选型：**Qwen3-8B-AWQ**

**最终决定：项目 AI 模块的 LLM 部署模型定为 `Qwen/Qwen3-8B-AWQ`，Embedding 模型定为 `BAAI/bge-m3`。**

### 1.1 与 Qwen2.5-7B-Instruct-AWQ 的对比

| 维度 | Qwen3-8B-AWQ（选定） | Qwen2.5-7B-Instruct-AWQ | 说明 |
|---|---|---|---|
| 是否已在本项目 GPU 环境实测 | ✅ 已实测，有完整日志与截图 | ❌ 未实测 | 关键因素 |
| tool_calls 实测结果 | ✅ `finish_reason=tool_calls`，参数正确解析，两轮闭环 | 未测 | 工具调用是本模块核心能力 |
| 显存占用（AWQ 权重） | 5.71 GiB，A10 24G 充裕 | 约 5.5 GiB，相近 | 无差异 |
| vLLM 支持 | 0.27.1 原生支持，`--tool-call-parser hermes` | 同样支持 | 无差异 |
| 已知坑 | **必须** `--default-chat-template-kwargs '{"enable_thinking": false}'`，否则 `<think>` 耗尽 token 导致拿不到 tool_calls | 默认非思考模型，无此坑 | 已在 `vllm.log` 固化配置 |
| 模型代际 | 更新（Qwen3） | 上一代（Qwen2.5） | 次要 |

### 1.2 选型理由

1. **已在真实 GPU 上实测通过**，包含本模块最关键的 `tool_calls` 与 SSE 流式，证据可复核；
2. 换 Qwen2.5-7B 意味着**重新下载模型 + 重新跑一轮验证**，在当前无稳定 GPU 端口环境的条件下没有收益；
3. 唯一代价（思考模式）已通过启动参数固化，写进 `vllm.log` 与本文档，属于可复现的已知配置项，不是风险。

### 1.3 生效范围（需同步一致的 5 处）

| 位置 | 应填写的值 |
|---|---|
| 本文档 §1 | `Qwen/Qwen3-8B-AWQ` |
| 同目录 `README.md` | `Qwen3-8B-AWQ`（已一致） |
| PR #84 描述 | `Qwen3-8B-AWQ` + `bge-m3` |
| `docs/business/business-core/CHANGELOG.md` | AI 模块条目写明模型名 |
| 部署配置（`AI_CHAT_MODEL`） | 服务名 `qwen3-8b-awq`（vLLM `--served-model-name`） |

> 若团队最终决定改用 Qwen2.5-7B-Instruct-AWQ，需要改动的只有上表 5 处的模型名，**以及重新跑一次 GPU 侧验证替换证据**；代码逻辑与接口协议不受影响。

---

## 二、两层验证的严格边界

本模块的"真实模型验证"必须拆成两层，**两层不可互相替代**。

### 2.1 第一层：模型侧验证（✅ 已完成）

**验证对象**：vLLM 推理服务本身，**直接 HTTP 调用 `POST /v1/chat/completions` 与 `POST /v1/embeddings`，不经过项目后端任何代码。**

| 验证项 | 方法 | 结果 | 证据 |
|---|---|---|---|
| 模型加载与量化 | 启动日志 | ✅ Qwen3-8B-AWQ、`quantization=auto_awq`、Marlin kernel | `vllm.log` L10/L19 |
| 工具调用开关 | 启动参数 | ✅ `"auto" tool choice has been enabled` | `vllm.log` L68 |
| `tool_calls` 生成 | 传入**自定义模拟工具** `check_eligibility` | ✅ `finish_reason=tool_calls`，`arguments={"edition_id":"2027"}` | 终端截图 / `README.md` §5.2 |
| **后端真实工具** `getEditionBrief` | `tool_choice=auto`，使用后端工具名与 `editionId: integer` schema | ✅ `finish_reason=tool_calls`，`arguments={"editionId":12}`（int）；补 `role=tool` 后正确复述 3/5、2、15/13/2 | `evidence-toolcall-getEditionBrief.txt` |
| 工具结果闭环 | 补 `role:"tool"` 消息二次请求 | ✅ `finish_reason=stop`，输出"不符合 2027 赛季报名资格" | 终端截图 / `README.md` §5.3 |
| SSE 流式 | `stream=true` | ✅ `object=chat.completion.chunk`，`delta.content` 逐帧递增 | 终端截图 / `README.md` §5.4 |
| 首字节时延 | `curl -w time_starttransfer` | ✅ 2.57ms（热）/ 84.4ms（冷），容器内直连 | `evidence-model.txt` |
| Embedding | `POST /v1/embeddings` | ✅ 1024 维归一化向量，与 vLLM 共存无 OOM | `evidence-model.txt` |
| 服务可达 | `GET /v1/models` | ✅ `{"id":"qwen3-8b-awq"}` | `evidence-model.txt` |

**这一层明确没有覆盖的内容（重要）**：

- ❌ 未使用项目内的 **OpenAI 客户端封装**（`AiProperties` 配置的 base-url 调用链、超时/重试/异常映射逻辑）
- ⚠️ 已用后端真实工具 **`getEditionBrief`** 的 schema 验证模型侧发起与消费（2026-12-18），但**未经过后端执行**，也没有 `source=MODEL_TOOL_CALL` / `tool_call_id` trace
- ❌ 未触发 **知识库 chunk 召回 + 引用校验**（ES 检索 → `facts.items` → `citation` 一致性校验）
- ❌ 未生成 **verdict**（资格结论由后端 `checkCanRegister` 判定，模型只做解释）
- ❌ 未落 **trace**（`trace_id`、`tool_call_id`、`degrade_reason` 等持久化字段）
- ❌ 未做**降级路径**验证（模型不可用时的 `DEGRADED` 分支）
- ❌ 未跑 **60 条评测集**的真实模型版本

### 2.2 第二层：系统端到端验证（⏳ 未完成，列为合并后验收项）

**验证对象**：`Vue 前端 → Spring Boot 后端 → OpenAI 客户端 → vLLM → ES/MySQL → SSE 回传`的完整链路。

| 待验证项 | 具体内容 | 现状 |
|---|---|---|
| OpenAI 客户端适配 | 项目内客户端对 vLLM 的兼容性（字段、流式解析、异常码映射） | 未验证 |
| `getEditionBrief` 真实调用 | 后端注册的真实工具被模型通过 Function Calling 触发，后端执行并记录 `source=MODEL_TOOL_CALL` + `tool_call_id` | 工具 schema 已模型侧验证；后端执行与 trace 未验证 |
| 知识库引用全链路 | ES 混合检索 → chunk 召回 → `facts.items` 下发 → `citation` 校验不误删合格结论 | 未验证 |
| verdict 生成 | 资格结论来自数据库事实，模型仅解释，结论不被引用校验删除 | 未验证 |
| trace 完整性 | `trace_id` / `tool_call_id` / `first_byte_ms` / `degrade_reason` 落库可查 | 未验证 |
| 降级路径 | 模型不可用时返回 `DEGRADED` + `degrade_reason=MODEL_UNAVAILABLE` | 未验证 |
| 60 条评测（真实模型） | `tests/ai-eval/cases.jsonl` 全量跑，统计 `first_byte_ms_p95` 与分类通过率 | 未跑 |
| 人工引用 rubric | 两人独立标注，Cohen's κ ≥ 0.8 | 未开始 |

**阻塞原因（环境限制，非代码缺陷）**：

ModelScope 免费 DSW 实例的出站网络策略导致模型服务无法暴露给本地后端：

| 尝试方案 | 结果 |
|---|---|
| ngrok | `connect.ngrok-agent.com` / `tunnel.ngrok.com` 均超时 |
| pinggy（SSH over 443） | TCP 握手成功，但服务端始终不发送 SSH 版本串，协议被拦；域名 HTTPS 亦不可达 |
| localhost.run / serveo.net | 22 端口封禁 |
| cpolar / natapp / cloudflare | 域名整体不可达 |
| DSW 自带网关 | 非 IDE 端口强制 ModelScope 会话鉴权（`code=30` 校验超时），裸 URL 无法作为 API 端点 |

### 2.3 补跑前提条件（拿到可用 GPU 环境后按此执行）

1. GPU 机器开放 8000/8001 端口（校内 HPC、付费云主机、或本机独显）；
2. 按 `README.md` §4 启动 vLLM 与 BGE-M3（模型权重可复用 `/mnt/workspace` 下的缓存）；
3. 后端配置 `AI_ENABLED=true`，`AI_CHAT_BASE_URL` / `AI_EMBED_BASE_URL` 指向该机器；
4. `GET /api/v1/ai/health` 确认模型与知识库可用；
5. 跑 `node tests/ai-eval/run-eval.mjs` 全量 60 条，记录 `first_byte_ms_p95` 与分类明细；
6. 停掉模型服务，验证 `DEGRADED` 降级分支；
7. 组织两人做引用 rubric 标注，计算 κ。

---

## 三、本地替身评测的定性

`tests/ai-eval/evidence-local-stub/` 下的 60/60 结果：

- ✅ 可以证明：后端接口契约、参数校验、意图路由、异常分支、SSE 事件结构正确；
- ❌ **不能**证明：真实模型的回答质量、引用准确性、真实延迟指标；
- 结论：**仅作为业务逻辑自测，不作为真实模型质量结论，PR 中不得引用 60/60 作为模型效果证据。**

---

## 四、证据清单

| 文件 | 内容 | 证据强度 |
|---|---|---|
| `vllm.log` | 完整启动日志，含全部启动参数与 KV cache 指标 | 强（可 diff 复核） |
| `evidence-model.txt` / `evidence-model-2.txt` | `/v1/models`、两次 TTFT、bge-m3 向量（截断） | 中（文本残缺） |
| `evidence-toolcall-getEditionBrief.txt` | 后端真实工具 schema、`tool_choice=auto`、参数与二轮事实核对 | 强（命令与输出原文） |
| `README.md` §5 | tool_calls / SSE 的返回内容记录 | 中（原文为终端截图） |

> **已知短板**：`tool_calls` 与 SSE 目前只有终端截图，没有落成 JSON 文件。
> 补强方式：重启实例后执行一轮采集，把响应体保存为 `evidence-toolcall-1.json` / `evidence-toolcall-2.json` / `evidence-sse.txt`。此项为**加分项，非转评审的阻塞条件**。

---

## 五、PR 描述可直接粘贴的章节

```markdown
### GPU 验证分层说明（回应评审第 2 点）

**1. 部署模型最终选型**

- LLM：`Qwen/Qwen3-8B-AWQ`（vLLM 服务名 `qwen3-8b-awq`）
- Embedding：`BAAI/bge-m3`（1024 维）
- 选型依据：已在该 GPU 环境完成实测（含 tool_calls 与 SSE），换用 Qwen2.5-7B
  需重新下载并重跑验证，当前无稳定 GPU 端口环境下无收益。
- 已知配置约束：Qwen3 默认思考模式会耗尽 token 导致 tool_calls 被截断，
  必须使用 `--default-chat-template-kwargs '{"enable_thinking": false}'`，
  该参数已固化在启动命令与 vllm.log 中。

**2. ✅ 第一层：模型侧验证（已完成）**

验证对象为 vLLM 推理服务本身，直接 HTTP 调用，**不经过项目后端代码**。

- 环境：ModelScope A10 24G / Driver 580.178.04 / CUDA 13.0 / vLLM 0.27.1
- 已通过：模型加载与 AWQ 量化、auto tool choice 开启、
  tool_calls 生成（模拟工具 check_eligibility，参数正确解析）、
  工具结果两轮闭环、SSE 逐帧流式、首字节时延（2.57ms 热 / 84.4ms 冷，容器内直连）、
  BGE-M3 1024 维向量、/v1/models 可达
- 追加（2026-12-18）：后端真实工具 `getEditionBrief` 的 `tool_choice=auto` 调用通过，
  `arguments={"editionId":12}`（int），补 `role=tool` 后正确复述 3/5、2、15/13/2
- KV cache 实测：9.47 GiB / 68,960 tokens（与 vllm.log 一致）
- 证据：`tests/ai-eval/evidence-gpu-modelscope-a10/`（README.md / VERIFICATION-SCOPE.md /
  vllm.log / evidence-model*.txt / evidence-toolcall-getEditionBrief.txt）

**本层未覆盖（明确声明）**：未使用项目内 OpenAI 客户端封装，未经过后端执行 `getEditionBrief`
（模型侧已按真实 schema 验证发起与消费），未触发知识库 chunk 召回与引用校验，未生成 verdict，
未落 trace，未做降级路径验证，未跑 60 条评测。

**3. ⏳ 第二层：系统端到端验证（未完成，列为合并后验收项）**

目标链路：前端 → Spring Boot → OpenAI 客户端 → vLLM → ES/MySQL → SSE 回传。

待验证：OpenAI 客户端适配、getEditionBrief 真实 Function Calling 调用
（source=MODEL_TOOL_CALL + tool_call_id）、知识库 chunk 召回与 citation 校验、
verdict 不被引用校验误删、trace 全字段落库、DEGRADED 降级分支、
60 条评测真实模型跑、人工引用 rubric（κ≥0.8）。

阻塞原因：ModelScope 免费 DSW 出站仅放行 HTTPS，SSH/隧道协议在握手阶段被拦截
（ngrok 端点超时、pinggy 协议被拦、localhost.run/serveo 22 端口封禁、
cpolar/natapp/cloudflare 不可达）；DSW 自带网关对非 IDE 端口强制会话鉴权（code=30），
无法对外暴露 8000/8001。属环境限制，非代码缺陷。

补跑前提：具备可开放端口的 GPU 环境（校内 HPC / 付费云 A10 / 本机独显），
按 README.md §4 起服务后，仅需切换 AI_CHAT_BASE_URL 与 AI_EMBED_BASE_URL。

**4. 替身评测定性**

`tests/ai-eval/evidence-local-stub/` 的 60/60 仅用于后端接口契约、
意图路由、异常分支自测，**不作为真实模型质量结论**，不在本 PR 中作为模型效果证据引用。
```

---

## 六、结论

| 评审要求 | 本文件如何回应 |
|---|---|
| 把"模型侧验证"和"系统端到端验证"分开写清楚 | §2.1 / §2.2 分表列出，并明确第一层"未覆盖"的 7 项 |
| 最终确定部署模型 | §1 明确为 `Qwen3-8B-AWQ`，含对比表、选型理由、需同步的 5 处 |
| 端到端待验收保留，不冒充真实质量结论 | §2.2 列为合并后验收项，§3 明确替身评测定性 |
