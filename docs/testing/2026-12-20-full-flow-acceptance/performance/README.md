# JMeter 认证高并发与 Nginx 限流测试

当前状态：**已完成**（2026-12-20 22:16:22，Asia/Shanghai）。

> 范围说明：本次运行共 686 samples、约 1.5 秒，只覆盖认证限流、静态页面和未登录/不存在路径探测，**不是有效登录态业务接口的持续负载压测**。如需该场景，应另行补充测试。

## 测试目标

- 入口：`http://localhost:8088`（Nginx 代理）
- 下游：后端 `http://localhost:8080`，以及 Redis、RabbitMQ、Mailpit
- 脚本快照：`auth-high-concurrency.jmx`（来源：`tests/jmeter/auth-high-concurrency.jmx`）
- 脚本版本：JMeter 5.6.3
- 默认参数：`AUTH_THREADS=24`、`AUTH_LOOPS=4`、`OTHER_THREADS=4`、`OTHER_LOOPS=15`

## 最终结果

以下数值统一取自 `html/statistics.json`，并与 `raw/auth-high-concurrency.jtl` 一致：

```text
samples: 686
error rate: 0.00%
average: 7.68 ms
P50: 3 ms
P90: 11 ms
P95: 25.65 ms
P99: 83.13 ms
max: 636 ms
throughput: 456.12/s
```

敏感认证路径共 384 次，其中 338 次由 Nginx 返回 HTTP 429，46 次进入后端并返回 400；“至少两次有效 429 且 trace_id 不同”的断言通过。分接口明细见 `results.md`。

## 已归档产物

- `auth-high-concurrency.jmx`：本次运行的 JMeter 测试脚本快照
- `raw/auth-high-concurrency.jtl`：原始采样结果
- `html/index.html`：JMeter HTML Dashboard 报告
- `html/statistics.json`：Dashboard 统计数据
- `results.md`：结果摘要与分接口明细
- `machine-config.md`：最终执行机配置和运行时间

历史 `tests/jmeter/evidence/nginx-verification.json` 和 `jmeter-assertions.png` 仅作为早期限流验证证据，不替代本目录的最终报告。

## 复现方法

在安装 JMeter 的测试机上，从仓库根目录执行（将 `<JMETER_HOME>` 替换为实际路径）：

```powershell
$repo = (Resolve-Path '.').Path
$out = Join-Path $repo 'docs\testing\2026-12-20-full-flow-acceptance\performance'
$runDir = Join-Path $out 'rerun'
New-Item -ItemType Directory -Path $runDir -Force | Out-Null

& '<JMETER_HOME>\bin\jmeter.bat' -n `
  -t (Join-Path $out 'auth-high-concurrency.jmx') `
  -l (Join-Path $runDir 'auth-high-concurrency.jtl') `
  -e -o (Join-Path $runDir 'html')
```

复跑前需使用独立测试库/测试数据，不连接共享 `contest_db`，并确认 Nginx、后端、Redis、RabbitMQ、Mailpit 正常及 `http://localhost:8088/nginx-health` 返回 `200`。不要将环境变量、Token、Cookie、密码或密钥写入脚本、JTL、HTML 或 Git。
