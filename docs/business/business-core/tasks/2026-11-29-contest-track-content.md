# 正式任务卡：比赛赛道、内容模式与固定赛题配置

| 项目 | 内容 |
| --- | --- |
| 任务编号 | `BIZ-CONTEST-TRACK-CONTENT-001` |
| 执行方式 | 一名组员使用 AI 辅助，连续三天独立完成 |
| 目标工期 | 三天，第三天完成联调、核心测试和 Ready PR |
| 公共基线 | `feature/business-core@8a9d247` |
| 建议分支 | `codex/contest-track-content` |
| 当前状态 | 方案冻结，可开始第 1 天 |
| 最终验收 | 集成人 |

## 一、总体目标

按以下顺序完成一条可执行闭环：

```text
迁移预检与兼容结构
→ 赛道和固定赛题配置
→ 届次发布完整性校验
→ 报名选择赛道
→ 学校名额与赛道名额同事务控制
→ 页面接入
→ 旧模型清理
→ 最新公共基线回归
→ Ready PR
```

## 二、冻结业务规则

- 赛道在报名时选择。
- 固定赛题或自拟项目在作品提交阶段确定。
- 每个赛道独立配置一种内容模式：
  - `NO_TOPIC`
  - `SINGLE_TOPIC`
  - `PRESET_TOPICS`
  - `SELF_PROPOSED`
- 不设置独立选题审核。
- 不设置选题审核状态机。
- 不设置选题更换次数。
- 不限制每道固定赛题的队伍数量。
- 只限制赛道名额，现有学校名额继续保留。
- 隐藏默认赛道只在无可见赛道时参与报名。
- 默认赛道必须 `visible=0`，学生侧接口不能返回。
- 同一届次最多一个默认赛道。
- 有可见赛道时，默认赛道不参与报名、名额占用和内容配置。
- 每次提交报名生成本轮赛道名称和名额快照。
- 驳回后重新提交生成新轮次和新快照。
- 报名通过后当前有效轮次的赛道快照不可修改。
- 学校名额与赛道名额必须同时满足，同一事务占用，任一失败整体回滚。
- 作品模块只冻结衔接契约，本任务不实现。

## 三、本期范围

- 迁移预检、兼容新增和回填脚本。
- `contest_track` 新表。
- `contest_topic` 改为关联赛道。
- `team_registration` 增加报名赛道快照。
- 赛道和固定赛题后端配置能力。
- 四种内容模式。
- 届次发布前完整性校验。
- EP-033 增加 `track_id`。
- 赛道解析规则：
  - 无可见赛道：自动使用隐藏默认赛道。
  - 一个可见赛道：自动选择。
  - 多个可见赛道：必须选择。
- 学校名额和赛道名额同事务占用、释放。
- 教师拒绝、管理员驳回和队长撤回同时处理两类名额。
- EP-028 和终审返回报名赛道。
- 管理员终审只增加报名赛道展示；学校名额沿用现有页面和接口能力，不额外新增赛道占用计数等冻结方案之外的展示。
- 管理员赛道与固定赛题配置页。
- 学生报名赛道选择。
- 当前代码、当前 SQL、当前 OpenAPI 的旧选题功能清理。
- 对齐最新 `feature/business-core` 后完成回归和 PR。

## 四、明确不做

- 不做独立选题审核或选题审核状态机。
- 不做选题更换次数。
- 不做固定赛题队伍名额。
- 不做 AI 推荐、AI 适配度或赛道晋级。
- 不实现作品创建、草稿、提交或附件业务。
- 不新增报道路由。
- 不制作独立复杂页面。
- 不扩展生产级通用迁移平台、复杂报表或额外展示。
- 不按多人分工拆任务。

## 五、开工前置条件

- 已获准在任务分支修改本任务相关公共 SQL、OpenAPI、契约和权限文件。
- 测试数据库可重建或已有独立迁移测试库。
- JDK 17、MySQL 8、Redis、Node.js、pnpm 可用。
- Maven 可通过命令行或 IDEA 自带 Maven 执行。
- 基线后端测试和前端构建可运行。
- 迁移测试前已具备旧结构备份，或数据库可安全重建。

## 六、当前真实实现

- `ContestEditionDO` 仍保存四个旧选题字段。
- `EditionServiceImpl` 仍执行旧赛题模式、分配方式和更换次数校验。
- 当前发布测试允许预设赛题模式没有固定赛题，必须按本任务替换。
- `contest_topic` 只有 SQL 和 OpenAPI 设计，没有 Java 实现。
- EP-035、EP-079 只有 OpenAPI 和接口汇总定义，没有实际后端实现。
- `team.topic_id` 存在于实体、列表筛选、详情响应和测试。
- 报名轮次已有成员、资格和学校名额快照，但没有赛道。
- 学校名额已有行锁、占用标记、原子增减和幂等释放，可直接复用。
- 页面已有管理员届次编辑器、学生报名页和管理员终审页。
- 作品模块只有文件上传和访问范围能力，没有作品提交业务。

## 七、三天执行计划

## 第 1 天：数据库、赛道配置和发布校验

### 完成内容

1. 开工检查：
   - 从最新 `origin/feature/business-core` 对齐。
   - 记录 HEAD、工作区和基线测试结果。
   - 在独立测试库执行当前公共 SQL。
2. 编写迁移脚本：
   - 预检脚本。
   - 兼容新增脚本。
   - 回填脚本。
   - 清理脚本草案。
   - 回滚说明。
3. 调整数据库：
   - 新增 `contest_track`。
   - `contest_topic` 增加 `track_id` 和目标字段。
   - `team_registration` 增加赛道快照字段。
4. 实现后端配置：
   - 赛道 Entity、Mapper、DTO、VO、Service、Controller。
   - 固定赛题 Entity、Mapper 和配置能力。
   - 创建届次时原子创建隐藏默认赛道。
   - 四种内容模式。
5. 实现发布前校验：
   - 所有启用赛道内容模式合法。
   - `SINGLE_TOPIC` 有统一主题。
   - `PRESET_TOPICS` 至少一道启用固定赛题。
   - 无可见赛道时默认赛道配置完整。
   - 固定赛题属于当前届次有效赛道。
6. 完成单元测试和 MySQL 验证。

### 主要文件

```text
AGENTS.md
docs/business/business-core/contract.md
docs/business/business-core/CHANGELOG.md
docs/api/openapi-v1.json
docs/api/接口汇总.md
docs/sql/2026-11-29-contest-track-content-preflight.sql
docs/sql/2026-11-29-contest-track-content-foundation.sql
docs/sql/2026-11-29-contest-track-content-cleanup.sql
docs/sql/2026-11-29-contest-track-content-rollback.sql
backend/src/main/java/com/campus/contest/module/contest/entity/ContestTrackDO.java
backend/src/main/java/com/campus/contest/module/contest/entity/ContestTopicDO.java
backend/src/main/java/com/campus/contest/module/contest/mapper/ContestTrackMapper.java
backend/src/main/java/com/campus/contest/module/contest/mapper/ContestTopicMapper.java
backend/src/main/java/com/campus/contest/module/contest/dto/
backend/src/main/java/com/campus/contest/module/contest/vo/
backend/src/main/java/com/campus/contest/module/contest/service/
backend/src/main/java/com/campus/contest/module/contest/controller/ContestTrackController.java
backend/src/main/java/com/campus/contest/module/contest/service/impl/EditionServiceImpl.java
backend/src/test/java/com/campus/contest/module/contest/
```

### 完成标准

- 迁移在旧结构备份上成功执行。
- 不安全旧数据会使预检中止。
- 四种内容模式可配置。
- 固定赛题和发布校验符合冻结规则。
- 赛道和 MySQL 发布校验测试通过。

### 停止条件

- 公共文件未获授权。
- 基线无法构建。
- 迁移预检不能安全通过。
- 赛道配置或发布校验与冻结方案不一致。

## 第 2 天：报名赛道、双名额事务和接口联调

### 前置依赖

第 1 天全部完成，不再同时大改数据库和报名页面。

### 完成内容

1. EP-033 增加 `track_id`。
2. 实现赛道解析：
   - 无可见赛道使用隐藏默认赛道。
   - 单赛道自动选择。
   - 多赛道必须选择。
3. 报名轮次写入：
   - `track_id`
   - `track_name_snapshot`
   - `track_quota_limited_snapshot`
   - `track_max_teams_snapshot`
   - `track_quota_held`
4. 新增 `TrackQuotaService`：
   - 强制加入调用方事务。
   - 锁定报名记录。
   - 有限赛道带条件原子更新。
   - `track_quota_held` 控制幂等释放。
5. 学校名额和赛道名额在同一事务中处理。
6. 教师拒绝、管理员驳回和队长撤回同时释放两类名额。
7. 驳回重提生成新轮次和新快照。
8. EP-028 和终审返回报名赛道。
9. 开始管理员配置页和学生报名页接入。

### 必须优先通过的测试

- 学校名额失败时不占用赛道名额。
- 赛道名额失败时学校名额、报名和审计完整回滚。
- 并发报名不超卖。
- 重复驳回、撤回不重复释放。
- 驳回重提轮次和赛道快照正确。

上述核心事务测试未通过，不进入最终页面验收。

### 主要文件

```text
backend/src/main/java/com/campus/contest/module/team/entity/TeamRegistrationDO.java
backend/src/main/java/com/campus/contest/module/team/entity/TeamDO.java
backend/src/main/java/com/campus/contest/module/team/dto/TeamRegistrationSubmitRequest.java
backend/src/main/java/com/campus/contest/module/team/dto/TeamPageQuery.java
backend/src/main/java/com/campus/contest/module/team/vo/TeamDetailVO.java
backend/src/main/java/com/campus/contest/module/team/vo/TeamPageItemVO.java
backend/src/main/java/com/campus/contest/module/team/controller/TeamController.java
backend/src/main/java/com/campus/contest/module/team/service/TeamService.java
backend/src/main/java/com/campus/contest/module/team/service/impl/TeamServiceImpl.java
backend/src/main/java/com/campus/contest/module/team/support/mapper/RegistrationSupportMapper.java
backend/src/main/java/com/campus/contest/module/team/support/model/TrackQuotaReservation.java
backend/src/main/java/com/campus/contest/module/team/support/service/TrackQuotaService.java
backend/src/main/java/com/campus/contest/module/team/support/service/impl/TrackQuotaServiceImpl.java
backend/src/test/java/com/campus/contest/module/team/
frontend/src/types/contest.ts
frontend/src/types/team.ts
frontend/src/api/contest.ts
frontend/src/api/team.ts
```

### 停止条件

- 双名额事务任一回滚失败。
- 并发赛道名额超卖。
- 重复释放计数错误。
- 报名轮次或赛道快照错误。

## 第 3 天：页面完成、清理、回归和提交 PR

### 完成内容

1. 管理员配置页：
   - 删除旧赛题审核、分配方式和更换次数。
   - 增加赛道、四种内容模式、统一主题、固定赛题和赛道名额配置。
2. 学生报名页：
   - 无赛道不显示选择。
   - 单赛道自动选择。
   - 多赛道必选。
   - 显示当前报名赛道。
3. 管理员终审页：
   - 只增加报名赛道展示。
   - 学校名额沿用现有页面和接口。
   - 不增加赛道占用计数等额外展示。
4. 当前业务旧模型清理：
   - 删除届次旧字段读写。
   - 删除 `team.topic_id`。
   - 删除旧选题前端类型和文案。
   - 删除当前 OpenAPI 和接口汇总中的 EP-035、EP-079。
   - 删除 `team_topic_application` 虚假引用。
5. 更新 OpenAPI、接口汇总、CHANGELOG 和权限。
6. 对齐最新 `feature/business-core`。
7. 解决公共 SQL、OpenAPI、契约和权限冲突。
8. 在最新基线重新运行完整测试。
9. 提交 Ready PR。

旧模型检查只覆盖：

```text
backend/src
frontend/src
docs/api/openapi-v1.json
docs/api/接口汇总.md
docs/sql/*.sql
```

`docs/api/archive/` 和历史 OpenAPI/接口汇总允许保留旧编号，不因归档命中判定失败。

### 主要文件

```text
frontend/src/views/admin/EditionEditorPage.vue
frontend/src/components/contest/TrackEditor.vue
frontend/src/components/contest/TrackTopicEditor.vue
frontend/src/components/team/RegistrationSubmitPanel.vue
frontend/src/views/team/TeamDetailPage.vue
frontend/src/views/admin/team/TeamApprovalPage.vue
frontend/src/views/common/EditionDetailPage.vue
frontend/src/types/contest.ts
frontend/src/types/team.ts
frontend/src/api/contest.ts
frontend/src/api/team.ts
docs/api/openapi-v1.json
docs/api/接口汇总.md
docs/business/business-core/CHANGELOG.md
docs/sql/2026-11-29-contest-track-content-cleanup.sql
```

### 完成标准

- 管理员可配置四种内容模式。
- 学生可完成赛道选择。
- 管理员终审可见报名赛道。
- 当前代码和当前接口不再使用旧选题功能。
- 最新公共基线下后端测试、前端构建和 MySQL 核心测试通过。
- Ready PR 已提交并交集成人验收。

### 停止条件

- 最新公共基线存在无法安全解决的冲突。
- 双名额、并发、快照或发布校验回归。
- 页面依赖冻结方案外字段。
- 迁移清理存在无法恢复的数据风险。

如果旧字段物理清理或复杂迁移成为三天交付阻塞：

- 不得牺牲双名额事务、并发控制、快照和发布校验。
- 可以保留旧字段为未使用兼容字段。
- 在 PR 中单独列出阻塞原因、剩余 SQL、风险和后续收尾任务。

## 八、数据库调整

### 新增 `contest_track`

```text
id
edition_id
track_name
track_description
topic_mode
single_topic_title
single_topic_description
max_teams
occupied_count
status
is_default
visible
sort_order
version
创建、修改、逻辑删除和审计字段
```

### 修改 `contest_topic`

增加：

```text
track_id
topic_code
topic_description
status
sort_order
```

最终删除：

```text
edition_id
direction
difficulty
tech_requirement
max_teams
chosen_count
```

### 修改 `team_registration`

增加：

```text
track_id
track_name_snapshot
track_quota_limited_snapshot
track_max_teams_snapshot
track_quota_held
```

### 最终删除旧字段

`contest_edition`：

```text
topic_mode
topic_review_required
topic_allocation_mode
topic_change_limit
```

`team`：

```text
topic_id
```

### 约束和索引

- 同一届次最多一个默认赛道。
- 默认赛道必须 `visible=0`。
- 有可见赛道时默认赛道不参与报名。
- 同一届次启用可见赛道名称唯一。
- 内容模式只允许四种冻结值。
- `max_teams` 为空或大于零。
- `occupied_count` 大于等于零。
- 有限赛道 `occupied_count <= max_teams`。
- 同一赛道启用固定赛题编码唯一。
- 固定赛题必须属于有效赛道。
- `track_quota_held IN (0,1)`。

## 九、接口和权限

### 修改

```text
EP-017 删除旧选题配置字段
EP-026 删除 topic_id 筛选
EP-028 删除 topic_id，返回报名赛道快照
EP-033 增加 track_id
EP-034 终审读取报名赛道并返回赛道摘要，不新增学校或赛道占用计数字段
```

### 删除当前契约

```text
EP-035 独立选题
EP-079 独立选题审核
```

### 赛道和固定赛题接口

建议在公共 OpenAPI 中预留：

```text
EP-102 GET    /editions/{edition_id}/tracks
EP-103 GET    /editions/{edition_id}/tracks/manage
EP-104 POST   /editions/{edition_id}/tracks
EP-105 PATCH  /tracks/{track_id}
EP-106 GET    /tracks/{track_id}/topics
EP-107 POST   /tracks/{track_id}/topics
EP-108 PATCH  /topics/{topic_id}
```

### 权限

复用现有权限：

```text
edition:update
team:registration:submit
team:approve
```

删除旧权限：

```text
team:topic:select
team:topic:review
team:topic:view
topic:create
topic:update
```

当前 SQL 权限种子没有这些记录；如果目标测试库存在，通过清理脚本删除。

## 十、本期验收 1～30

| 验收 | 明确验证方式 |
| --- | --- |
| 1 | `TrackResolutionTest.noVisibleTrackUsesHiddenDefault` |
| 2 | `ContestTrackControllerTest.studentTrackListExcludesHiddenDefault` |
| 3 | `TrackResolutionTest.oneVisibleTrackAutoSelected` |
| 4 | `TrackResolutionTest.multipleVisibleTracksRequireTrackId` |
| 5 | `TrackResolutionTest.visibleTracksDisableDefaultParticipation` |
| 6 | `ContestTrackMysqlTest.uniqueDefaultTrackPerEdition` |
| 7 | `EditionPublishTrackValidationTest.singleTopicRequiresTitle` |
| 8 | `EditionPublishTrackValidationTest.presetRequiresEnabledTopic` |
| 9 | `EditionPublishTrackValidationTest.rejectsInvalidContentMode` |
| 10 | `EditionPublishTrackValidationTest.hiddenDefaultMustBeComplete` |
| 11 | `EditionPublishTrackValidationTest.rejectsInvalidTopicOwnership` |
| 12 | `ContestTrackServiceImplTest.tracksAllowIndependentContentModes`，覆盖四种模式 |
| 13 | `TeamServiceImplTest.submitOccupiesSchoolAndTrack` |
| 14 | `TeamServiceImplTest.schoolQuotaFailureDoesNotOccupyTrack` |
| 15 | `TeamServiceImplTest.trackQuotaFailureRollsBackSchoolQuota` |
| 16 | `TrackQuotaConcurrencyMysqlTest.concurrentSubmitNeverExceedsMax` |
| 17 | `TeamServiceImplTest` 的教师拒绝、管理员驳回和队长撤回用例 |
| 18 | `TrackQuotaMysqlTest.repeatedReleaseDecrementsOnce` |
| 19 | `TeamRegistrationTrackMysqlTest.eachRoundSnapshotsTrack` |
| 20 | `TeamRegistrationTrackMysqlTest.rejectedResubmitCreatesNewRoundAndSnapshot` |
| 21 | `TeamServiceImplTest.approvedTrackSnapshotIsImmutable` |
| 22 | `TeamControllerTest.approvalDetailReturnsTrackOnly`，断言无额外赛道计数展示字段 |
| 23 | `TeamServiceImplTest.approvedRegistrationCannotChangeTrack` |
| 24 | `ContestTrackSchemaTest.noTopicQuotaInSchemaOrApi` |
| 25 | `LegacyTopicOpenApiContractTest.legacySelectionEndpointsAbsent` |
| 26 | `LegacyTopicReferenceTest`，只搜索当前后端、前端、当前 SQL 和当前 OpenAPI |
| 27 | `TrackMigrationMysqlTest.abortsOnUnsafeLegacyData` |
| 28 | `TrackMigrationMysqlTest.preflightAndFoundationPreserveRows` |
| 29 | `CompatibilitySchemaRuntimeTest.newCodeIgnoresLegacyColumns` |
| 30 | 清理后 `mvn -B test`、`pnpm --dir frontend build` 和结构断言 |

## 十一、后续作品模块契约

只记录，不实现、不纳入本期验收：

1. 作品草稿阶段可以修改赛题。
2. 首次正式提交作品后，该报名对应的固定赛题锁定。
3. EP-037 或 EP-039 在锁定后传入不同 `topic_id` 返回冲突。
4. EP-040 不接收 `topic_id`，只校验当前草稿内容和锁定状态。
5. EP-041 只处理附件，不接收赛题或项目字段。

## 十二、最终集成交付

第三天必须完成：

1. 与最新 `feature/business-core` 对齐。
2. 解决公共 SQL、OpenAPI、契约和权限文件冲突。
3. 在最新公共基线上重新运行后端测试、前端构建和 MySQL 核心测试。
4. 提交 Ready PR。
5. PR 中列出分支、HEAD、基线、文件、测试、截图、迁移说明和风险。
6. 由集成人最终验收。
7. 未经集成人确认，不直接合并公共分支。

## 十三、完成报告

组员每天结束和最终 PR 都需报告：

```text
分支：
HEAD：
当天完成：
当天验证：
未完成：
阻塞：
是否触及公共文件：
是否可进入下一天：
```
