# RabbitMQ OTP 队列堆积与隔离验收说明

## 1. 范围与拓扑

本说明只覆盖认证邮件 OTP 异步发送链路：

- `auth.otp.exchange`：durable direct exchange；
- `auth.otp.send.queue`：durable 主队列，失败消息通过 `auth.otp.dlx` 进入 DLQ；
- `auth.otp.retry.queue`：durable 重试队列，`x-message-ttl=30000`，到期后回到主 exchange；
- `auth.otp.dlq`：durable 死信队列，不设置队列 TTL；
- OTP 消息 TTL 上限为 300000 毫秒（5 分钟），单条业务消息最多重试 3 次。

本次不修改现有 durable queue 的 `x-max-length`、`x-overflow` 参数，不增加 `x-single-active-consumer`，不引入 consistent-hash exchange，不删除或重建共享队列。

## 2. 并发与单队列顺序边界

`application.yml` 显式固定：

```yaml
spring:
  rabbitmq:
    publisher-confirm-type: correlated
    publisher-returns: true
    listener:
      simple:
        concurrency: 1
        max-concurrency: 1
        prefetch: 3
        acknowledge-mode: manual
        default-requeue-rejected: false
```

边界说明：

1. `concurrency=1`、`max-concurrency=1` 只保证单个应用实例内只有一个 listener worker 顺序处理消息；`prefetch=3` 允许该 worker 预取最多 3 条未确认消息，但不代表并行处理。
2. 多个应用实例同时消费同一队列时，每个实例各有一个 worker，队列仍由多个消费者竞争；没有 `x-single-active-consumer`，因此不承诺多实例下的全局 FIFO。
3. 重启、网络中断、未 ACK 重投、30 秒重试队列都会改变消息实际到达顺序；业务正确性依赖 Redis challenge 版本和 `SENT` 状态，而不是 RabbitMQ 全局严格有序。
4. 当前 challenge 的重复消息在 `SENT` 状态下直接 ACK，不重复发信；旧 challenge 或已被新 challenge 替代的延迟消息校验失败后直接 ACK 丢弃。
5. RabbitMQ 采用至少一次投递。Redis 租约与 `SENT` 状态只覆盖正常重复消费场景，不承诺崩溃窗口下的 exactly-once；SMTP 已发送但 `markSent` 前进程崩溃时仍可能重复。

## 3. 发布失败与重试剩余 TTL

### 3.1 初次发布

`RabbitEmailOtpPublisher` 发送后等待 `CorrelationData.Confirm`，同时检查 `CorrelationData.getReturned()`：

- confirm ACK 且未 returned：受理成功；
- returned、nack、confirm 超时或其他发布异常：调用一次 `rollbackFailedDispatch` 回滚 challenge，并返回业务码 `50003`（HTTP 503）；
- 主消息设置 `delivery_mode=2`（persistent）和 5 分钟 expiration。

### 3.2 消费重试与 BUSY 复查

`EmailOtpConsumer` 进入重试队列或 BUSY 复查前统一计算：

```text
remainingMs = challenge.expiresAt - now
```

处理规则：

- `remainingMs <= 0` 或 `remainingMs <= retryDelayMs`（默认 30000 毫秒）：直接 ACK，原消息不再进入重试队列；
- 否则设置单条消息 expiration 为 `min(remainingMs, messageTtlMs)`（默认 300000 毫秒），并设置 `delivery_mode=2`，发布到重试路由键；
- 重试发布同样携带 `CorrelationData`，等待 publisher confirm 并检查 `getReturned()`；仅 confirm ACK 且未 returned 时 ACK 原消息；
- confirm nack、returned、confirm 超时或同步发布异常均不 ACK 原消息，统一 `basicNack(requeue=false)`，由主队列 DLX 转入 DLQ；
- 重试消息在 30 秒重试队列到期后回到主队列；超过最大重试次数或 BUSY 复查次数时 NACK 进入 DLQ。

## 4. 只读队列检查脚本

脚本：`scripts/rabbitmq-queue-check.ps1`。

该脚本只执行 `rabbitmqctl list_queues name messages_ready messages_unacknowledged consumers`，不包含 `purge`、`delete`、`declare` 或参数修改。输出字段：

| 字段 | 含义 |
| --- | --- |
| `Ready` | 等待消费的消息数 |
| `Unacked` | 已投递给消费者但尚未 ACK 的消息数 |
| `Consumers` | 当前队列消费者数量 |

隔离容器方式：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/rabbitmq-queue-check.ps1 `
  -Container contest-rabbitmq-otp-isolated `
  -Vhost /
```

本地 `rabbitmqctl` 方式：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/rabbitmq-queue-check.ps1 -Vhost /
```

真实验收必须指向隔离容器、独立 vhost 或专用只读账号；不要使用公共 `contest` 用户密码，不要直接检查或操作共享队列。

## 5. 堆积处置顺序

1. **先确认目标环境**：确认为隔离容器、独立 vhost 或已获授权的排障环境。禁止对共享队列执行清空、删除、重建或参数修改。
2. **先只读检查**：运行检查脚本，记录三个队列的 `Ready`、`Unacked`、`Consumers`，不要先重启或清理。
3. **主/重试队列 `Consumers=0`**：检查应用进程、listener 容器、RabbitMQ 连接、vhost/账号权限和网络。恢复应用或连接即可，不要清空队列；恢复前新的 OTP 受理会失败关闭并返回 `503 + 50003`。
4. **主队列堆积**：检查 Redis、SMTP/Mailpit 是否可用以及消费者异常。`Unacked` 持续增长通常表示处理慢或下游阻塞，不代表消息丢失；不要手工 requeue 或 purge。过期和旧 challenge 消息会在消费时自动 ACK 丢弃。
5. **重试队列堆积**：短时增加属于 30 秒延迟的正常现象；若持续不下降，检查主队列消费者、重试队列 DLX 绑定和 RabbitMQ 告警。不要通过调整现有队列 TTL 或重建队列来“修复”。
6. **DLQ 堆积**：通常表示 SMTP/Redis 故障、消息格式异常、重试耗尽或 BUSY 超限。先修复依赖；不要自动重放历史 OTP，因为 challenge 可能已过期或被新 OTP 替代，重放不会产生有效验证码。恢复后由用户走正常“重新发送验证码”流程。
7. **Broker 磁盘/内存告警或发布阻塞**：RabbitMQ 可能阻止 publisher，OTP 受理应失败关闭并回滚 challenge，返回 `503 + 50003`；先释放磁盘/内存或恢复 Broker，不要绕过队列限制。
8. **出现队列 PRECONDITION_FAILED**：说明 durable 队列参数不一致；禁止删除共享队列或自行重建。停止操作并由队列负责人按变更流程在隔离环境验证后再处理。

## 6. 隔离真实 RabbitMQ 验收清单

以下步骤只能在隔离容器或独立 vhost 中执行，不得复用公共 `contest` 账号、共享队列或共享绑定。

示例：启动临时隔离容器（使用随机密码，不写入版本库）：

```powershell
$rabbitUser = 'otp_isolated'
$rabbitPass = [guid]::NewGuid().ToString('N')
docker run --rm -d --name contest-rabbitmq-otp-isolated `
  -p 127.0.0.1:5673:5672 `
  -p 127.0.0.1:15673:15672 `
  -e "RABBITMQ_DEFAULT_USER=$rabbitUser" `
  -e "RABBITMQ_DEFAULT_PASS=$rabbitPass" `
  rabbitmq:3.13-management
```

后端连接该隔离实例时，将 `RABBITMQ_HOST`、`RABBITMQ_PORT`、`RABBITMQ_USERNAME`、`RABBITMQ_PASSWORD` 指向上述临时容器；若使用独立 vhost，再设置 `RABBITMQ_VIRTUAL_HOST`。同时使用隔离的 Mailpit 地址。验收结束后清理临时容器。

验收项：

1. **Publisher confirm**：首次发布和重试发布均等待 confirm 并检查 returned；正常发布返回 202；停止临时 Broker 后新 OTP 返回 `503 + 50003`，challenge 回滚一次。
2. **消息属性 `delivery_mode=2`**：在隔离 vhost 通过测试消费者或隔离 management API 检查待消费消息属性，确认 persistent；不要在生产/共享队列上管理性消费。
3. **手动 ACK**：通过测试消费者暂停/恢复或检查未确认数，确认消费后 ACK 使 `Unacked` 回落，拒绝消息不重新入主队列热循环。
4. **30 秒重试链路**：隔离 SMTP 故障，确认主队列消息进入重试队列、30 秒后返回主队列、最多 3 次后进入 DLQ；同时验证快过期消息直接 ACK、不进入重试队列。
5. **重复与旧 challenge**：同一 challenge 重复投递只发一封邮件；先发新 challenge B，再投递旧 challenge A，A 被 ACK 丢弃且不发信。
6. **Redis 租约与 SENT**：保留现有租约和 SENT 状态验证，不把 RabbitMQ 测试写成 exactly-once。

所有验收只记录实际执行命令和真实输出；未执行的场景必须标记为“未验证”，不能写成通过。
