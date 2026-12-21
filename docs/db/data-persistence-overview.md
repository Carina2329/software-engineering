# 数据持久化与数据库设计说明（指标 11 / 指标 9 核查）

> 依据：`docs/sql/` 下的迁移与种子脚本、`backend/src/main/java/com/campus/contest` 下的实体与 Mapper 接口。
> 本文区分两种表数量口径：
> - **OpenAPI 有效表数量**：`openapi-v1.json` 的 `x-database-tables`。阶段 7 cleanup 前为 32，删除旧 `edition_work_policy` 及其实体后为 **31**；2026-12-19 移除的 4 张未使用占位表原本不计入该口径，因此仍为 31；AI 规则与报名助手新增 5 张表后当前为 **36**。
> - **MySQL 物理表数量**：必须查询目标库的 `information_schema.tables`。2026-12-19 在独立 MySQL 8 测试库 `contest_stage7_cleanup_it_20261219` 实测：cleanup 前 38 张，cleanup 成功后 **37 张**；随后执行 `2026-12-19-remove-unused-placeholder-tables.sql` 删除 4 张空占位表后为 **33 张**；再执行 `2026-12-16-ai-assistant-foundation.sql` 新增 AI 助手 5 张表后为 **38 张**。该结果只代表此次核对的隔离库，不按旧文档或脚本数量推算其他环境。
> 适用对象：答辩/验收时解释“项目搭建与数据持久化”指标 9、11、12 的数据库设计；本文只做设计与核查说明，不替代迁移脚本。

## 1. 整体表清单（2026-12-19 占位表清理后 33 张，加 AI 助手 5 张共 38 张物理表，按业务域分组）

> 说明：`deleted` 列表示表是否带逻辑删除字段；“快照/冗余/索引/外键”只列代表性设计，完整定义以 `docs/sql/` 为准。

### 1.1 认证与权限（8 张）

| 表 | 职责 | 代表性设计 |
| --- | --- | --- |
| `organization` | 组织/学校主档（学校、学院等） | 多租户前置表；`deleted` + `version`；`org_type`、`status` 区分学校与启用状态 |
| `sys_user` | 登录账号与个人档案 | 逻辑删除；`(school_id, student_no)` 唯一索引；学校审核状态字段；乐观锁 `version` |
| `sys_role` | 角色定义（ADMIN/STUDENT/TEACHER/REVIEWER 及自定义角色） | `role_code` 全局唯一索引；逻辑删除；`data_scope` 数据范围 |
| `sys_user_role` | 用户-角色-范围授权关系 | `deleted` + `status` + 有效期；`upsertBaseRole` 走 `ON DUPLICATE KEY UPDATE` 恢复/新增基础角色；范围授权与基础角色并存 |
| `sys_menu` | 菜单与权限点 | `perms` 编码与 `@PreAuthorize` 共用一套；逻辑删除 |
| `sys_role_menu` | 角色-菜单/权限点授权 | 无 `deleted` 列（物理维护关系），唯一键 `(role_id, menu_id)` 防重复授权 |
| `sys_dict_type` | 字典类型（如竞赛分类、省份） | 逻辑删除；`dict_code` 唯一 |
| `sys_dict_item` | 字典项 | 逻辑删除；`(dict_type_id, item_value)` 组织字典项 |

### 1.2 竞赛（5 张）

| 表 | 职责 | 代表性设计 |
| --- | --- | --- |
| `contest` | 竞赛主档 | 逻辑删除；`category` 学科分类（`sys_dict_item` 引用）；`level`、`school_id`、`province_code` 支持校/省/国三级 |
| `contest_edition` | 竞赛届次（报名/评审/发布配置） | 逻辑删除；`publish_start` 控制评审排名开放；`topic_mode` 等赛题模式字段在赛道迁移后保留兼容 |
| `contest_milestone` | 届次关键时间节点 | 逻辑删除；`edition_id` + 时间节点 |
| `contest_track` | 届次下的赛道、内容模式、赛道名额 | 逻辑删除；生成列唯一索引 `uk_track_default_edition(active_default_edition_id)` 保证每届只有一个隐藏默认赛道；`uk_track_visible_name(edition_id, active_visible_track_name)` 仅对启用且可见赛道做名称唯一；`occupied_count` 配合 `CHECK occupied_count <= max_teams` 做原子名额控制 |
| `contest_topic` | 赛道下的固定赛题 | 逻辑删除；`fk_topic_track` 外键关联 `contest_track.id`；生成列唯一索引 `uk_topic_track_code(track_id, active_track_topic_code)` 仅对启用赛题保证编码唯一；cleanup 脚本在断言通过后删除旧列（`edition_id` 等），业务读写统一以 `track_id` 为准 |

### 1.3 队伍报名（7 张）

| 表 | 职责 | 代表性设计 |
| --- | --- | --- |
| `team` | 队伍主表 | 逻辑删除；`current_registration_id` 指向当前/最近报名轮次（`fk_team_current_registration`）；`status` CHECK 限制 0～5；`uk_team_edition_name`、`uk_team_code` 唯一键 |
| `team_member` | 队伍成员 | 逻辑删除；成员姓名/学校/学号冗余快照 `member_name`/`school_id`/`student_no`；生成列 `active_edition_id`/`active_school_id`/`active_student_no`/`active_leader_team_id` 实现“仅活跃成员”的学号唯一与队长唯一 |
| `team_registration` | 队长代办制报名轮次、审核结果与历史快照 | 逻辑删除；`members_snapshot` JSON + CHECK（数量 1～5）；`eligibility_snapshot`、`quota_snapshot`；赛道迁移后新增 `track_id`、`track_name_snapshot`、`track_quota_limited_snapshot`、`track_max_teams_snapshot`、`track_quota_held` 五个快照字段；`uk_registration_team_round(team_id, round_no)` 唯一；`idx_registration_edition_track` 支撑届次+赛道查询 |
| `team_registration_attachment` | 报名材料与文件元数据关联 | 无 `deleted` 列；唯一键 `(registration_id, file_id)`；**当前报名流程未接入的关系表（见第 4 节）** |
| `team_teacher_application` | 队伍与指导教师申请/确认 | 逻辑删除；状态 + 唯一关系约束 |
| `edition_school_quota` | 届次-学校报名名额与占用计数 | 逻辑删除 + 恢复（`updateMaxTeams` 会将 `deleted` 置回 0）；`used_teams` 原子增减，`softDeleteIfUnused` 仅允许 `used_teams = 0` 时删除 |
| `edition_entry_grant` | 届次参赛名额/准入授权 | 逻辑删除；`SELECT ... FOR UPDATE` 行锁更新 |

### 1.4 作品评审（含作品材料与文件，12 张）

| 表 | 职责 | 代表性设计 |
| --- | --- | --- |
| `work_submission` | 作品提交主表（版本化） | 逻辑删除；`version_no` 版本号，`uk_submission_version(team_id, version_no)` 防止重复版本；`idx_submission_edition_status` 支撑届次+状态查询 |
| `work_file` | 作品动态材料与文件关联（物理维护关系） | 无 `deleted` 列；阶段 7 cleanup 后 `submission_material_id BIGINT NOT NULL`，旧 `submission_id/file_type`、`uk_work_file_type` 与 `chk_work_file_type` 已移除；唯一键 `uk_work_file_material_file(submission_material_id, file_id)`，普通索引 `idx_work_file_submission_material`；删除采用物理删除或重建关联，查询时联表 `file.deleted = 0` 并经过 `work_submission_material` |
| `edition_work_config` | 届次评审配置（每届一份） | 无 `deleted` 列；`edition_id` 查询 `LIMIT 1`，更新走 `FOR UPDATE` |
| `work_content_lock` | 作品内容编辑锁（每报名一份） | 无 `deleted` 列；`registration_id` 唯一并 `FOR UPDATE` 锁行，避免同一报名并发编辑作品 |
| `edition_work_material` | 届次作品材料项配置 | 逻辑删除；按 `config_id` 关联届次配置并保留排序、类型、模式、可见性和限制；关闭材料项用 `deleted = 1` 保留历史 |
| `work_submission_material` | 作品提交中各材料项的版本/内容 | 逻辑删除；按 `submission_id`、`edition_material_id` 查询；保存材料名称、类型、模式、可见性、顺序及 URL 内容快照 |
| `review_rubric` | 评审评分维度/细则 | 逻辑删除；按 `edition_id` 查询 |
| `review_assignment` | 评审任务分配 | 逻辑删除；状态机字段；`FOR UPDATE` 行锁；`idx` 按评审人/届次/作品查询 |
| `review_score` | 评审评分明细 | 逻辑删除；评分维度调整时允许恢复已删行（`selectAllByAssignmentId` 故意包含已删行，见第 3 节） |
| `file` / `upload_task` / `file_chunk` | 文件元数据、分片上传任务、分片记录 | 有 `deleted` 列但**不使用 MyBatis-Plus `@TableLogic`**，由 `FileServiceImpl`/`UploadServiceImpl` 手动维护 `deleted` 并在查询中显式过滤，配合 `sha256` 秒传去重 |

### 1.5 日志（1 张）

| 表 | 职责 | 代表性设计 |
| --- | --- | --- |
| `sys_oper_log` | 操作审计日志（登录、RBAC、档案修改、赛道变更、评审排名导出、文件访问等） | 逻辑删除；`result` 整型结果码（`2026-12-16-sys-oper-log-result-int-and-index.sql` 调整）；按模块/操作人/时间建立查询索引；导出审计与业务写在同一事务中（失败回滚不留成功日志） |

### 1.6 AI 规则与报名助手（5 张）

| 表 | 职责 | 代表性设计 |
| --- | --- | --- |
| `knowledge_doc` | 知识库文档元数据（标题、版本、状态、生效窗口、scope） | 版本化发布：`DRAFT/READY/PUBLISHED/ARCHIVED`，切别名成功后才置 `PUBLISHED`；逻辑删除 |
| `knowledge_chunk` | 文档切片（正文、章节路径、向量、归属 doc） | 只检索 `PUBLISHED` 且在生效窗口内的 chunk；staging 索引在切换前不可检索 |
| `ai_message` | 会话消息（问题与回答、引用、事实快照、`trace_id`） | 用户原文落库前脱敏手机号/邮箱/长数字；30 天保留期，每日 03:30（Asia/Shanghai）清理 |
| `ai_call_log` | 单次调用观测（模型、token、首字节/总耗时、工具与检索摘要、守卫结果、状态、错误码） | 不存 prompt 与回答原文；90 天保留期；是 EP-128 调用明细的唯一只读来源 |
| `ai_feedback` | 回答反馈（`UP`/`DOWN` + 原因） | 关联 `ai_message` 的 `ASSISTANT` 消息，重复提交更新原记录 |

### 1.7 已移除的未使用占位表

2026-12-19 对当前后端、前端、测试、接口和权限引用进行复核，确认以下 4 张初始领域占位表没有实体、Mapper、Service、Controller 或实际调用：

- `ai_precheck`
- `ai_precheck_report`
- `result_publication`
- `appeal`

新库建表脚本 `2026-11-08-contest-db-base.sql` 已不再创建这 4 张表；已有旧库使用 `2026-12-19-remove-unused-placeholder-tables.sql` 清理。迁移先确认 4 张表全部为空，再删除表；任一张非空都会以 SQLSTATE `45000` 中止。历史兼容表 `team_registration_attachment` 不在清理范围内。

## 2. 代表性持久化设计

### 2.1 快照与冗余

- **成员快照**：`team_registration.members_snapshot`（JSON，CHECK 限制 1～5 人）在提交时固化成员姓名、学校、学号，后续成员变动不影响历史报名与评审排名展示；`team_member` 同时冗余 `member_name`、`school_id`、`student_no`，用生成列唯一索引保证“同届同校学号唯一”，避免查账号表才能唯一约束。
- **名额快照**：`team_registration.quota_snapshot` 与赛道迁移新增的 `track_name_snapshot` / `track_quota_limited_snapshot` / `track_max_teams_snapshot` 固化报名时的学校与赛道名额口径；即使后续管理员修改名额上限，历史报名仍能解释当时是否占名额、占了多少。
- **计数冗余**：`contest_track.occupied_count` 与 `edition_school_quota.used_teams` 是带原子更新（`UPDATE ... SET occupied_count = occupied_count + 1 WHERE ...`）的计数器，配合 `CHECK` 约束与事务行锁避免并发超卖；真实占用以 `team_registration.track_quota_held` / `quota_held` 为准，计数与明细在同一事务中增减。

### 2.2 索引 / 生成列 / 约束 / 外键

- **生成列实现“活跃行唯一”**：`contest_track`、`contest_topic`、`team_member` 均使用 `GENERATED ALWAYS AS (... CASE WHEN deleted = 0 AND status = 1 THEN ... ELSE NULL END) STORED` + 唯一索引。MySQL 唯一索引允许多个 `NULL`，因此已停用/已删除的历史行不会阻塞新行，同时活跃行仍被数据库强约束。
- **CHECK 约束**：赛道名额上下限（`occupied_count >= 0`、`occupied_count <= max_teams`）、报名状态枚举、`quota_held IN (0,1)`、`members_snapshot` 人数范围等均由数据库兜底，代码校验是第一道、CHECK 是最后一道。
- **外键**：赛道迁移新增 `fk_topic_track`（`contest_topic.track_id -> contest_track.id`），报名表新增 `fk_team_current_registration`（`team.current_registration_id -> team_registration.id`）；其余跨表关联按项目约定由 Service 层“先校验再写入”并在事务内加行锁，避免大量跨模块外键导致迁移与分库受限。
- **逻辑删除语义**：业务表统一 `deleted`（0/1）+ `deleted_at` + `version`；MyBatis-Plus 实体加 `@TableLogic` 后 BaseMapper 查询自动追加 `deleted = 0`，自定义 `@Select` / `@Update` 必须手写 `deleted = 0`；`version` 配合 `OptimisticLockerInnerInterceptor` 做乐观锁，涉及并发名额/轮次时叠加 `SELECT ... FOR UPDATE` 行锁。

### 2.3 事务取舍说明（指标 12）

- 评审成绩排名导出流程 `ReviewRankingServiceImpl.export()` 使用 `TransactionTemplate` 显式开启事务：排名查询、Excel 生成、导出审计（`REVIEW_RANKING_EXPORT`）在同一事务内提交/回滚，确保“审计失败则不出文件、导出失败不留成功日志”；代价是 Excel 生成期间持有数据库连接，导出为低频管理动作，暂不改为异步。
- 单条查询接口 `ranking()` 使用 `@Transactional(readOnly = true)`，仅读一致性快照、不写库。
- 赛道更新/创建同样使用 `TransactionTemplate` + 行锁 + 乐观锁，而不是整个项目统一嵌套 `@Transactional`；其他模块按各自事务边界使用 `@Transactional` 或编程式事务，并非“整个项目不用 `@Transactional`”。

### 2.4 赛道迁移脚本怎么讲（指标 11 答辩口径）

`docs/sql/2026-11-29-contest-track-content-*.sql` 按“五步法”组织：

1. **preflight（只读断言）**：检查前置表、旧 `topic_mode` 非法值、旧赛题无法映射、旧 `max_teams`/`chosen_count` 脏数据、`team.topic_id` 遗留选择、`team_topic_application` 存量审核行；任一命中即 `SIGNAL SQLSTATE '45000'` 中止，保证迁移前可发现问题且不破坏数据。
2. **foundation（兼容新增）**：新建 `contest_track` 表、`contest_topic` 补 `track_id`/`topic_code`/`topic_description`/`status`/`sort_order`、`team_registration` 补 5 个赛道快照字段；为每个届次生成隐藏默认赛道并回填旧赛题（含已逻辑删除赛题）；再加 `UNIQUE KEY`、`FOREIGN KEY`、`CHECK` 与生成列唯一索引。
3. **backfill**：为存量届次补齐默认赛道与历史报名快照，并带断言确认无遗漏。
4. **cleanup（先断言后删旧列）**：确认所有数据已映射后，删除旧权限点、`contest_topic` 旧字段、`contest_edition` 旧模式字段与 `team.topic_id`，避免长期双写。
5. **rollback**：可回滚脚本，但检测到已有新赛道/报名数据时中止，避免回滚覆盖线上数据。

### 2.5 作品材料旧模型清理口径

`docs/sql/2026-12-10-work-review-scoring-*.sql` 与 `docs/sql/2026-12-19-work-review-scoring-legacy-url-integrity.sql` 的阶段 7 顺序固定为：

1. 先完成旧代码、旧实体字段和旧前端固定材料组件清理，并确认旧后端实例全部下线。
2. 备份数据库后，在隔离 MySQL 8 测试库执行 `2026-12-09-work-review-scoring-preflight.sql`。
3. 执行最后一次幂等 `backfill`，确认重复执行不新增配置/快照、不重置版本。
4. 执行独立的旧 URL 完整性校验：非空 `work_submission.demo_video_url` 必须对应同作品版本的动态 URL 材料快照（`sort_no=3`），非空 `git_repo_url` 必须对应 `sort_no=4`，类型与内容按 TRIM 后区分大小写一致；不一致时 SQLSTATE `45000` 中止。
5. 执行 cleanup：将 `work_file.submission_material_id` 收紧为 `NOT NULL`，删除 `work_file.submission_id/file_type`、旧索引和旧检查约束、`work_submission.demo_video_url/git_repo_url` 及 `edition_work_policy`；不删除作品、动态材料快照、文件或评审业务行。
6. 启动清理后的新后端，验证动态材料、学生作品、教师只读、管理员查看、文件下载和评审回归。

cleanup 是旧模型兼容窗口的终点。`backfill`、旧 URL 校验和阶段 1 `rollback` 只适用于 cleanup 前；cleanup 后旧列和旧表已移除，不得再执行旧 backfill，回退需依赖备份恢复或前向修复。

## 3. MyBatis 逻辑删除核查（指标 9）

核查范围：45 个 `@Mapper` 接口（全部注解 SQL，无 Mapper XML）+ Service 中的 `LambdaQueryWrapper`/`LambdaUpdateWrapper` 实体查询。

### 3.1 `@TableLogic` 覆盖情况

- 占位表清理后，业务表共 28 张含 `deleted` 列；对应实体中 25 个标记 `@TableLogic`（如 `ContestTrackDO`、`ContestTopicDO`、`SysUserDO`、`SysRoleDO`、`TeamRegistrationDO`、`WorkSubmissionDO` 等）。
- 3 个实体有 `deleted` 字段但**故意不加 `@TableLogic`**：`FileDO`、`UploadTaskDO`、`FileChunkDO`。原因：上传/文件生命周期需要显式把 `deleted` 置 1、筛选时显式判断 `deleted == 0`（`FileServiceImpl`、`UploadServiceImpl`、`FileAccessGuardImpl` 均已显式处理），且 `file` 的秒传查询需要按 `deleted = 0` 精确控制；不加 `@TableLogic` 保持现有显式语义，不批量修改。
- `ScopeGrantDO` 是 `sys_user_role` 的只读查询投影（不是独立表实体），无 `@TableLogic` 属预期。
- `sys_role_menu`、`work_file`、`team_registration_attachment`、`edition_work_config`、`work_content_lock` 表本身无 `deleted` 列，物理维护；旧 `edition_work_policy` 已在阶段 7 cleanup 删除。

### 3.2 自定义 SQL 逐条核查结果

- 赛道/赛题：`ContestTrackMapper`、`ContestTopicMapper` 所有查询均手写 `deleted = 0`；`ContestAccessSqlProvider` 查询 `contest`/`contest_edition` 也带 `deleted = 0`。
- 报名/队伍：`TeamMapper`、`TeamMemberMapper`、`TeamRegistrationMapper`、`TeamTeacherApplicationMapper`、`RegistrationSupportMapper`、`EditionEntryGrantMapper` 的查询/更新均带 `deleted = 0`（`RegistrationSupportMapper` 的 `updateQuotaSnapshot` 等已带）。
- 评审/导出：`ReviewAssignmentMapper`、`ReviewRubricMapper`、`ReviewScoreMapper.selectActiveByAssignmentId`、`ReviewRankingMapper`、`AvailableReviewerMapper`、`WorkSubmissionMapper`、`WorkFileMapper`、`WorkSubmissionMaterialMapper`、`FileAccessScopeMapper` 查询均显式过滤 `deleted = 0`。
- 系统/仪表盘：`DashboardMapper`、`RoleAssignmentMapper`、`SchoolAffiliationMapper`、`RecommendationCandidateMapper`、`AvailableTeacherMapper`、`OrganizationScopeMapper`、`SysDictItemMapper`、`SysDictTypeMapper` 均过滤 `deleted = 0`。

### 3.3 故意绕过逻辑删除的查询（已在代码注释说明原因）

| 位置 | 为什么不加 `deleted = 0` |
| --- | --- |
| `SysUserMapper#countByStudentNoExcluding`、`#countByStudentNoInSchoolExcluding` | 数据库唯一索引 `uk_sys_user_school_student(school_id, student_no)` 包含逻辑删除账号，必须绕过 `@TableLogic` 才能与唯一约束一致（原有注释已说明） |
| `TeamRegistrationMapper#selectMaxRoundNo` | 软删除的历史报名仍占用轮次号，重新报名必须顺延，避免 `uk_registration_team_round` 冲突（已补注释） |
| `ReviewScoreMapper#selectAllByAssignmentId`、`#selectAllByAssignmentIdForUpdate` | 评分维度调整后需要恢复/锁定历史评分行，与只查活跃行的 `selectActiveByAssignmentId` 区分（已补注释） |
| `RegistrationSupportMapper#incrementQuota`、`#decrementQuota` | `quotaId` 来自同一事务内已按 `deleted = 0` 校验并加锁的有效名额行，按主键原子增减占用数（已补注释） |
| `EditionSchoolQuotaMapper#selectByEditionForUpdate` | 重新配置学校名额时需要读取已软删除但 `used_teams = 0` 的旧行以原地恢复；调用方 `EditionServiceImpl` 在内存中按 `deleted` 区分处理（已补注释） |

### 3.4 已知注意点（本次只记录，不改语义）

- `sys_role.role_code` 的唯一索引 `uk_sys_role_role_code(role_code)` 不含 `deleted`，而 `RoleServiceImpl.existsRoleCode` 走 `@TableLogic` 自动过滤 `deleted = 0`。当前 RBAC 没有“删除角色”接口，正常流程不会产生逻辑删除角色，因此不冲突；若后续新增删除角色接口，需要与学号同理处理（原生 SQL 统计全部行，或把唯一索引改为只约束活跃行）。
- `team` 的 `uk_team_edition_name`/`uk_team_code` 也是全局唯一（不含 `deleted`），当前队伍无删除接口/逻辑删除由状态字段表达，暂不冲突；新增删除能力时需同步评估。
- 阶段 7 已删除旧 `EditionWorkPolicyDO`、`EditionWorkPolicyMapper` 和固定文件类型枚举 `WorkFileType`，并移除 `WorkFileDO` / `WorkSubmissionDO` 的旧字段映射；当前 `EditionWorkPolicyServiceImpl` 只读写 `edition_work_config`、`edition_work_material` 与 `work_submission_material`，保留 `Policy` 命名仅因既有接口契约。

## 4. 表与代码引用关系的核对方法（含已知未接入表）

思路：以数据库实际元数据为基准，与后端代码/SQL 中的表名引用交叉比对，而不是只看建表脚本。

> **口径说明（答辩注意）**：2026-12-19 清理后仍有 1 张历史兼容表 `team_registration_attachment` 当前没有业务流程写入，因此不能表述为“所有物理表都在当前业务中活跃”。清理后的 33 张物理表加 AI 助手 5 张共 **38 张**，其中 37 张能在当前代码中找到实体或 Mapper 引用；4 张未使用占位表已从当前建表和旧库清理脚本中移除。OpenAPI 有效表为 36 张（31 + AI 5），这是契约元数据口径；与物理表 38 张、`@TableName` 命中的表数不可混用。

1. **从数据库导出表清单**（阶段 7 与占位表清理后为 33 张，AI 助手 5 张接入后为 38 张；其他环境以该库实时查询为准）：

   ```sql
   SELECT table_name
     FROM information_schema.tables
    WHERE table_schema = DATABASE()
      AND table_type = 'BASE TABLE'
    ORDER BY table_name;
   ```

2. **与实体对照**：扫描 `backend/src/main/java` 中 `@TableName("...")`，阶段 7 清理后命中 32 个表名（含 `sys_user_role` 的只读投影），AI 助手 5 张表接入后为 **37 个**；OpenAPI `x-database-tables` 为 36（31 + AI 5）。再扫描 Mapper 注解 SQL / `LambdaQueryWrapper` 中出现的表名，确认没有实体覆盖的表。
3. **反向核对未命中表**：对“有建表、当前无实体/Mapper 引用”的表逐个人工分类，清理后仅剩 1 张：
   - **历史兼容关系表（1 张）**：`team_registration_attachment` 是报名记录与附件文件的关联表，当前报名材料实际通过作品文件链路（`work_file`/`file`）维护，报名流程未写入该表。它仍被当前契约标记为历史兼容保留，不纳入本次占位表清理；后续要么在报名附件功能中接入，要么在单独确认历史兼容边界后再评估删除。
   - **已清理占位表（4 张）**：`ai_precheck`、`ai_precheck_report`、`result_publication`、`appeal` 已确认无代码和业务调用；新库不再创建，旧库仅在 4 张表全部为空时由 `2026-12-19-remove-unused-placeholder-tables.sql` 删除。
4. **对表内字段/索引做同样核对**：用 `information_schema.columns` 对比实体字段，用 `SHOW INDEX FROM <table>` 对比建表脚本，确保迁移脚本确实落到库（特别是生成列唯一索引、CHECK 约束、外键）。
