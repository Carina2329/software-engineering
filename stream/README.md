# 实时推荐流处理作业

该目录是组员 A 的独立 Flink 作业交付物，只负责：

1. 从 Kafka `contest-behavior` 消费学生浏览事件；
2. 使用 `rec:flink:dedup:{event_id}` 做消费侧去重；
3. 按事件时间做 5 分钟滚动窗口，水位线允许 1 分钟乱序；
4. 将用户分类浏览次数写入 Redis。

该作业不修改 Spring Boot 后端、前端、RabbitMQ 或公共配置。

## 输入事件

```json
{
  "event_id": "018f5f17-5c3e-7c9a-a4a4-2d2f38f49f9a",
  "user_id": "101",
  "event_type": "contest_detail_viewed",
  "contest_id": "8",
  "category": "MATH_MODELING",
  "occurred_at": "2026-11-28T18:30:00+08:00"
}
```

`event_type` 不是 `contest_detail_viewed`、字段缺失或 JSON 无法解析时，事件会被丢弃，不会导致作业因单条坏消息反复失败。

## Redis 写入口径

- 偏好键：`rec:user:{uid}:cat:{category}`
- Hash field：窗口开始时间的 UTC epoch 秒，例如 `1795861800`
- Hash value：该窗口浏览次数
- 键 TTL：8 天
- 每次写入通过 Lua 原子完成：删除 7 天前字段、保留同窗口较大的计数、写入当前窗口、刷新 TTL
- 去重键：`rec:flink:dedup:{event_id}`，`SET NX EX 8 天`

同一 `event_id` 重放会被消费侧去重逻辑丢弃，不会重复进入窗口，也不会再次增加
Redis 偏好计数。

“同窗口保留较大计数”用于降低 Flink checkpoint 恢复后的重复副作用风险，不表示 exactly-once。契约仍然是最佳努力语义。

Hash field 的 epoch 秒编码是由 A 侧确定、供后端 B 读取的统一约定。若段欣懿要求修改 field 编码，只需要调整 `RedisRecommendationKeys.bucketField` 和 `RedisPreferenceCounterWriter`。

## Kafka 消费位点与迟到事件

- KafkaSource 设置 `enable.auto.commit=false`，并显式写
  `commit.offsets.on.checkpoint=true`。
- 该选项在 Flink Kafka Connector 中默认本来就是 `true`；显式配置用于固化口径和
  自动测试，不表示修复了“位点不会提交”的问题。
- 消费位点只在 Flink Checkpoint 完成后提交；同一 Flink 作业故障重启时可从
  Checkpoint 恢复。JobManager/TaskManager 容器重建不会自动恢复旧作业，仍需按下方
  “手动从 checkpoint 恢复”执行带 `-s` 的命令。
- Checkpoint 使用 `AT_LEAST_ONCE`，不是 exactly-once。
- 事件时间水位线允许 1 分钟乱序；超过水位线的事件进入 `LATE_VIEW_EVENTS`。
- 侧输出接入只读 `LateEventLogSink`，递增 `late_recommendation_events` 指标并记录
  非敏感元数据；第一版不自动回补这些事件。

整体语义是 best-effort / at-least-once。当前公共开发环境为单 Broker、单副本，
不能对外宣称生产级高可用。

## 构建与测试

```powershell
cd stream
mvn clean test
mvn package
```

真实 Redis 去重集成测试：

```powershell
$env:RUN_RECOMMENDATION_REDIS_TESTS='true'
mvn -B -Dtest=RedisEventDeduplicatorIntegrationTest test
```

该测试使用随机 `event_id`，验证第一次 `SET NX` 成功、第二次被拒绝、TTL 约为
8 天，并在 `finally` 中只删除本次创建的测试 Key，不执行 `FLUSHDB`，不影响已
有 Redis 数据。

作业 JAR：`stream/target/recommendation-stream.jar`。Flink 核心依赖使用 `provided`，生产 JAR 不携带 Flink 运行时。

## 一键启动（Docker Compose，含作业提交与 checkpoint 持久化）

先构建作业 JAR：

```powershell
cd stream
mvn -B package
```

然后在仓库根目录执行：

```powershell
docker compose -f docker/docker-compose.yml up -d
```

`docker/docker-compose.yml` 中的 `flink-job-submit` 会等待 Kafka 初始化与 Flink JobManager 就绪，检查是否已有 `recommendation-stream` 的 RUNNING 作业：已存在则跳过提交，不存在才执行 `flink run -d`，并在提交后轮询确认作业进入 RUNNING。重复执行 `docker compose up -d` 不会提交第二个同名作业。

JobManager / TaskManager 通过共享卷 `flink-checkpoints` 将 checkpoint 持久化到容器内 `file:///flink-checkpoints`。**checkpoint 已持久化，支持手动恢复，不自动恢复旧作业**：容器重建后 `flink-job-submit` 仍是普通 `flink run -d`，会启动一个新作业；如需从 checkpoint 恢复，需要手工执行带 `-s` 的命令（见下方）。

确认作业已运行：

```powershell
docker logs contest-flink-job-submit
docker exec contest-flink-jobmanager /opt/flink/bin/flink list -m flink-jobmanager:8081
```

预期只看到 1 个 `recommendation-stream` 且状态为 `RUNNING`；Flink UI：`http://localhost:8081`。

### 手动从 checkpoint 恢复

checkpoint 目录位于共享卷 `flink-checkpoints` 的 `/flink-checkpoints/<job-id>/chk-<n>`。先查看最新 checkpoint：

```powershell
docker exec contest-flink-jobmanager ls -la /flink-checkpoints
docker exec contest-flink-jobmanager find /flink-checkpoints -maxdepth 3 -type d
```

确认路径后，先把作业 JAR 复制到 JobManager 容器，再手工以 `-s` 提交恢复（把 `<job-id>/chk-<n>` 替换为最新 checkpoint）：

```powershell
docker cp stream/target/recommendation-stream.jar contest-flink-jobmanager:/tmp/
docker exec -e KAFKA_BOOTSTRAP_SERVERS=kafka:29092 `
  -e REDIS_HOST=redis `
  contest-flink-jobmanager /opt/flink/bin/flink run -d `
  -m flink-jobmanager:8081 `
  -s file:///flink-checkpoints/<job-id>/chk-<n> `
  -c com.campus.contest.recommendation.stream.RecommendationStreamJob `
  /tmp/recommendation-stream.jar
```

说明：这是手动恢复流程，不是 compose 自动恢复；答辩口径统一为“checkpoint 已持久化，支持手动恢复”。

## 手动提交（备用）

若未使用 compose 的 `flink-job-submit`，可手工提交：

```powershell
docker cp stream/target/recommendation-stream.jar contest-flink-jobmanager:/tmp/
docker exec -e KAFKA_BOOTSTRAP_SERVERS=kafka:29092 `
  -e REDIS_HOST=redis `
  contest-flink-jobmanager flink run -d `
  -c com.campus.contest.recommendation.stream.RecommendationStreamJob `
  /tmp/recommendation-stream.jar
```

Flink 官方镜像没有预建 `/opt/flink/usrlib`，因此示例复制到 `/tmp`。

## 可观测与验证

Flink UI → `recommendation-stream` → Metrics 可查看三个 Counter：

- `recommendation_events_received`
- `recommendation_events_deduplicated`
- `recommendation_preference_windows_written`

Redis 偏好桶与去重键：

```powershell
docker exec -it contest-redis redis-cli HGETALL "rec:user:<uid>:cat:<CATEGORY>"
docker exec -it contest-redis redis-cli GET "rec:flink:dedup:<event_id>"
```

checkpoint 持久化目录：

```powershell
docker exec contest-flink-jobmanager ls -la /flink-checkpoints
```

可覆盖的配置：

| 环境变量 | 默认值 |
| --- | --- |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` |
| `RECOMMENDATION_KAFKA_TOPIC` | `contest-behavior` |
| `RECOMMENDATION_KAFKA_GROUP_ID` | `recommendation-stream` |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` |
| `RECOMMENDATION_WINDOW_MINUTES` | `5` |
| `RECOMMENDATION_WATERMARK_MINUTES` | `1` |
| `RECOMMENDATION_RETENTION_DAYS` | `7` |
| `RECOMMENDATION_CHECKPOINT_INTERVAL_MS` | `30000` |
| `RECOMMENDATION_PARALLELISM` | `1` |

也支持 `--kafka-bootstrap-servers=...`、`--redis-host=...` 等同名命令行参数。

## 公共基线已采用以下配置

- Kafka：`apache/kafka:3.7.2`
- Flink：`flink:1.18.1-scala_2.12-java11`
- Kafka 同时提供宿主机 listener `localhost:9092` 和容器内 listener `kafka:29092`。
- Flink 作业在容器内使用 `KAFKA_BOOTSTRAP_SERVERS=kafka:29092`。
- `kafka-init` 自动创建 `contest-behavior`，配置为 3 分区、单副本、保留 7 天。

正常启动后，可通过以下命令核对 topic：

```powershell
docker exec contest-kafka /opt/kafka/bin/kafka-topics.sh `
  --bootstrap-server localhost:9092 `
  --describe --topic contest-behavior
```

预期输出包含：

```text
PartitionCount: 3
ReplicationFactor: 1
retention.ms=604800000
```

## Topic / Consumer LAG 只读检查

```powershell
pwsh -File scripts/kafka-lag-check.ps1
```

脚本只读输出：

- Topic 分区、副本和保留期；
- `recommendation-stream` Consumer Group 的各分区 Offset 与 LAG；
- 总 LAG 和最大分区 LAG；
- Flink `recommendation-stream` 作业状态和反压采样；
- 简单状态判断与处置提示；Topic 分区未全部解析或存在 `null` LAG 时输出
  `INCOMPLETE_LAG`，不会用部分分区 LAG 判断健康；高反压成立时优先输出
  `RUNNING_WITH_BACKPRESSURE`。

处置顺序：

1. 先检查 Flink 作业是否运行以及是否存在反压；
2. 作业正常但 LAG 连续增长时，先增加 TaskManager Slot；
3. 再把 `RECOMMENDATION_PARALLELISM` 调到最多 3（Topic 当前 3 个分区）。

脚本只检查默认开发和演示环境，不修改 Topic、Consumer Group、Flink 作业或 Redis。
