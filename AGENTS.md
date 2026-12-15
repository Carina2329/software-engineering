# 项目 AI 协作约束

本文件适用于本仓库的全部开发与评审工作。认证、RBAC 和高并发保护已于 PR #12 合并到 `develop`，当前进入多学校赛事平台的业务核心开发。

## 开发前必须阅读

开始任何实现前，阅读：

- `AGENTS.md`
- `docs/business/business-core/contract.md` 和当前阶段任务卡（如适用）
- `docs/api/openapi-v1.json` 中对应的接口定义
- 前端实现或整改还必须阅读 `docs/frontend/前端UX实现与视觉验收规范-v1.0.md`、`docs/frontend/后续业务页面整改执行清单-v1.0.md` 和 `docs/frontend/ux-baseline-v1.md`
- 历史页面审计和旧版前端规范只用于追溯，不作为新页面的直接执行依据
- 修改认证或高并发路径时，阅读 `docs/auth-rbac/contract.md` 和对应任务卡

如任务涉及数据库，只能阅读：

- `docs/db/contest-selection-delta-v0.3.md`
- `docs/business/business-core/team-registration-contract.md`
- `docs/sql/2026-11-15-business-core-foundation.sql`
- `docs/sql/2026-11-24-team-registration-foundation.sql`
- 认证相关任务继续阅读 `docs/db/rbac-auth-delta.md` 和 `docs/sql/2026-11-03-rbac-auth-foundation.sql`

这些文件是事实源。不要在任务卡、代码注释或另一份文档中复制一套接口字段或数据库定义。

业务公共契约版本记录见 `docs/business/business-core/CHANGELOG.md`；认证与高并发记录见 `docs/auth-rbac/CHANGELOG.md`。

## 认证与高并发冻结范围

以下能力已经合并为正式基线：

- 用户名密码和邮箱 OTP 两种登录；
- 服务端图片人机验证码；
- Spring Mail 与 Mailpit 邮件 OTP；
- 注册、找回密码、退出和会话续期；
- BCrypt 密码哈希；
- Spring Security 认证；
- 短期 Access JWT；
- Refresh Token 与 Redis 可吊销会话；
- 现有表上的 RBAC；
- 用户角色和角色权限变更后的会话撤销；
- 垂直越权与水平越权防护。
- 登录、图片验证码和邮件 OTP 的限流与并发保护；
- 认证邮件 OTP 的 RabbitMQ 异步发送（全项目唯一允许的 MQ 场景）。

除认证邮件 OTP 异步发送外，禁止扩展短信登录、第三方登录、SSO、多因素认证、新的权限表或 Outbox。消息队列仅允许两类场景：认证邮件 OTP 使用 RabbitMQ；学生行为事件流使用 Kafka。其他业务不得自行接入 MQ。

## 当前业务开放范围

当前开放以下基础与业务闭环，真实组员认领和段欣懿确认后才能生成正式任务卡：

- 组织与范围权限：学校、省级/国家级主办方、用户学校归属、范围角色。
- 个人档案：学生姓名、学校、学号、学院、专业、年级；教师姓名、学校、学院、职称。
- 竞赛与届次：竞赛系列、具体比赛实例、主办组织、级别、可见范围、赛程、固定/范围人数、教师指导上限、发布和查看。
- 报名组织：队长代办制契约、后端、前端和真实联调已完成并进入公共基线。
- 赛道与内容配置：正式任务 `BIZ-CONTEST-TRACK-CONTENT-001` 已冻结，由一名组员使用 AI 辅助在三天内完成赛道、四种内容模式、固定赛题、报名赛道和双名额事务；作品模块只冻结衔接契约，不纳入本任务实现。
- 作品提交：正式任务 `BIZ-WORK-SUBMISSION-001` 已冻结，由段欣懿独立负责草稿持久化、作品版本、材料配置、文件关联、正式提交、撤回重提、教师和管理员只读查看；AI 预审不属于本任务。
- 作品材料、盲评与评分：正式任务 `BIZ-WORK-REVIEW-SCORING-001` 已冻结，由罗同学按 `docs/business/business-core/tasks/2026-12-08-work-review-scoring.md` 分阶段独立完成；后端可先推进，前端阶段必须等待段欣懿完成并合并 UX 收口基线。
- 评审成绩排名导出：正式任务 `BIZ-REVIEW-RESULT-EXPORT-001` 已冻结，由一名组员使用 AI 辅助独立完成；后端可按 `docs/business/business-core/tasks/2026-12-15-review-result-export.md` 先实施，前端必须等待罗同学的管理员评审工作台合并后再接入现有“作品与评审”工作区。不实现成绩发布、评奖、申诉或导出历史。
- 实时推荐：基于真实竞赛分类的相似竞赛推荐，包含竞赛学科分类、行为事件流、实时特征和竞赛中心推荐区；契约与任务卡冻结后由真实组员认领。

本阶段仍不实现独立选题审核、固定赛题队伍名额、AI 作品预审、原创性初检、公示、通知或静态空壳页面。作品提交只按 `BIZ-WORK-SUBMISSION-001` 冻结范围实现，作品材料、盲评与评分只按 `BIZ-WORK-REVIEW-SCORING-001` 冻结范围实施，评审成绩排名导出只按 `BIZ-REVIEW-RESULT-EXPORT-001` 冻结范围实施。报名组织只按已冻结的队长代办制契约开发，不恢复邀请制。

## 公共文件边界

以下文件由段欣懿统一维护。其他成员不得直接修改；若需要变更，应在任务结果中说明原因、期望改动和影响，由段欣懿处理：

- `backend/pom.xml`
- `backend/src/main/resources/application.yml`
- `backend/src/main/resources/application-dev.yml`
- `backend/src/main/java/com/campus/contest/common/Result.java`
- `backend/src/main/java/com/campus/contest/common/BizException.java`
- `backend/src/main/java/com/campus/contest/common/GlobalExceptionHandler.java`
- `backend/src/main/java/com/campus/contest/config/CorsConfig.java`
- `docs/api/openapi-v1.json`
- `docs/api/接口汇总.md`
- `docs/api/archive/`
- `docs/business/business-core/`
- `docs/db/multitenant-foundation-v0.1.md`
- `docs/sql/2026-11-18-multitenant-foundation.sql`
- `docs/sql/2026-11-18-multitenant-rollback.sql`
- `docs/sql/2026-11-18-multitenant-permissions-seed.sql`
- `docs/sql/2026-11-18-multitenant-dev-seed.sql`
- `docs/sql/2026-11-19-cn-province-dictionary-seed.sql`
- `docs/db/contest-selection-delta-v0.2.md`
- `docs/db/contest-selection-delta-v0.3.md`
- `docs/AI学科竞赛系统-功能需求说明书-V0.5.md`
- `docs/AI学科竞赛系统-功能需求说明书-V0.6.md`
- `docs/AI学科竞赛系统-前后端工程规划与命名规范-V0.4.md`
- `docs/AI学科竞赛系统-前后端工程规划与命名规范-V0.5.md`
- `docs/business/business-core/team-registration-contract.md`
- `docs/auth-rbac/contract.md`
- `docs/auth-rbac/team-plan.md`
- `docs/db/rbac-auth-delta.md`
- `docs/sql/` 下的公共数据库脚本
- 根目录 `AGENTS.md`

前端公共骨架由段欣懿指定的当前任务卡负责人维护：

- `frontend/src/api/request.ts`
- `frontend/src/router/index.ts`
- `frontend/src/stores/auth.ts`
- `frontend/src/main.ts`
- `frontend/src/App.vue`

任何业务成员不得创建第二套 Axios 实例、Auth Store、Token 持久化或路由守卫。

`BIZ-CONTEST-TRACK-CONTENT-001` 的执行人在 `codex/contest-track-content` 分支中，经当前任务卡明确授权，可以修改与本任务直接相关的 OpenAPI、接口汇总、业务契约、CHANGELOG、公共 SQL 和权限种子；最终仍须由集成人完成冲突处理、回归和公共分支合并。

`BIZ-WORK-REVIEW-SCORING-001` 的执行人在 `codex/work-review-scoring` 分支中，经冻结任务卡明确授权，可以修改与本任务直接相关的 OpenAPI、接口汇总、业务契约、CHANGELOG、公共 SQL、权限种子和必要的前端路由；最终仍须由段欣懿完成冲突处理、回归和公共分支合并。

`BIZ-REVIEW-RESULT-EXPORT-001` 的执行人在后端分支中，经冻结任务卡明确授权，可以修改与本任务直接相关的 OpenAPI、接口汇总、CHANGELOG、评审模块后端代码和测试，并可在 `backend/pom.xml` 中仅新增固定版本 `org.apache.poi:poi-ooxml:5.4.1`；不得新增或修改业务表，不得新建 Excel 生成库替代依赖。前端阶段必须在管理员评审工作台合并后，以现有“作品与评审”工作区文件为基线接入，只允许在既有导航扩展点追加真实可用入口；最终仍须由集成人完成冲突处理、回归和公共分支合并。

## 认证与授权约束

- 认证和授权必须使用 Spring Security，不手写一套拦截器替代。
- `/api/v1/auth/login` 只能有同学 1 维护的统一入口。同学 2 只提供验证码和邮箱 OTP 能力。
- 用户角色、角色权限或数据范围发生变化后，必须调用同学 1 提供的统一会话撤销能力。
- 不得在同学 2、3 的业务代码中另写一套 Redis 会话撤销。
- Access JWT 只能包含 `sub`、`sid`、`iat`、`exp`、`iss` 等非敏感字段，不得包含密码、邮箱、角色、权限或其他敏感业务数据。
- 后端权限必须通过 Spring Security 和 `@PreAuthorize` 校验。前端隐藏菜单和按钮仅用于界面展示。
- 带资源 ID 的查询必须校验资源归属，不能只凭 ID 返回数据。

## 安全约束

- 密码仅使用 BCrypt 哈希保存，不得明文保存或返回。
- 图片验证码、邮件 OTP、会话 ID 和 Refresh Token 使用 `java.security.SecureRandom`。
- 图片验证码和邮件 OTP 只能一次性使用，并遵守 `contract.md` 中的次数、时效和限流规则。
- 重新发送邮件 OTP 后，旧 challenge 和旧 OTP 必须失效。
- 密码、邮件 OTP、Access JWT、Refresh Token 不得进入 URL、普通日志或错误响应。
- 种子数据只保存 BCrypt 哈希。
- JWT 密钥只能通过环境变量或外部配置提供，不得硬编码或提交 Git。
- Refresh 和 Logout 等自动携带 Cookie 的路径使用 Spring Security CSRF 防护。
- 生产环境使用 HTTPS、HSTS、安全 Cookie 和受限 CORS；本地 HTTP 只用于开发。

## 数据库约束

- 认证与高并发冻结范围继续不新增表。
- 多组织业务基线允许新增 `organization` 表，并在现有表上增加组织范围和可见性字段。
- 继续使用 `sys_user`、`sys_role`、`sys_user_role`、`sys_menu`、`sys_role_menu`、`sys_oper_log`。
- `sys_menu` 是目录、菜单、按钮和 API 权限的统一资源树。
- 不得新增 `sys_permission_resource` 或 `sys_role_permission`。
- 报名组织只使用 `team`、`team_member`、`team_registration`、`team_registration_attachment`、`team_teacher_application`、`edition_entry_grant` 和 `edition_school_quota`。
- 赛道与内容配置只使用 `contest_track`、`contest_topic`，并通过 `team_registration` 保存报名赛道快照；固定赛题不单独占用队伍名额。
- 作品提交只使用 `work_submission`、`work_file`、`edition_work_policy`、`work_content_lock` 和现有 `file`，复用 SeaweedFS 与统一文件权限，不新增第二套文件中心。
- 作品材料、盲评与评分允许使用 `edition_work_config`、`edition_work_material`、`work_submission_material`，并复用现有 `work_file`、`review_rubric`、`review_assignment`、`review_score`、`file` 和 `sys_oper_log`；不新增重复文件映射表或第二套评审任务表。
- 评审成绩排名导出不新增或修改业务表，只读取 `work_submission`、`team`、`team_registration`、`review_assignment`、`contest_edition`、`organization`，并复用 `sys_oper_log` 记录成功导出审计；不建立导出历史、导出批次或文件存储表。
- 学校名额和教师容量使用 MySQL 事务与约束，不使用 Redis 抢占。
- 不创建 `team_invitation`，不实现队员账号、邀请或申请入队。
- 图片验证码、邮件 OTP、会话、Refresh Token、幂等记录和限流保存在 Redis。
- MySQL 事务不包含 Redis。数据库事务提交后再撤销 Redis 会话；撤销失败不得报告完全成功。

## 高并发基础设施边界

- Nginx 只对登录、图片验证码、邮件 OTP 和找回密码申请等敏感认证路径做 IP 限流与连接限制；不得对普通页面、普通业务 API、文件上传或下载设置相同的低额度限制。
- Nginx 直接返回 429 时必须保持 `code=40001`、HTTP 429、统一响应结构和真实展开的 `$request_id` trace_id。
- Redis 用于限流计数、验证码、OTP challenge、当前 challenge 索引和邮件投递状态。
- Redis 不可用时必须停止安全校验流程，返回 HTTP 503 和业务码 `50003`，不得绕过验证码或限流。
- RabbitMQ 只用于认证邮件 OTP 异步发送，采用至少一次投递、手动 ACK、有限重试和死信队列；不得声称 exactly-once。
- RabbitMQ 不可用只影响新邮件 OTP 任务的受理，不得影响用户名密码登录、已有 OTP 的 Redis 校验或 RBAC。
- RabbitMQ 消息不得记录到普通日志，OTP 不得进入 URL 或错误响应。
- Kafka 只用于学生行为事件流，采用 best-effort 上报，允许极少量丢失或重复，不保证 exactly-once；不得用于认证、邮件或其他业务。
- Kafka 不可用只影响行为上报受理与实时偏好更新，不得影响竞赛详情浏览、普通接口、报名或 RBAC。

## 公共接口规范

- 路径统一以 `/api/v1` 为前缀。
- 使用统一响应 `code`、`message`、`data`、`trace_id`。
- 业务错误码必须是数字并沿用现有 HTTP 状态映射。
- 限流返回 HTTP 429 和业务码 `40001`。
- 邮件 OTP 异步发送返回 HTTP 202 时只表示任务已受理，不表示邮件已经送达。
- `50001` 专指 AI 服务不可用；`50002` 专指对象存储不可用。
- `50003` 表示认证链路依赖暂不可用，包括 Redis、幂等或认证邮件队列，HTTP 503，可重试。
- `50004` 表示推荐行为事件流依赖暂不可用，包括 Kafka 发送失败，HTTP 503，可重试。
- 服务端必须做参数校验。
- 适用的写接口使用 `Idempotency-Key`。
- 更新接口使用 `version` 乐观锁。
- 角色变更、角色授权和用户角色分配必须写审计日志，但不得记录敏感数据。
- 业务时间统一按 `Asia/Shanghai` 解释。
- 普通用户不得看到草稿届次；归档届次只读。
- 学生和教师必须关联学校；学号在同一学校内唯一，用户名和邮箱仍全平台唯一。
- 管理员权限必须同时校验角色和数据范围，不能只凭全局角色访问全部数据。
- 比赛实例必须校验主办组织、级别、学校/省份范围和可见范围。

## 审计一致性

- 个人档案、组织和范围授权、比赛配置与发布、赛程节点等关键成功写操作，必须把业务修改与 `sys_oper_log` 写入放在同一数据库事务中。
- 队伍成员、报名提交/撤回、教师确认、管理员终审、资格名单和学校名额的关键成功写操作，同样必须与审计同事务。
- 审计写入失败必须回滚业务事务并返回错误，不得报告完全成功。
- 被拒绝请求的审计可以 best-effort。
- 认证高频失败事件继续使用现有审计策略，不在本轮强制事务范围。

公共基础现已提供统一 `trace_id`、数字错误码映射、六张系统表的 Entity/Mapper、权限快照、审计和幂等服务。
同学 1、2、3 使用这些公共能力，不再各自创建同名数据访问或审计逻辑。

公共 `Result`、异常处理、Mapper 和公共配置仍由段欣懿统一维护。

## 编码与目录规范

- 后端包根路径为 `backend/src/main/java/com/campus/contest/`。
- 后端模块内部按 Controller、Service、Mapper、Entity、DTO、VO 分层。
- 前端页面按角色或公共用途放在 `frontend/src/views/` 下。
- Vue 使用 `<script setup lang="ts">`，业务代码不得使用 `any`。
- 页面请求必须通过 `frontend/src/api/request.ts`。
- 不修改与本任务无关的文件。
- 不创建另一个项目、演示副本或独立后端。

## 完成要求

提交前必须实际运行相应构建或测试，并在任务结果中提供：

1. 分支名和提交哈希；
2. 修改文件清单；
3. 实际运行命令与结果；
4. 接口响应或测试截图；
5. 使用的公共接口和 EP 编号；
6. 未解决问题及需要段欣懿协调的事项。

只有 AI 生成的代码、没有实际运行，不算完成。

遇到以下情况立即停止并询问段欣懿：

- 需要修改 OpenAPI、公共 SQL、公共错误码或权限编码；
- 需要修改 `pom.xml` 或环境配置；但 `BIZ-REVIEW-RESULT-EXPORT-001` 任务卡明确授权的 `poi-ooxml:5.4.1` 除外；
- 找不到其他同学应提供的公共能力；
- 发现接口字段、数据库字段或权限模型冲突；
- 需要新增表、登录方式、外部服务，或引入超出本文件冻结范围的基础设施。
