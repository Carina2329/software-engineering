# 正式任务卡：作品提交、版本管理与材料配置

| 项目 | 内容 |
| --- | --- |
| 任务编号 | `BIZ-WORK-SUBMISSION-001` |
| 任务名称 | 作品提交、版本管理与材料配置 |
| 负责人 | 段欣懿，唯一负责人 |
| 公共基线 | `feature/business-core@e8c5cc3` |
| 任务卡分支 | `codex/work-submission-foundation` |
| 当前状态 | PR 1～PR 4 均已合并；一期功能、最终回归和正式开发库迁移全部完成 |
| 实施方式 | 单一负责人顺序开发，按阶段拆分 PR |

## 一、目标

完成以下业务闭环：

```text
报名终审通过
→ 队长创建作品草稿
→ 填写赛道内容和作品说明
→ 上传文件并立即关联草稿
→ 下次进入继续编辑
→ 正式提交
→ 当前版本锁定
→ 截止前可撤回并创建新版本
→ 教师和管理员查看正式提交
```

## 二、本期范围

- 届次作品材料配置。
- 作品草稿持久化。
- 文件上传后立即关联草稿。
- 固定赛题、自拟项目和主题快照。
- 作品版本管理。
- 正式提交和锁定。
- 截止前撤回重提。
- 教师、管理员只读查看。
- 草稿文件和正式文件的数据范围隔离。
- 数据库约束、事务、幂等和审计。

## 三、明确不做

- 不实现 AI 作品预审。
- 不实现原创性初检。
- 不实现评审分配、评分和成绩公示。
- 不实现管理员作品审核。
- 不允许教师或管理员查看草稿。
- 不允许重新选择报名赛道。
- 不新增第二套文件中心。
- 不引入 Kafka、RabbitMQ、定时锁定任务或其他基础设施。
- 不抓取用户填写的视频和 Git 仓库 URL。
- 不修改报名组织、赛道和比赛业务规则。

## 四、当前实现基础

已有能力：

- `team_registration` 保存终审通过的报名轮次和赛道快照。
- `contest_track` 保存四种内容模式。
- `contest_topic` 保存赛道固定赛题。
- `file`、上传任务、分片上传、SeaweedFS 和文件下载已实现。
- `FileAccessGuard` 已预留 TEAM / GUIDED / ASSIGNED / ALL。
- idempotency、乐观锁、事务模板和审计能力已存在。

当前缺口：

- `work_submission` 只有早期基础字段。
- `work_file` 只有基础映射，没有作品服务。
- 没有 `edition_work_policy`。
- 没有 `work_content_lock`。
- 没有作品 Controller、Service、Entity 和页面。
- EP-036～EP-041 仍是早期占位契约。
- 当前文件下载尚未限制草稿对教师和管理员可见。

## 五、角色与资源边界

### 队长

- 创建草稿。
- 保存草稿。
- 上传、替换和移除附件。
- 选择固定赛题或填写自拟项目。
- 正式提交。
- 截止前撤回。
- 查看本队全部版本。

### 教师

- 只能查看自己指导队伍的非草稿版本。
- 不能查看 `DRAFT`。
- 可下载 `SUBMITTED / WITHDRAWN` 版本附件。

### 管理员

- 对队伍作品记录只读。
- 不能查看草稿。
- 可查看和下载管理范围内的 `SUBMITTED / WITHDRAWN`。
- 可以维护自己有权限届次的作品材料配置。

### 评阅专家

- 后续评审任务实现。
- 只能查看分配给自己的 `SUBMITTED`。
- 不能查看 `DRAFT` 或未分配作品。

## 六、作品归属

作品归属于终审通过的报名轮次：

```text
registration_id
```

同时保留 `team_id` 用于查询、团队权限和统计。

规则：

- 一个 `registration_id` 最多一个 `DRAFT`。
- 一个 `registration_id` 最多一个当前 `SUBMITTED`。
- 版本号在同一个 `registration_id` 内递增。
- 存在当前 `SUBMITTED` 时，必须先撤回才能创建新草稿。
- 报名不再有效时，禁止保存、提交、撤回和附件操作。
- 历史作品继续保留并只读。

## 七、作品状态

```text
0 = DRAFT
1 = SUBMITTED
2 = WITHDRAWN
```

流转：

```text
DRAFT
→ SUBMITTED
→ WITHDRAWN
→ 新 DRAFT
→ 新 SUBMITTED
```

- 不增加 `SUPERSEDED`。
- `WITHDRAWN` 表示正式提交过的历史版本。
- 不通过定时任务改变状态。
- 截止状态由接口实时比较 `work_deadline` 得出。

## 八、草稿持久化

### 首次进入

没有草稿时，队长点击“开始填写作品”，创建 `DRAFT`。

### 再次进入

直接读取当前草稿及已保存内容：

- 作品标题；
- 作品说明；
- 固定赛题或自拟项目；
- 已关联主文件；
- 已关联代码包；
- 演示视频 URL；
- Git 仓库 URL。

### 保存文字

“保存草稿”持久化：

- `work_title`；
- `summary`，作为作品说明；
- 赛题或项目字段；
- 视频 URL；
- Git URL。

页面必须显示 `已保存 / 有未保存修改 / 保存中 / 保存失败`。

### 文件保存

- 文件上传成功后立即调用附件关联接口写入当前草稿。
- 刷新、重新登录后仍可读取。
- 上传成功但关联失败时，不得显示“已保存到作品”。
- 草稿未正式提交时，文件仍然持久化。

## 九、正式提交

前端明确执行两步：

```text
如果存在未保存修改：
先调用 EP-039 保存草稿
→ 获取新的 work_submission.version
→ 再调用 EP-040 正式提交
```

EP-040：

- 不接收作品标题、说明、赛题或项目字段；
- 只接收当前 `version`；
- 不修改文字内容；
- 只校验并锁定已经保存的草稿。

提交校验：

- 报名有效且终审通过；
- 未超过 `work_deadline`；
- 赛道内容完整；
- 固定赛题属于报名赛道；
- 所有 `REQUIRED` 材料完成；
- 文件已上传或分片合并完成；
- 文件属于当前队长；
- 文件格式和大小符合届次配置；
- URL 合法；
- 当前版本仍为 `DRAFT`。

提交成功后：

- `DRAFT → SUBMITTED`；
- 设置 `submit_time`、`lock_time`；
- 内容和附件锁定；
- 教师和管理员可以查看；
- 后续修改返回 409。

## 十、撤回重提

截止前允许：

```text
SUBMITTED → WITHDRAWN
```

再创建新草稿：

- `version_no + 1`；
- 旧版本内容和附件不变；
- 固定赛题锁定不解除；
- 撤回和审计同事务。

截止后禁止撤回。

## 十一、赛道内容

### `NO_TOPIC`

- 不要求赛题；
- 不创建固定赛题锁。

### `SINGLE_TOPIC`

- 自动读取赛道统一主题；
- 保存主题名称和说明快照；
- 不创建固定赛题锁。

### `PRESET_TOPICS`

- 从报名赛道选择固定赛题；
- 草稿可修改；
- 首次正式提交后锁定报名对应赛题；
- 新版本只能沿用锁定赛题；
- 不同 `topic_id` 返回 409。

### `SELF_PROPOSED`

- 填写项目名称、方向、简介；
- 技术关键字、创新点简述可选；
- 每个版本保存独立项目快照；
- 不创建固定赛题锁。

`work_content_lock` 只用于 `PRESET_TOPICS`。`NO_TOPIC`、`SINGLE_TOPIC` 和 `SELF_PROPOSED` 不创建该记录。

## 十二、作品材料配置

“报名表”不是作品材料；报名信息已经在报名阶段在线填写。

作品主文件名称由届次配置，例如：

- 参赛论文；
- 项目申报书；
- 作品说明书；
- 设计方案。

### 材料模式

每项材料统一使用：

```text
DISABLED
OPTIONAL
REQUIRED
```

| 模式 | 学生页面 | 提交规则 |
| --- | --- | --- |
| `DISABLED` | 不显示 | 禁止关联或填写 |
| `OPTIONAL` | 显示 | 可填写，不要求完成 |
| `REQUIRED` | 显示 | 提交前必须完成 |

四种材料：

```text
main_material_mode
main_material_name
main_material_extensions
main_material_max_mb

code_archive_mode
code_archive_extensions
code_archive_max_mb

demo_video_mode
demo_video_max_length

git_repo_mode
git_repo_max_length
```

“选填”和“关闭”必须区分：

- `OPTIONAL`：显示，可不上传；
- `DISABLED`：不显示，也不允许关联。

## 十三、材料配置接口

### 学生读取

```text
GET /editions/{edition_id}/work-policy
```

- 登录用户；
- 届次对当前用户可见；
- 只返回非 `DISABLED` 材料；
- 返回模式、名称、格式、大小和冻结状态。

### 管理员读取

```text
GET /editions/{edition_id}/work-policy/manage
```

- `edition:update`；
- 届次管理范围。

### 管理员保存

```text
PATCH /editions/{edition_id}/work-policy
```

- `edition:update`；
- 届次管理范围；
- 必填 `version`；
- 必填 `Idempotency-Key`；
- 整体替换配置；
- 写审计。

新接口编号在契约阶段从当前最大 EP 编号之后分配，不复用历史编号。

## 十四、配置冻结

届次一旦存在任一作品草稿或正式提交：

- 冻结作品材料配置；
- 冻结统一主题；
- 冻结固定赛题内容；
- 冻结赛道内容模式。

冻结后禁止普通编辑。错误配置变更需要单独的专项管理员更正流程，不属于本任务。

已正式提交的版本始终使用自身快照。

## 十五、数据库

### 新增 `edition_work_policy`

```text
id
edition_id UNIQUE
main_material_mode
main_material_name
main_material_extensions
main_material_max_mb
code_archive_mode
code_archive_extensions
code_archive_max_mb
demo_video_mode
demo_video_max_length
git_repo_mode
git_repo_max_length
created_at / created_by
updated_at / updated_by
version
```

约束：

- mode 只能是三个冻结值；
- 文件大小必须大于零且不超过系统上限；
- 届次发布前必须保存配置；
- 首次作品数据后冻结。

### 修改 `work_submission`

增加：

```text
registration_id
work_title
summary 继续作为作品说明
track_id_snapshot
track_name_snapshot
topic_mode_snapshot
single_topic_title_snapshot
single_topic_description_snapshot
topic_id
topic_code_snapshot
topic_name_snapshot
topic_description_snapshot
project_name
project_direction
project_description
tech_keywords
innovation_summary
demo_video_url
git_repo_url
withdrawn_at
```

约束：

- `UNIQUE(registration_id, version_no)`；
- 每个报名最多一个 DRAFT；
- 每个报名最多一个 SUBMITTED；
- 使用生成列或等价条件唯一约束兜底。

### 新增 `work_content_lock`

```text
registration_id UNIQUE
track_id_snapshot
locked_topic_id
locked_topic_code_snapshot
locked_topic_name_snapshot
locked_at
```

仅 `PRESET_TOPICS` 创建。

### `work_file`

```text
submission_id
file_id
file_type
sort_no
created_at
created_by
version
```

类型：

```text
1 = MAIN_DOCUMENT
2 = CODE_ARCHIVE
```

约束：

- `UNIQUE(submission_id, file_type)`；
- 只允许 DRAFT 修改；
- DISABLED 材料不能关联；
- 已被任何作品版本引用的文件不能删除或清理。

## 十六、并发和事务

所有作品写操作统一加锁顺序：

```text
team_registration
→ work_submission
→ work_file
```

规则：

- 创建草稿锁定报名，校验无当前草稿和有效提交，再计算最大版本号。
- 保存、提交、撤回和附件操作锁定报名及作品行。
- 附件关联、替换、移除携带作品 `version`。
- 所有关键写操作与审计同事务。
- 同一请求使用 `Idempotency-Key`。
- 数据库唯一约束负责并发兜底。
- 禁止不同接口使用相反加锁顺序。

## 十七、文件安全

### 关联前

- 文件必须存在且未删除；
- 上传任务或分片合并必须完成；
- 上传人必须是当前队长；
- 文件不能关联其他队伍作品；
- 文件大小、MIME、扩展名以服务端文件记录为准；
- 不信任前端传入的 MIME 和大小。

### 下载

- `DRAFT` 附件：只有文件上传队长可下载；
- 教师、管理员、未来评委即使知道 `file_id` 也必须返回 404；
- `SUBMITTED`：按 TEAM / GUIDED / ASSIGNED / ALL；
- `WITHDRAWN`：队长、教师和管理员可按历史权限查看；
- 管理员全局角色不能绕过草稿隔离；
- 被 `work_file` 引用的文件不能逻辑删除或存储清理。

## 十八、接口

### EP-036 作品版本列表

按角色过滤：

- 队长：DRAFT、SUBMITTED、WITHDRAWN；
- 教师：GUIDED 的 SUBMITTED、WITHDRAWN；
- 管理员：管理范围的 SUBMITTED、WITHDRAWN；
- 评阅专家：仅 assigned SUBMITTED。

### EP-037 创建作品草稿

接收：

- `work_title`；
- `summary`；
- 固定赛题或自拟项目字段；
- 视频和 Git URL。

不接收：

- `track_id`；
- 文件内容；
- 报名成员。

### EP-038 作品详情

返回：

- 完整内容和快照；
- 附件；
- 视频和 Git URL；
- 状态；
- `can_edit / can_submit / can_withdraw / editable`；
- 版本历史。

### EP-039 保存草稿

- 只允许 DRAFT；
- 截止前允许；
- 必填 `version`；
- 字段与 EP-037 一致。

### EP-040 正式提交

- 不接收文字内容；
- 只接收 `version`；
- 校验并锁定当前草稿；
- 不创建 AI 预审任务。

### EP-041 关联或替换附件

重新定义为：

```text
PUT /submissions/{submission_id}/files/{file_type}
```

请求：

```json
{
  "file_id": "123",
  "version": 4
}
```

- 只允许 DRAFT；
- 必填 `version`；
- 必填 `Idempotency-Key`；
- 同类型文件整体替换；
- 相同文件重复设置幂等；
- 写审计。

### 新增移除附件

```text
DELETE /submissions/{submission_id}/files/{file_type}?version=4
```

- 只允许 DRAFT；
- 必填 `version`；
- 必填 `Idempotency-Key`；
- 重复移除返回当前成功状态；
- 写审计。

### 新增撤回接口

```text
POST /submissions/{submission_id}/withdraw
```

- 只允许截止前的 SUBMITTED；
- 必填 `version`；
- 必填 `Idempotency-Key`；
- 写审计；
- 不解除固定赛题锁。

### EP-050 文件下载

继续复用，但必须按 `work_submission.status` 做草稿隔离。

## 十九、页面

### 管理员届次配置页

在现有 `EditionEditorPage` 增加“作品材料要求”区。

建议组件：

```text
frontend/src/components/contest/WorkMaterialPolicyEditor.vue
```

包括四种材料的模式、名称、格式、大小、URL 长度和冻结提示。

### 学生作品工作区

```text
/teams/:teamId/work
```

包括：

- 草稿和版本历史；
- 赛道和内容模式；
- 作品标题和说明；
- 材料和上传进度；
- 已保存/未保存；
- 保存草稿；
- 提交前确认；
- 正式提交；
- 撤回。

### 教师和管理员只读

从队伍详情进入作品版本列表和详情：

- 仅显示 SUBMITTED / WITHDRAWN；
- 不显示 DRAFT；
- 下载附件；
- 展示版本、提交时间和内容快照。

所有页面使用已合并前端规范：

- 设计 token；
- PageHeader；
- PageState；
- StatusTag；
- FilterPanel；
- 375 / 768 / 1024 / 1280；
- 加载、空、错误、重试和防重复提交。

## 二十、实施阶段与 PR 边界

负责人均为段欣懿，按顺序推进。

### PR 1：契约、数据库和作品后端

分支：

```text
codex/work-submission-backend
```

- `edition_work_policy`；
- `work_submission` 扩展；
- `work_content_lock`；
- `work_file` 约束；
- 草稿、保存、提交、撤回、附件；
- 文件权限隔离；
- OpenAPI、SQL、权限和迁移；
- 后端、MySQL 和 SeaweedFS 测试。

### PR 2：管理员材料配置页

分支：

```text
codex/work-material-policy-admin-ui
```

- 届次编辑器作品材料配置；
- 三种材料模式；
- 配置冻结；
- 四宽度、状态、焦点和构建。

### PR 3：学生作品工作区

分支：

```text
codex/work-submission-student-ui
```

- 草稿持久化；
- 文件立即保存；
- 保存草稿与提交两步；
- 版本历史和撤回。

### PR 4：教师和管理员只读页面

分支：

```text
codex/work-submission-readonly-ui
```

- 非草稿版本列表；
- 详情；
- 附件下载；
- 数据范围和 404 隔离。

## 二十一、验收

1. 管理员可读取、修改和保存届次作品材料配置。
2. 学生可读取当前届次有效材料要求。
3. `DISABLED` 不显示且后端禁止关联。
4. `OPTIONAL` 可不上传。
5. `REQUIRED` 未完成不能提交。
6. 管理员区分选填和关闭。
7. 作品标题使用 `work_title`，说明使用 `summary`。
8. 有作品数据后材料配置和赛道内容配置冻结。
9. 草稿上传文件后刷新仍在。
10. 保存文字后重新进入仍在。
11. 草稿文件只有上传队长可下载。
12. 教师、管理员知道草稿 file_id 也返回 404。
13. 教师、管理员不能查看草稿记录。
14. 教师、管理员可以查看正式提交。
15. `WITHDRAWN` 历史继续按权限查看。
16. 作品归属于 `registration_id`。
17. 版本号在同一报名内递增。
18. 同一报名最多一个 DRAFT 和一个 SUBMITTED。
19. 存在当前提交时不能直接创建草稿。
20. 创建、保存、提交、撤回使用统一加锁顺序。
21. 附件关联、替换、移除携带 `version`。
22. 重复移除附件幂等。
23. 文件上传或分片合并完成后才能关联。
24. 被作品引用的文件不能删除或清理。
25. 正式提交后内容和附件不可修改。
26. 固定赛题首次正式提交后锁定。
27. `SELF_PROPOSED` 不锁项目内容。
28. `SINGLE_TOPIC` 只保存主题快照。
29. 作品提交不依赖 AI 服务。
30. 截止后只能查看和下载。

## 二十二、停止条件

- 发现必须改变作品归属于 `registration_id` 的冻结规则时停止。
- 发现教师或管理员仍可读取草稿文件时停止。
- 发现材料配置无法区分 DISABLED 与 OPTIONAL 时停止。
- 发现正式提交后仍可修改当前版本时停止。
- 发现需要在作品提交中引入 AI 预审或 MQ 时停止。
- 发现公共契约、SQL 或前端规范冲突时停止并统一处理。

## 二十三、完成定义

- DB、后端、文件安全、管理员配置页、学生页和只读页全部完成。
- OpenAPI、接口汇总、CHANGELOG 和权限同步。
- 后端完整测试通过。
- 前端生产构建四宽度验收通过。
- MySQL、SeaweedFS、Redis 环境联调通过。
- 草稿持久化、正式锁定、撤回重提和跨角色文件隔离有真实证据。
- PR 按阶段复审，不自行合并公共分支。

## 二十四、PR 1 实施记录

- 分支：`codex/work-submission-backend`
- 范围：数据库、作品后端、材料配置、文件权限隔离、OpenAPI、权限种子和测试。
- 新增 EP-109～EP-111 材料配置、EP-112 附件移除、EP-113 作品撤回。
- 草稿文件仅上传队长可下载，教师和管理员不能通过已知 `file_id` 绕过。
- 复审补齐学校、省级、国家级和赛事管理员的正式作品查看与下载范围；同一文件跨正式版本和草稿复用时不阻断历史正式附件。
- 本阶段不包含管理员材料配置页、学生作品工作区和只读页面。

## 二十五、PR 2 实施记录

- 分支：`codex/work-material-policy-admin-ui`
- 在现有届次编辑器增加“作品材料要求”区，复用 `StatusTag` 与 `PageState`。
- 支持主作品文件、代码压缩包、演示视频链接、Git 仓库四类材料，以及 `DISABLED / OPTIONAL / REQUIRED` 三态。
- 支持配置冻结提示、只读状态、字段校验、保存防重复、加载失败重试和静默保存状态。
- 材料保存操作位于材料表单底部，并与“保存届次配置”明确区分；字段纠正后即时清除对应错误。
- 完成 375、768、1024、1280 四宽度检查；届次抽屉宽度改为不超过视口。
- 不包含学生作品工作区和教师/管理员只读页面。

## 二十六、PR 3 实施记录

- 分支：`codex/work-submission-student-ui`
- 新增独立 `/teams/:teamId/work` 路由，并从报名终审通过的队伍详情进入。
- 完成草稿首次创建、再次进入恢复、作品文字保存、固定赛题/主题/自拟项目字段、视频和 Git 链接。
- 文件上传成功后立即关联当前草稿；替换、移除和下载均复用现有文件服务。
- 正式提交严格执行“有未保存修改时先保存 EP-039，再调用 EP-040”。
- 完成提交、截止前撤回、历史版本查看和基于撤回版本创建新草稿。
- 上传、移除、保存或正式提交期间统一锁定其他作品写操作；离开页面前对未保存内容进行确认。
- 历史版本详情展示统一主题、固定赛题、自拟项目、技术关键字和创新点等完整快照。
- 使用 PageHeader、PageState、StatusTag 和设计 token；完成 375、768、1024、1280 无页面溢出检查。
- 本阶段不包含教师/管理员作品只读页。

## 二十七、PR 4 实施记录

- 分支：`codex/work-submission-readonly-ui`
- 新增独立 `/teams/:teamId/work-history` 路由，从队伍详情进入正式版本只读页。
- 教师和管理员仅展示 `SUBMITTED / WITHDRAWN`；前端再次过滤 `DRAFT` 和其他队伍记录。
- 详情展示作品内容、赛道与内容模式、统一主题、固定赛题、自拟项目、链接、作品附件和完整快照。
- EP-036 增加可选 `team_id` 过滤，OpenAPI 与接口汇总升级到 `1.8.1`。
- 增加版本详情请求序号保护，避免连续查看时旧响应覆盖最后一次选择。
- 任一附件下载期间统一禁用全部附件按钮，避免静默忽略操作。
- 完成真实浏览器教师/管理员权限、草稿隔离、不可见详情、附件下载、空/错误/无权限和四宽度验收。
- PR：`#59`；合并提交：`e8c5cc3`。

## 二十八、最终验收与交付记录

最终验收基于公共基线 `feature/business-core@e8c5cc3`。

### 自动化结果

- 后端 `mvn clean test`：654 项，0 失败，0 错误，72 跳过。
- 启用 `RUN_WORK_SUBMISSION_MYSQL_TESTS=true` 后，作品 MySQL 约束测试 6 项全部通过。
- 前端 `pnpm run build`：`vue-tsc` 和 Vite 生产构建通过。
- `node scripts/validate-business-core.mjs`：103 operations、546 refs。
- `git diff --check`：通过。

### 真实环境闭环

使用隔离库 `contest_db_work_e2e`、真实 MySQL、Redis、SeaweedFS 和 Spring Boot：

- 队长完成三人队伍资料、选择教师并提交报名。
- 教师确认和管理员终审通过。
- 队长创建草稿、保存内容、上传并关联 ZIP 附件、正式提交。
- 草稿阶段教师和管理员列表均为 0，教师直接读取草稿返回 404。
- 正式提交后教师和管理员列表均返回 1 条，详情状态、附件数量一致。
- 教师附件下载成功，内容类型和响应字节正确。
- 学生作品工作区、教师只读详情和管理员只读列表均通过真实登录会话页面回归，无整页横向溢出。

### 证据位置

- PR 截图评论：`https://github.com/Carina2329/software-engineering/pull/59#issuecomment-7470113311`
- 公共基线真实页面截图：`D:\codex\se\work-submission-final-evidence`

### 数据库迁移状态

- 正式 `contest_db` 的旧作品记录已确认是 2026-11-08 的早期联调空壳数据：没有报名轮次，摘要和提交时间为空，唯一附件为 `README.md`。
- 执行清理前已完成完整数据库快照、旧行级 SQL 和旧文件对象备份，备份目录为 `D:\codex\se\contest-db-work-legacy-backup-20261108`。
- 旧 README 的 SHA-256 `5a19a27f...59fd016` 与数据库元数据一致，备份校验通过。
- 旧 `work_file`、`work_submission` 已在事务中清理，旧文件元数据已软删除，团队、成员和用户数据未删除。
- 正式 `contest_db` 已完成作品迁移和权限种子：四张作品表、11 条届次材料配置和作品权限均存在。
- Spring Boot 已切回 `contest_db`；学生、管理员真实登录以及作品材料配置、按队伍查询作品列表冒烟通过。
- 隔离库 `contest_db_work_e2e` 继续保留为完整业务闭环验收证据。

### 交付说明

- 报名终审通过后由队长创建草稿，队员不需要平台账号，也不能自行操作。
- 文件上传成功后由队长立即关联当前草稿；刷新后可继续编辑。
- 正式提交后当前版本锁定；修改前必须先撤回，重提会创建新报名轮次和对应作品版本。
- 教师和管理员只读正式提交及撤回版本，不能查看或下载草稿文件。
- 其他队伍、范围外作品和不可见详情统一返回不可见结果。
- 作品材料模式由管理员在届次配置中维护，支持 `DISABLED / OPTIONAL / REQUIRED`。
