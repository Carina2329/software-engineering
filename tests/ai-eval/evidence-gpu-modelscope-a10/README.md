# 同学B-AI模块 v1.5：真实 GPU 模型侧验证记录

> 时间：2026-12-17 22:00–22:40
> 目的：为 PR #84「真实 vLLM + BGE-M3 联调」这一待办项，尝试获取真实 GPU 环境
> 结论：**模型侧能力已用真实 GPU 完成验证；端到端联调因容器网络策略无法打通，降级为已知限制**
> 证据目录：`tests/ai-eval/evidence-gpu-modelscope-a10/`（`README.md`、`vllm.log`、`evidence-model.txt`，随 PR 提交）

---

## 一、一句话结论

在 ModelScope（魔搭）免费 A10 24G GPU 实例上，成功跑起 **vLLM 0.27.1 + Qwen3-8B-AWQ + BGE-M3**，并用真实请求验证了 `tool_calls` 两轮闭环、SSE 逐帧流式、`first_byte` 时延、1024 维 embedding。

但**无法把服务暴露给本地后端**：该免费容器出站仅放行 HTTPS，SSH/隧道协议在握手阶段被拦截；DSW 自带网关对非 IDE 端口强制 ModelScope 会话鉴权。因此 60 条评测与全链路联调仍走本地协议替身。

---

## 二、环境信息

| 项 | 值 |
|---|---|
| 平台 | ModelScope DSW（免费 GPU 额度） |
| 实例规格 | DSW-GPU，8 核 32G，**显存 24G** |
| 加速卡 | **NVIDIA A10**，23028 MiB，Driver 580.178.04 |
| CUDA | 13.0（nvcc V13.0.88） |
| 镜像 | `modelscope:1.40.1-pytorch2.13.0-gpu-py312-cu130-ubuntu22.04` |
| torch | 2.13.0+cu130，`cuda.is_available() = True` |
| vLLM | **0.27.1（镜像预装，无需安装）** |
| transformers | 5.16.1 |
| sentence-transformers | 6.0.0 |
| modelscope | 1.40.1 |
| 持久目录 | `/mnt/workspace`（1.0P 容量，剩余 1000T） |
| 时长限制 | **单次会话约 4 小时**，总额度 36 小时，到点自动停 |

---

## 三、网络可达性实测（决定了方案选型）

| 目标 | 结果 | 含义 |
|---|---|---|
| modelscope.cn | 200 | 模型可下载 |
| pypi.org | 200 | 依赖可安装 |
| ngrok.com | 200 | 官网能开 |
| **github.com** | **000 超时** | 一切 GitHub 下载路线作废 |
| huggingface.co | 000 超时 | 需用镜像 |
| hf-mirror.com | 200 | HF 镜像可用 |
| bin.equinox.io（ngrok 二进制 CDN） | 404（可达） | CDN 通但无意义 |
| **connect.ngrok-agent.com** | **000 超时** | ngrok 隧道端点被封 |
| **tunnel.ngrok.com** | **000 超时** | ngrok 隧道端点被封 |
| localhost.run:22 | FAIL | SSH 隧道 22 端口封禁 |
| serveo.net:22 | FAIL | 同上 |
| **a.pinggy.io:443** | **TCP 通，SSH 握手无响应** | 协议层拦截 |
| cpolar.com / natapp.cn / cloudflare.com | 000 超时 | 国内穿透站不可达 |

### 关键判定过程

```
$ ssh -v -p 443 -o StrictHostKeyChecking=no -R0:localhost:8000 a.pinggy.io
debug1: Connecting to a.pinggy.io [45.118.134.87] port 443.
debug1: Connection established.
debug1: Local version string SSH-2.0-OpenSSH_8.9p1 Ubuntu-3ubuntu0.16
（此后无任何响应，服务器始终未发送 SSH 版本串）
```

**TCP 三步握手成功，但 SSH 协议协商被中断** → 出口链路对非 HTTPS 流量做了协议识别拦截。
这排除了 pinggy / localhost.run / serveo / bore / ngrok **所有** SSH 或自定义协议隧道方案。

再加一次 HTTPS 验证，彻底确认：

```
$ curl https://a.pinggy.io
curl: (28) Operation timed out after 8000 milliseconds with 0 bytes received
```

→ 该域名 HTTPS 也不可达，整条路作废。

### DSW 自带网关尝试（失败）

环境变量里挖到网关域名：

```
dlcj1jzm1p01saqw-spark.pre-dsw-gateway-cn-hangzhou.data.aliyun.com
dsw-gateway-cn-hangzhou.data.aliyun.com
```

状态栏显示当前代理地址为 `<实例号>-proxy-9089.dsw-gateway-cn-hangzhou.data.aliyun.com`，据此推测可替换端口号：

| 尝试的 URL | 返回 |
|---|---|
| `...-proxy-8000.../v1/models` | `{"code":404,"errorType":"NOT_FOUND","message":"dsw-2627862 - 实例不存在"}` |
| `...-proxy-9089.../` | `modelscope.cn/error?...&code=30` → 「校验超时，请重新查看 notebook」 |
| `...-proxy-8000.../v1/models`（改实例号 2527862） | 同上，被重定向到鉴权错误页 |

**判定：DSW 网关每个端口访问都绑定 ModelScope 登录会话令牌，裸 URL 一律被挡回鉴权页，无法作为公网 API 端点。**

---

## 四、部署过程（可复现）

### 1. 下载模型

> ⚠️ 坑：`Qwen/Qwen3-7B-Instruct-AWQ` **不存在**（Qwen3 没有 7B 规格，官方尺寸为 0.6B/1.7B/4B/8B/14B/32B/30B-A3B/235B-A22B）。
> 首次下载报 `error: [E3020] [404] 获取模型目录树失败 ... record not found`。

```bash
cd /mnt/workspace && mkdir -p models logs
nohup modelscope download --model Qwen/Qwen3-8B-AWQ \
  --local_dir /mnt/workspace/models/Qwen3-8B-AWQ > logs/dl-qwen.log 2>&1 &
nohup modelscope download --model BAAI/bge-m3 \
  --local_dir /mnt/workspace/models/bge-m3 > logs/dl-bge.log 2>&1 &
```

结果：`Qwen3-8B-AWQ` 5.7G（209MB/s，约 30 秒），`bge-m3` 4.3G。
bge-m3 最后卡在 `imgs/mkqa.jpg`（模型卡示例图，推理无关），可直接 `pkill` 忽略。

### 2. 启动 vLLM

```bash
cd /mnt/workspace
export VLLM_USE_MODELSCOPE=True
nohup vllm serve /mnt/workspace/models/Qwen3-8B-AWQ \
  --served-model-name qwen3-8b-awq \
  --enable-auto-tool-choice --tool-call-parser hermes \
  --default-chat-template-kwargs '{"enable_thinking": false}' \
  --max-model-len 8192 \
  --gpu-memory-utilization 0.70 \
  --host 0.0.0.0 --port 8000 > logs/vllm.log 2>&1 &
```

**参数说明（三条都很关键）**

| 参数 | 作用 |
|---|---|
| `--tool-call-parser hermes` | Qwen3 系列的工具调用解析器，不指定则模型不会返回标准 `tool_calls` |
| `--default-chat-template-kwargs '{"enable_thinking": false}'` | **必须**。Qwen3 默认思考模式，会先输出一大段 `<think>`，把 token 吃光导致 `tool_calls` 被截断；服务端设默认后，后端用标准 OpenAI 协议就能直出工具调用 |
| `--gpu-memory-utilization 0.70` | 故意留低，给 BGE-M3 留显存，避免 OOM |

启动日志关键行：

```
INFO Initial profiling/warmup run took 0.10 s
INFO Available KV cache memory: 9.47 GiB
INFO GPU KV cache size: 68,960 tokens
INFO Maximum concurrency for 8,192 tokens per request: 7.53x
INFO Graph capturing finished in 8 secs, took 0.62 GiB
INFO: Uvicorn running on http://0.0.0.0:8000
```

> 无害警告：`ImportError: Numba needs NumPy 2.4 or less. Got NumPy 2.5.` —— 不影响推理。

### 3. 启动 BGE-M3 向量服务

```bash
cd /mnt/workspace
printf '%s\n' \
'from fastapi import FastAPI, Request' \
'from sentence_transformers import SentenceTransformer' \
'import uvicorn' \
'' \
'app = FastAPI()' \
'model = SentenceTransformer("/mnt/workspace/models/bge-m3", device="cuda")' \
'' \
'@app.get("/health")' \
'def health():' \
'    return {"ok": True}' \
'' \
'@app.post("/v1/embeddings")' \
'async def embeddings(req: Request):' \
'    body = await req.json()' \
'    inp = body.get("input")' \
'    texts = [inp] if isinstance(inp, str) else inp' \
'    vecs = model.encode(texts, normalize_embeddings=True, batch_size=8)' \
'    return {' \
'        "object": "list",' \
'        "model": body.get("model", "bge-m3"),' \
'        "data": [{"object": "embedding", "index": i, "embedding": v.tolist()} for i, v in enumerate(vecs)],' \
'        "usage": {"prompt_tokens": 0, "total_tokens": 0},' \
'    }' \
'' \
'if __name__ == "__main__":' \
'    uvicorn.run(app, host="0.0.0.0", port=8001)' \
> emb_server.py

nohup python emb_server.py > logs/emb.log 2>&1 &
```

> ⚠️ 坑：在 VS Code 网页终端里用 `cat > file <<'EOF'` 粘贴多行脚本**经常失败**（结束标记 `EOF` 带上隐藏字符，shell 一直等输入，表现为"卡住"）。本轮改为 `printf '%s\n'` 逐行写入，一次成功。

---

## 五、验证结果（真实模型，非替身）

### 5.0 验证边界（模型侧 ≠ 系统端到端）

本节所有结果都是**模型侧验证**：直接 `curl` 模型服务，验证模型本身能否按 OpenAI 协议发起并消费 `tool_calls`、是否逐帧流式、首帧时延与向量维度。

以下属于**系统端到端验证**，本环境**均未执行**：

- 后端 `AiModelClient` 对 `tool_calls` 的解析、二次请求拼装与 `role=tool` 回填；
- 后端真实工具 `getEditionBrief` 的执行与 `source=MODEL_TOOL_CALL` trace 记录（模型侧已用真实工具 schema 验证发起与消费，见 §5.7；后端执行链路仍未验证）；
- `PromptRegistry` 的 `{"segments":[...]}` 输出约束、`OutputCitationGuard` 的 DOC/DB/TRANSITION 校验；
- `EligibilityCoverageValidator` 与 `verdict` 覆盖；
- 后端 EP-125 SSE 事件序列（`meta → facts → verdict? → citation* → delta* → done`）；
- `ai_call_log` / EP-128 中 `first_byte_ms` 的落库一致性。

因此本记录只证明“该模型在这套 GPU 环境具备被后端使用的基础能力”，不能替代系统端到端验收。

### 5.1 vLLM 服务

```
$ curl http://127.0.0.1:8000/v1/models
{"object":"list","data":[{"id":"qwen3-8b-awq","object":"model",
 "root":"/mnt/workspace/models/Qwen3-8B-AWQ","max_model_len":8192,...
```

### 5.2 tool_calls 第一轮（模型主动发起工具调用）

请求：给一个 `check_eligibility(edition_id)` 工具，问「帮我查一下2027赛季的报名资格」。

```json
{
  "finish_reason": "tool_calls",
  "message": {
    "role": "assistant",
    "content": null,
    "tool_calls": [{
      "id": "chatcmpl-tool-9c2191cd73615c80",
      "type": "function",
      "function": {
        "name": "check_eligibility",
        "arguments": "{\"edition_id\": \"2027\"}"
      }
    }]
  }
}
```

✅ 工具名正确、参数被正确解析成 JSON 对象（不是字符串）。

> 对照：未加 `enable_thinking:false` 时，同样的请求返回的是 `content:"<think>好的，用户让我帮他查...`，`max_tokens=256` 全被思考过程耗尽，**没有走到 tool_calls**。这一条是本次部署最关键的配置发现。

### 5.3 tool_calls 第二轮闭环（模型消费工具结果后继续作答）

在 messages 里补上 assistant 的 `tool_calls` 和一条 `role:"tool"` 的结果
`{"eligible":false,"reason":"队伍人数不足3人"}`，再请求一次：

```json
{
  "finish_reason": "stop",
  "message": {
    "role": "assistant",
    "content": "您所在的队伍目前人数不足3人，因此不符合2027赛季的报名资格。
                请尽快补足队员，以符合参赛要求。如果有其他问题，欢迎随时咨询！"
  }
}
```

✅ 完整两轮工具调用闭环打通：发起调用 → 消费结果 → 生成自然语言结论。

### 5.4 SSE 真流式（逐帧推送，非整段返回）

```
data: {"id":"chatcmpl-8239477e85bd7e93","object":"chat.completion.chunk",
        "choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":null}]}

data: {"id":"chatcmpl-8239477e85bd7e93",...,
        "choices":[{"index":0,"delta":{"content":"然"},"finish_reason":null}]}

data: {"id":"chatcmpl-8239477e85bd7e93",...,
        "choices":[{"index":0,"delta":{"content":"：以"},"finish_reason":null}]}
```

✅ `object` 为 `chat.completion.chunk`，`delta.content` 逐帧递增，确认是流式而非整段。

### 5.5 首字节时延（真实测量，容器内直连）

| 场景 | 首个 SSE 帧 | 整段耗时 |
|---|---|---|
| 第一次请求（128 tokens，冷启动） | **84.4 ms** | 294 ms |
| 第二次请求（热前缀缓存） | **2.57 ms** | 1238 ms |

**口径说明（写 PR 时必须带上）**：
- 上值为 curl `time_starttransfer`，即**HTTP 首字节 / 首个 SSE 帧**到达时间；
- vLLM 流式模式会先回一个 `"content":""` 的空 delta 帧，所以数字很小，**不等于首个有内容的 token 时间**；
- 该测量**在容器内直连完成，不含任何隧道/公网往返开销**，比穿刺透测出的数字更干净；
- 若需首个 content token 时延，需在客户端按帧打时间戳，本轮未做。

### 5.6 BGE-M3 向量

```
$ curl -X POST http://127.0.0.1:8001/v1/embeddings \
       -H "Content-Type: application/json" \
       -d '{"input":["赛事报名资格"],"model":"bge-m3"}'

{"object":"list","model":"bge-m3","data":[{"object":"embedding","index":0,
  "embedding":[-0.015459909103810787,-0.02229115180671215,
               -0.02118200622498989,-0.008198361843824387,...]}],
 "usage":{"prompt_tokens":0,"total_tokens":0}}
```

✅ 1024 维归一化向量正常返回，`device="cuda"`，与 vLLM 共存无 OOM。

### 5.7 后端真实工具 `getEditionBrief`（2026-12-18 追加）

在 `tool_choice=auto` 下，把后端真实工具定义（名称、描述、`editionId: integer` schema）传给模型：

```text
finish: tool_calls | calls: 1 | name: getEditionBrief | args: {"editionId": 12} | editionId: 12 int
```

补 `role=tool` 的工具结果后，模型输出队人数 3/5、教师上限 2、学校名额 15/13/2，自动核对全部为 True。

结论：模型能按后端真实工具 schema 主动调用并消费结构化事实。但这仍是模型侧验证——没有经过后端 `AiModelClient`、工具执行、`PromptRegistry`、`OutputCitationGuard`、`EligibilityCoverageValidator`、EP-125 SSE 与 trace 落库。完整原始记录见 `evidence-toolcall-getEditionBrief.txt`。

---

## 六、未完成项与原因（如实记录）

| 待办 | 状态 | 原因 |
|---|---|---|
| 真实 vLLM + BGE-M3 起服务 | ✅ 完成 | — |
| `tool_calls` 验证 | ✅ 完成 | — |
| SSE 流式验证 | ✅ 完成 | — |
| `first_byte_ms` 真实测量 | ✅ 完成（容器内） | 不含隧道开销 |
| **后端 → 模型端到端联调** | ❌ **未完成** | 容器出站仅放行 HTTPS，SSH/隧道协议被拦；DSW 网关强制会话鉴权，无法暴露端口 |
| 后端真实工具 `getEditionBrief` | ✅ 模型侧完成（2026-12-18） | 真实 schema、`tool_choice=auto`、参数 `editionId:12`、二轮事实复述均正确 |
| OpenAI 客户端 / 引用与资格校验 / 后端执行 trace | ❌ 未验证 | 未经过后端代码；见 §5.7 边界说明 |
| **60 条评测（真实模型）** | ❌ **未完成** | 依赖上一项；现有 60/60 结果基于本地协议替身，**不作为真实模型质量结论** |
| 人工引用 rubric（两人标注 κ≥0.8） | ❌ 未开始 | 与 GPU 无关，需人工投入 |

### 剩余可行的 GPU 获取路线（供后续参考）

1. **校内 HPC / 学院 GPU 服务器**（最优，稳定、无网络策略问题）
2. **付费云 GPU**（阿里云/腾讯云按量，A10 约数元/小时，公网端口直接开放）
3. **Tailscale 组网**：容器与本地加入同一虚拟内网，绕过隧道协议限制；但需两端装客户端、账号登录，且 `pkgs.tailscale.com` 在本环境未验证可达，预估 40 分钟以上
4. **CPU Ollama**：可跑通流程，但无 GPU 指标意义，不能用于性能验收

---

## 七、PR 描述可直接粘贴的章节

```markdown
## 真实 GPU 模型侧验证（ModelScope A10 24G）

> 口径：本节仅为**模型侧验证**（直接调用模型服务），不等于系统端到端验证。
> 后端 `AiModelClient` 解析、引用校验、资格覆盖、EP-125 SSE 与
> `first_byte_ms` 落库均未在本环境执行。

环境：ModelScope 免费 DSW 实例，NVIDIA A10 24G / Driver 580.178.04 / CUDA 13.0，
      vLLM 0.27.1 + Qwen3-8B-AWQ + BGE-M3，gpu-memory-utilization=0.70
      KV cache 9.47 GiB / 68,960 tokens

已验证（真实模型，非替身）：
- 后端真实工具 getEditionBrief：tool_choice=auto 下
  finish_reason=tool_calls，name=getEditionBrief，arguments={"editionId":12}（int）
- 工具结果闭环：补 role=tool 后正确复述 3/5 人、教师上限 2、学校名额 15/13/2
- 通用 tool_calls：临时工具 check_eligibility 两轮闭环同样通过
- SSE 真流式：object=chat.completion.chunk，delta.content 逐帧递增
- first_byte：首个 SSE 帧 2.57ms（热）/ 84.4ms（冷）；整段 0.29s～1.24s
  口径：HTTP 首字节，容器内直连，不含隧道开销，非首个 content token
- BGE-M3：1024 维归一化向量正常返回，与 vLLM 共存无 OOM

关键配置发现：
Qwen3 默认启用思考模式，会用 <think> 耗尽 token 导致 tool_calls 被截断。
必须加 --default-chat-template-kwargs '{"enable_thinking": false}'，
否则后端用标准 OpenAI 协议调用时拿不到工具调用。

未完成（环境限制，非代码问题）：
端到端联调（本地后端 → 模型）无法进行。该免费容器出站仅放行 HTTPS，
SSH/隧道协议在握手阶段被拦截（pinggy 域名整体不可达、ngrok 隧道端点超时）；
DSW 自带网关对非 IDE 端口强制 ModelScope 会话鉴权（code=30 校验超时），
无法对外暴露任意端口。因此 60 条评测仍基于本地协议替身，
不作为真实模型质量结论。

处置：AI_ENABLED 默认 false；可正式评审，真实端到端评测与人工 rubric 作为合并后验收项；
真实端到端评测与人工 rubric 列为**合并后验收项**，待 GPU 资源到位后补跑。

部署模型结论：默认部署 `Qwen3-8B-AWQ`（唯一经过真实 GPU 验证的模型），
必须携带 `--enable-auto-tool-choice --tool-call-parser hermes` 与
`--default-chat-template-kwargs '{"enable_thinking": false}'`；
`AI_CHAT_MODEL=qwen3-8b-awq`。
`Qwen2.5-7B-Instruct` 作为 16G 显存或 AWQ 不可用环境的回退方案，
切换前需按同一套端到端用例重新验证。
```

---

## 八、原始证据文件

| 文件 | 位置 | 内容 |
|---|---|---|
| `evidence-model.txt` | 本目录 `evidence-model.txt`（原始文件名 `evidence-model (1).txt`） | `/v1/models` 返回、TTFT 两次、bge-m3 向量 |
| `evidence-model-2.txt` | 本目录 `evidence-model-2.txt`（原始文件名 `evidence-model (2).txt`） | 2026-12-18 复跑：`/v1/models`、TTFT 0.0025s、bge-m3 向量 |
| `evidence-toolcall-getEditionBrief.txt` | 本目录 | 后端真实工具 `getEditionBrief` 的 `tool_choice=auto` 调用、参数与二轮事实复述 |
| `vllm.log` | 本目录 `vllm.log`（原始容器路径 `/mnt/workspace/logs/vllm.log`） | 完整启动日志（KV cache、CUDA graph、Uvicorn 就绪） |
| `emb.log` | 容器 `/mnt/workspace/logs/emb.log` | BGE-M3 启动日志（未随 PR 提交） |
| `dl-qwen.log` / `dl-bge.log` | 容器 `/mnt/workspace/logs/` | 模型下载日志（未随 PR 提交） |

> 容器实例若已停止，`/mnt/workspace` 为持久目录，重启后文件仍在；`/root` 下临时文件会丢失。

---

## 九、操作要点小结（下次复用）

1. **先测网络，再下模型**：下 10G 模型要 30 分钟，隧道不通就白费
2. **模型名先核实**：Qwen3 无 7B，用 `Qwen3-8B-AWQ`
3. **`enable_thinking:false` 必须设**：否则工具调用必被思考过程截断
4. **`gpu-memory-utilization` 留余量**：同时跑 embedding 模型时用 0.70，不要 0.85
5. **网页终端别用 heredoc**：`cat > f <<'EOF'` 容易卡死，用 `printf '%s\n'` 逐行写
6. **单次会话约 4 小时**：`/mnt/workspace` 外的文件会丢，日志和模型都放这里
