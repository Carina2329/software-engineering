# JMeter 最终性能测试结果

## 基本信息

- 运行时间：2026-12-20 22:16:22（Asia/Shanghai）
- 被测代码：`a2692185ccebde29a13d10619a812d1f14654934`（当前 `develop`；相对 `dc321fc` 仅 PR #119 代码注释，无业务行为变化）
- 测试入口：`http://localhost:8088`（Nginx）
- 后端：`http://localhost:8080`
- 依赖：Redis、RabbitMQ、Mailpit 正常运行
- 测试脚本：`auth-high-concurrency.jmx`（脚本快照，来源 `tests/jmeter/auth-high-concurrency.jmx`）
- JMeter：5.6.3
- Java：17.0.4.1
- 机器：Windows 11 x64（Build 26300.10248）、AMD Ryzen 9 7945HX（32 个逻辑处理器）、约 15.7 GiB 内存
- 独立性：测试使用临时隔离库 `contest_full_flow_20261220_001` 承接失败认证审计写入，运行结束后再次删除；未操作共享库 `contest_db`

## 运行结果

JMeter 运行摘要：

```text
samples: 686
error rate: 0.00%
average: 7 ms
min: 0 ms
max: 636 ms
throughput: 451.3/s
```

基于原始 JTL 计算的延迟分位：

```text
p50: 3 ms
p90: 11 ms
p95: 25 ms
p99: 83 ms
```

## 分接口结果

敏感认证接口（Nginx 限流路径）：

| 请求 | 400（进入后端并校验失败） | 429（Nginx 限流） |
| --- | ---: | ---: |
| EP-001 登录空凭据 | 10 | 86 |
| EP-067 验证码非法场景 | 20 | 76 |
| EP-068 邮件 OTP 空请求 | 6 | 90 |
| EP-071 找回密码空请求 | 10 | 86 |

- 汇总断言“至少两次有效 429 且 trace_id 不同”：通过（1 次，HTTP 200）
- 历史 Nginx 验证未用于替代本次最终汇总

普通页面与业务接口：

- 前端登录静态页：60 次，HTTP 200
- 普通业务 API `/api/v1/users/me`：60 次，HTTP 401（未登录预期结果）
- 文件批量上传路径空请求：60 次，HTTP 403（预期结果）
- 分片上传不存在任务：60 次，HTTP 403（预期结果）
- 文件下载不存在文件：60 次，HTTP 401（未登录预期结果）

## 报告文件

- `auth-high-concurrency.jmx`：本次运行的 JMeter 测试脚本快照
- `raw/auth-high-concurrency.jtl`：原始采样结果
- `html/index.html`：JMeter HTML Dashboard 报告
- `results.md`：本摘要

本报告不包含 Token、Cookie、密码或密钥。