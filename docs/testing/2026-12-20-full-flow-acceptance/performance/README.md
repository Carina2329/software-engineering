# JMeter 最终性能测试准备

当前状态：**待执行**。本目录只记录最终性能测试的运行准备，不把历史 Nginx 验证当作最终性能汇总。

## 测试目标

- 入口：`http://localhost:8088`（Nginx 代理）
- 下游：后端 `8080`、Redis、RabbitMQ、Mailpit
- 脚本：`tests/jmeter/auth-high-concurrency.jmx`
- 脚本版本：JMeter 5.6.3
- 默认参数：`AUTH_THREADS=24`、`AUTH_LOOPS=4`、`OTHER_THREADS=4`、`OTHER_LOOPS=15`

## 运行前检查

1. 使用独立测试库/测试数据，不连接共享 `contest_db`。
2. 确认 Nginx、后端、Redis、RabbitMQ、Mailpit 正常。
3. `http://localhost:8088/nginx-health` 返回 `200`。
4. 确保本机环境变量和 `docker/.env` 不进入测试脚本、JTL、HTML 或 Git。

## 执行命令

在已安装 JMeter 的最终执行机上执行（将 `<JMETER_HOME>` 替换为实际路径）：

```powershell
$repo = 'C:\Users\Roy\Documents\Codex\2026-09-15\new-chat\work\group-auth-repo'
$out = Join-Path $repo 'docs\testing\2026-12-20-full-flow-acceptance\performance'
New-Item -ItemType Directory -Path (Join-Path $out 'raw') -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $out 'html') -Force | Out-Null

& '<JMETER_HOME>\bin\jmeter.bat' -n `
  -t (Join-Path $repo 'tests\jmeter\auth-high-concurrency.jmx') `
  -l (Join-Path $out 'raw\auth-high-concurrency.jtl') `
  -e -o (Join-Path $out 'html')
```

如果 Vite/Nginx 端口不是默认值，可在命令中追加 `-JBASE_HOST=...`、`-JBASE_PORT=...`、`-JAUTH_THREADS=...` 等参数，并在运行记录中写明实际值。

## 必须归档的结果

- `raw/auth-high-concurrency.jtl`：原始采样结果
- `html/index.html`：JMeter HTML Dashboard 报告
- `machine-config.md`：最终执行机配置及运行时间
- 运行结论：样本数、错误率、平均响应时间、P95/P99、吞吐量、429 限流结果和普通接口 200 结果

历史 `tests/jmeter/evidence/nginx-verification.json` 和 `jmeter-assertions.png` 仅作为早期限流验证证据，不替代上述最终性能报告。