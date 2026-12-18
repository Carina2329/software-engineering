# BIZ-WORK-REVIEW-SCORING-001 一人执行任务卡

任务名称：作品材料、盲评与评分闭环
执行方式：罗同学使用 AI 辅助独立完成
执行人：罗同学
状态：阶段 0～8 的代码与文档已完成、已合并并通过合并后回归；正式 `contest_db` cleanup 尚未执行，待部署窗口单独确认
外部前置任务：无
来源分支：

- 阶段 0～4：`codex/work-review-scoring`（已通过 PR #69、#70、#71、#73、#74 合并）
- 阶段 5A：`codex/work-review-stage5a`（PR #78）
- 阶段 5B：`codex/work-review-stage5b`（PR #81）
- 阶段 6A：`codex/work-review-stage6a`（PR #85）
- 阶段 6B：`codex/work-review-stage6b`（PR #86）
- 阶段 7：`codex/work-review-stage7-cleanup`（PR #103，合并提交 `e7dca9a1d7ac01e809b11a546ac76d02a085062c`）
- 阶段 8：在阶段 7 分支完成完整回归，随 PR #103 合并

目标分支：`develop`
冻结契约：`docs/business/business-core/work-review-scoring-contract.md`

## 1. 总体目标

完成动态作品材料、盲评、评审分配、评分、管理员进度结果和旧材料迁移闭环。本任务只按冻结契约实施，不重新讨论业务规则。

不实现：

- AI 评分或身份信息扫描。
- 自动分配、申诉、复核、公示或获奖。
- 新的届次状态机。
- RabbitMQ、Redis 抢占或其他新基础设施。

## 2. 开始条件

- 阶段 0～8 已完成并通过验证，等待集成人确认合并；本任务卡保留各阶段范围、验收项与交付记录。
- 开工前重新执行 `git fetch origin` 并核对最新 `develop`；不得把旧基线提交当作当前基线。
- 不把其他工作区未提交的 `docker/canal/entrypoint.sh` 带入任务。
- 本地 MySQL 8、SeaweedFS、后端、前端和校验脚本环境可用；数据库 cleanup 验证必须使用独立测试库。
- 开始前在最新 `develop` 上运行后端完整测试和前端生产构建，基线不通过时停止。
- 已知 `validate-work-review-scoring-stage0.mjs`、`validate-business-core.mjs` 因硬编码旧版本/接口数已经失败；该问题属于阶段 7 前置修复内容，不作为跳过清理前检查的理由。
- 完整阅读 `AGENTS.md`、冻结契约、本任务卡、OpenAPI、接口汇总、作品提交 SQL、阶段 1 至阶段 4 迁移/回填/清理脚本、`docs/db/data-persistence-overview.md` 和当前作品/评审代码。
- 阶段 7 只实施下方冻结的 6 项清理范围，不重新讨论业务规则，不增加新功能。

## 3. 修改授权

本任务明确授权修改：

- 与本任务直接相关的新增数据库脚本和权限种子。
- `docs/sql/2026-12-09-work-review-scoring-preflight.sql` 和 `docs/sql/2026-12-10-work-review-scoring-*.sql` 中为完成阶段 7 校验、回填、清理和交付所必需的修订。
- `docs/db/data-persistence-overview.md`
- `scripts/validate-work-review-scoring-stage0.mjs` 至 `stage4.mjs`、`scripts/validate-business-core.mjs` 及相关校验脚本。
- `docs/api/openapi-v1.json`
- `docs/api/接口汇总.md`
- `docs/business/business-core/CHANGELOG.md`
- 动态材料和评审相关的后端、前端文件，包括阶段 7 明确列出的旧组件、旧类型、旧实体字段和旧权限引用清理。
- `frontend/src/router/index.ts` 中必要的增量路由。
- `frontend/src/views/common/RoleHomePage.vue` 中管理员/评委真实任务入口的必要增量。
- `frontend/src/api/review.ts`、`frontend/src/types/review.ts` 和评审页面组件。
- 在 `EditionEditorPage.vue` 中仅挂载“作品材料”和“评分维度”内容面板及对应页签状态，不复制业务字段。
- 管理员信息架构基线建立的集中式角色导航配置或路由元数据中，与本任务页面真实可用时同步开放的导航项。

本任务不授权：

- 修改 `frontend/src/api/request.ts`、Auth Store、公共 Axios 实例。
- 修改认证、推荐、报名等无关业务。
- 新建第二套路由守卫、权限表或文件中心。
- 在 `EditionEditorPage.vue` 内继续堆叠材料、评分维度、评委分配和评审进度的业务字段；允许挂载独立内容面板，不允许复制表单和状态逻辑。
- 为“作品材料”或“评分维度”恢复独立顶层路由、独立页头、独立页签栏或独立返回按钮；旧地址只保留兼容重定向。
- 修改 `EditionWorkspaceHeader.vue`、`EditionWorkspaceTabs.vue`、`WorkspaceLayout.vue`、`AdminSectionLayout.vue`、导航构建逻辑或另建页面级公共导航；这些由管理员信息架构基线统一完成。
- 为阶段 5 页面另建一套颜色、卡片、按钮、间距和页头样式。
- 在页面尚未真实可用时提前开放导航项或提交占位路由。
- 删除作品、报名、文件、材料快照或评审业务数据。
- 删除冻结目标之外的数据库表，或在旧代码、旧后端实例仍可能访问旧列时先执行 cleanup。
- 通过弱化领域校验或删除历史归档来让过期校验脚本“通过”。

## 4. 阶段计划

阶段必须顺序执行。上一阶段停止条件未消除或结果未验证时，不进入下一阶段。

### 全部业务页面通用的用户体验与 AI 交付门禁

适用于阶段 5 和阶段 6 的所有新增、回修页面。以下要求是验收条件，不是建议：

- 编写页面或接接口前，先写清“谁进入本页、此刻想完成什么、页面唯一的主要操作是什么”。
- 一个页面只能有一个主标题和一个主要操作。公共工作区头已经提供标题、状态、返回和页签时，页签内容不得重复这些元素。
- 页面文案必须是用户业务语言。禁止向用户暴露 `版本号`、`material_version`、`payload`、`幂等`、`接口`、`权限码`、`快照字段`、`系统内部错误` 等开发视角内容，除非是恢复冲突所必需且已改写成用户能理解的话。
- 同一信息不得在标题、说明、状态条、卡片标题和空状态中重复表达。说明文字最多保留用户做决定所必需的内容。
- 状态和时间不得自相矛盾；不能同时出现“报名中”和“未开放或已结束”等冲突文案。无法判断时只显示客观日期或“未设置”。
- 每个错误提示必须说明“什么失败”和“下一步怎么办”；禁用操作必须说明原因，不能只放一个不可点击按钮。
- 所有内容区必须接入当前工作区视觉基线：深色品牌页头、白色页签栏、白色内容面、既有圆角、边框、阴影、按钮高度和字号。不得自行创建另一套卡片或背景。
- 必须实际打开页面，在 `375 / 768 / 1024 / 1280` 查看截图。自动化构建和接口测试通过不能替代人工查看截图。
- 交付前必须逐项自检：首屏是否能看懂当前范围；主操作是否明确；是否只有一个标题；文字是否重复或像开发文档；卡片是否统一为白色且对齐；按钮是否被截断或顶住边缘；表格是否过密；手机端是否完整可操作。
- PR 描述或验收评论必须附：用户任务、实际页面截图、自检中发现的问题、已修正内容、仍未解决的问题。缺少这些内容不得标记为“可验收”。

### 阶段 0：基线、契约和迁移预检

完成：

- 检查最新基线和现有未合并修改。
- 更新 OpenAPI 和接口汇总到本任务契约。
- 编写迁移预检脚本。
- 检查旧固定材料、URL、文件映射和已有评审数据。
- 记录基线测试结果。

预检发现未知 `file_type`、禁用材料下仍有文件或 URL、文件无法唯一映射、重复评审任务、无法回填评分或公共文件冲突时停止。

完成验证：

- OpenAPI 可解析，EP 编号唯一。
- 安全数据预检通过。
- 构造冲突数据时预检安全中止。
- 基线后端测试和前端构建结果已记录。

### 阶段 1：数据库和旧数据迁移

完成：

- 新增 `edition_work_config`、`edition_work_material`、`work_submission_material`。
- 改造 `work_file` 为动态材料文件映射。
- 补齐届次配置和历史作品材料快照。
- 回填旧四项材料、URL 和文件。
- 编写清理和回滚脚本。

完成验证：

- 每个届次只有一条配置。
- 旧材料和历史附件数量一致。
- URL 草稿允许为空。
- 动态材料类型约束正确。
- 迁移重复执行不重复生成数据。
- 清理脚本不会自动删除业务数据。

### 阶段 2：动态材料后端和作品接口

完成：

- EP-109～EP-111 改为动态材料。
- 首次草稿冻结材料配置，其他队伍仍可创建草稿。
- EP-037～EP-039 移除固定 URL 字段。
- EP-041 和 EP-112 按 `submission_material_id` 管理文件。
- EP-040 按动态材料校验正式提交。
- 所有学生作品写接口使用 `now < work_deadline`。
- 执行材料数量、文件数量、文件大小和作品总量上限。

完成验证：

- 三态材料、文件多文件和 URL 场景通过。
- 关闭材料不能提交。
- 选填材料允许为空。
- 必填材料未完成不能提交。
- 截止等号边界关闭写入。

### 阶段 3：评分维度、评审分配和事务

完成：

- 修复 `review_rubric` 软删除同名重建。
- 迁移 `score_range` 为固定 `0-100`。
- 增加维度和权重约束。
- 实现 EP-052～EP-054、EP-114。
- 实现 EP-115、EP-056、EP-116。
- 实现 EP-055 角色化任务列表。
- 第一次分配时冻结评分维度。
- 并发分配、任务唯一性、赛事范围、审计和幂等在同一事务。

完成验证：

- 1～10 个维度和权重合计校验。
- 首次分配后维度冻结。
- 首次 2～3 名、补分配最终不超 3 名。
- 管理员在评审完成前看不到个人评分。

### 阶段 4：评分、盲评和文件权限

完成：

- 扩展 `review_score` 维度和权重快照。
- EP-057 返回类型化盲评视图。
- EP-058 覆盖保存部分或全部评分。
- EP-059 校验全部有效维度后确认。
- `CANCELLED` 不计入完成数和平均分。
- 修改文件权限查询和 `FileAccessScopeMapper`。
- `ASSIGNED / GUIDED` 只允许 `BLIND_REVIEW`。
- 取消任务后立即不可读取详情和文件。

完成验证：

- `review_start` 前不能评分。
- `publish_start` 后只读。
- 清空评分后仍为 `IN_PROGRESS`。
- 猜中 `ADMIN_ONLY` 文件 ID 返回 `40404`。
- 文件查询不再依赖 `work_file.submission_id/file_type`。

### 前置公共任务：UX-ADMIN-IA-004

负责人：段欣懿，不属于罗的阶段 5 业务 PR。

目标：

- 公共顶部导航在管理员业务页面持续存在；当前基线为“首页、赛事配置、报名与队伍、组织与权限”，`作品与评审` 只在 5B 页面真实可用后开放；
- `组织与权限` 使用局部侧边栏；赛事配置和报名与队伍不显示单菜单空侧边栏；
- 届次配置统一为一个工作区：深色品牌页头、白色页签栏和五个页签，切换页签时页头、页签和左右边界保持不动；
- “作品材料”和“评分维度”使用同一工作区的查询参数页签，不恢复独立路由页面；
- 工作区内容统一使用白色内容面和既有按钮、卡片、间距和状态规范；
- 返回入口统一使用真实上级页面，不使用不可预测的历史后退；
- 移动端页签完整可访问，不隐藏功能，不出现整页横向溢出；
- 管理员深层页面提供清晰来源和返回路径，不依赖隐藏入口；
- 角色导航配置或路由元数据继续作为集中扩展点，业务页面不得自行创建第二套导航或视觉语言。

罗的阶段 5A 必须等待该前置提交合入 `codex/work-review-stage5a` 后，同步该分支并核对基线。罗不得自行修改 `EditionWorkspaceHeader.vue`、`EditionWorkspaceTabs.vue`、`WorkspaceLayout.vue`、`AdminSectionLayout.vue`、公共导航配置或建立页面级公共导航。

### 阶段 5：管理员赛事配置扩展与评审运行

前置：

- `UX-ADMIN-IA-004` 已合入阶段 5A 分支。
- 阶段 4 后端接口和迁移已经进入 `develop`。
- 本地阶段 4 SQL 已执行，真实管理员会话已完成接口冒烟。
- 对应子阶段页面原型已由段欣懿确认。

业务域边界：

- “赛事配置”负责作品材料和评分维度，是学生提交与后续评分的赛前规则。
- “作品与评审”负责作品查看、评委分配、评审进度、取消和结果，是作品截止后的运行工作。
- 两个域通过准备状态和跳转入口关联，不互相复制配置表单。

#### 阶段 5 共用：右抽屉约定

允许使用右抽屉的场景：

- 新增或编辑单项作品材料；
- 新增或编辑单项评分维度；
- 为单个作品分配评委；
- 查看单个评审任务详情。

不得使用右抽屉的场景：

- 整个届次配置；
- 材料列表或维度列表本身；
- 评审工作区或进度总览；
- 多步骤流程；
- 抽屉内再打开抽屉。

抽屉必须满足：

- 桌面普通宽度 480～560px，表格或字段较多时最多 720～760px；
- 手机端使用完整视口；
- 固定标题栏和底部操作栏，仅正文滚动；
- 有未保存修改时关闭需确认；
- 关闭后焦点返回触发按钮；
- 加载、错误、保存中、只读和冲突状态完整。

#### 阶段 5A：赛事配置工作区中的材料与维度页签

目标：

在已经统一的届次工作区中完成“作品材料”和“评分维度”两个页签。两者不是独立页面，不回退到旧版大表单，也不放入评审运行模块。

##### 5A.1 工作区入口

从“赛事配置”一级导航进入竞赛与届次列表，再进入单个届次工作区。页头下方的页签固定为：

```text
基础与名额
赛道与赛题
作品材料
评分维度
赛程节点
```

切换页签时只替换下方内容，深色品牌页头、白色页签栏和工作区左右边界保持不变。内容区使用统一白色面板；页签内容不得再次渲染标题、返回按钮或页签栏。“作品与评审”工作区只显示配置摘要和“查看/去配置”链接，不承载材料或维度编辑表单。

交付结构：

- 由 `EditionEditorPage.vue` 持有当前届次、页头、页签、返回和未保存切换保护；
- 材料与维度分别作为无路由内容面板挂载到对应页签，只消费父级传入的竞赛、届次和权限；
- 删除独立页面路由记录；旧独立地址只能兼容重定向到同一工作区查询地址；
- 面板命名使用 `EditionMaterialsPanel.vue`、`EditionRubricsPanel.vue`，避免被理解为独立页面。

##### 5A.2 动态作品材料配置

页面：

```text
/admin/contests/:contestId/editions?edition_id=:editionId&tab=materials
```

完成：

- 将固定四项材料改为 0～20 项动态材料列表；
- 每行展示名称、`FILE / URL`、`DISABLED / OPTIONAL / REQUIRED`、`BLIND_REVIEW / ADMIN_ONLY`、排序和冻结状态；
- 新增和编辑单项材料使用右抽屉；
- 抽屉中的“应用修改”只更新当前页面的本地材料列表，材料页底部使用一次 EP-111 整体保存 `material_version` 和完整材料数组；
- 不允许每个抽屉绕过页面未保存状态单独提交整组材料；
- 删除操作使用确认对话框；
- 冻结后全部只读；
- 保存使用 EP-111，读取使用 EP-110；
- 材料编辑权限仍使用 `edition:update`；
- 无权限时页面只读，不能显示可编辑假按钮。

`EditionEditorPage.vue` 不复制材料配置字段；材料内容面板作为同一届次工作区的“作品材料”页签内容嵌入。旧独立地址保留兼容重定向，但不得继续作为新入口。

##### 5A.3 评分维度配置

页面：

```text
/admin/contests/:contestId/editions?edition_id=:editionId&tab=rubrics
```

完成：

- 1～10 个维度的紧凑列表；
- 名称、说明、权重、分值范围和步长；
- 新增和编辑单项维度使用右抽屉；
- 删除使用独立确认；
- 显示权重合计及距 100% 的差额；
- 首次成功分配评委后冻结；
- 冻结后只读；
- 读取使用 EP-052，新增使用 EP-053，修改使用 EP-054，删除使用 EP-114；
- 权限分别使用 `review:rubric:list/create/update/delete`。

`EditionEditorPage.vue` 不复制评分维度字段；评分维度内容面板作为同一届次工作区的“评分维度”页签内容嵌入。旧独立地址保留兼容重定向，但不得继续作为新入口。

##### 5A.4 完成验证

- 材料和维度只在赛事配置域存在一个编辑入口；
- 作品材料和评分维度不存在独立页面路由，页头、页签和返回只由届次工作区提供一个；
- 动态材料支持 0～20 项；
- 评分维度支持 1～10 项；
- 材料和维度冻结后不能编辑；
- 单项抽屉没有未保存丢失、焦点丢失或嵌套抽屉；
- `EditionEditorPage.vue` 不再内嵌重复的新配置表单；
- 范围管理员只能操作授权范围内届次；
- 材料与维度内容区使用统一白色面板，不出现透明卡片、独立背景或第二套按钮规范；
- 页面通过“全部业务页面通用的用户体验与 AI 交付门禁”；
- 375、768、1024、1280 无横向溢出；
- 截图、构建和加载、空、错误、只读、冲突状态齐全。

#### 阶段 5B：作品与评审运行工作台

目标：

在“作品与评审”模块完成作品截止后的评审运行，不编辑材料和维度。

##### 5B.1 评审工作区入口

页面：`/admin/reviews`

管理员选择竞赛届次后查看准备状态：

```text
材料配置：已完成   [查看配置]
评分维度：待配置   [去配置]
评委分配：未开始   [进入]
评审进度：0 / 12   [查看]
```

- 材料和维度链接进入阶段 5A 的赛事配置页面；
- 工作区不展开材料或维度表单；
- 进入页面按需使用 EP-110、EP-052 和 EP-117 汇总状态；
- 根据当前权限只请求可读取的数据并隐藏无权限的配置链接，不能因为缺少某个子权限让整个工作区报错；
- 部分权限下仍能查看有权限的步骤，并对其他步骤显示“无权限查看”而不是 403 白屏。
- 只有本页和路由真实可用后，才通过公共壳扩展点开放管理员“作品与评审”入口。

##### 5B.2 评委分配

页面：`/admin/reviews/:editionId/assignments`

完成：

- 按作品展示评分截止后的有效作品；
- 首次分配 2～3 名评委；
- 补分配最多 3 名；
- 只使用 EP-115 返回的无冲突评委；
- 单个作品分配使用右抽屉；
- 同一作品不能重复分配同一评委；
- 显示已分配、已确认和待处理数量；
- 保存中禁止重复操作，失败后保留筛选和选择；
- 使用 EP-056 分配、EP-115 查询可分配评委。

##### 5B.3 评审进度、取消和结果

页面：`/admin/reviews/:editionId/progress`

完成：

- 查看每个作品的评委任务；
- 使用 `PENDING / IN_PROGRESS / SUBMITTED / CANCELLED` 状态，界面将 `SUBMITTED` 显示为“已确认”；
- 展示已完成数和完成比例；
- 取消历史和有效任务分开；
- 取消填写原因并使用 `version` 防并发；
- 支持补分配；
- 全部有效任务确认后才显示个人评分和平均分；
- 使用 EP-116 取消、EP-117 获取进度和结果；
- 进度和结果权限分别使用 `review:progress:view`、`review:result:view`。

##### 5B.4 完成验证

- 工作区只展示配置状态和跳转，不复制配置表单；
- 冲突评委不出现在可选列表；
- 保存中禁止重复提交；
- 未全部确认时不展示平均分；
- 取消历史和有效任务不混淆；
- 筛选、分页和返回路径保留；
- 使用真实管理员账号完成“查看配置 → 分配评委 → 查看进度”的闭环；
- 375、768、1024、1280 无横向溢出；
- 页面使用管理员信息架构基线的顶部导航和局部侧边栏。

#### 阶段 5 PR 拆分

```text
阶段 5A：管理员届次工作区中的作品材料与评分维度页签
阶段 5B：作品与评审中的分配、取消、进度与结果
```

阶段 5A 验收通过后再开始阶段 5B。`UX-ADMIN-IA-004` 由段欣懿负责并先合入 `codex/work-review-stage5a`；该基线提交属于前置条件，不计入罗的业务完成度，罗不得回退或另建替代结构。

### 阶段 6：评委评分工作台与教师材料查看

前置：

- 阶段 5 已通过；
- 继续基于最新 UX 公共基线；
- 复用阶段 5 已确认的评审状态文案、返回路径和组件规则。

阶段 6 拆分为：

```text
阶段 6A：评委评分核心闭环
阶段 6B：教师作品材料可见范围
```

#### 6A.1 评委导航与首页

评委公共导航从：

```text
首页
```

调整为：

```text
首页、评审任务
```

规则：

- 仅对拥有 `review:assignment:list` 的评委显示；
- 没有任务时导航仍保留，进入后显示真实空状态；
- 评委不出现竞赛中心、学生作品或管理员入口；
- `/reviews/:assignmentId` 页面中“评审任务”保持高亮；
- 评委首页将“评审任务入口暂未开放”改为真实待办、最近截止时间和继续评分入口。
- 评委“评审任务”导航通过公共壳扩展点开放，不修改 `WorkspaceLayout.vue`。

#### 6A.2 评审任务列表

页面：`/reviews`

列表展示：

- 竞赛及届次；
- 匿名作品标题或编号；
- 已完成维度和总维度数；
- 任务状态；
- 评分截止时间；
- 开始评分、继续评分或查看结果。

支持待处理、评分中、已确认、已取消状态，以及加载、空、错误和重试。第一版不做复杂搜索；如接口支持，再提供状态和关键词筛选。

#### 6A.3 盲评详情和评分

页面：`/reviews/:assignmentId`

页面包含：

- 评分任务和截止信息；
- 盲评材料；
- 评分维度表单；
- 部分保存和最终确认。

材料区：

- 只使用 EP-057 返回的盲评材料；
- 不调用队伍详情补齐作者、学校、成员或指导教师；
- 不显示原始文件存放路径；
- 文件可下载，匿名链接可打开；
- 材料名称过长允许换行。

评分区：

- 按服务端维度和范围渲染；
- 支持部分保存、清空重填；
- 显示已评维度数量；
- 不自行计算权威总分；
- 全部必填维度完成后才允许最终确认；
- 确认前二次确认；
- 确认后只读；
- 有未保存修改时离开页面需提示；
- 保存和确认防重复提交并处理版本冲突；
- 截止后只读，取消任务后立即不可处理。

阶段 6A 只使用 EP-055、EP-057、EP-058、EP-059，不接入管理员分配、进度或结果写操作。

返回路径：

- 评分详情返回 `/reviews`；
- 评审任务列表返回 `/`；
- 从任务列表进入详情时保留筛选条件和分页，返回后不重置；
- 已确认任务从详情返回列表后仍可在“已完成”状态查看。

#### 6B 教师作品材料查看

教师继续从指导队伍详情进入作品，不增加“评审任务”导航。需要：

- 只展示允许教师查看的材料；
- 不展示 `ADMIN_ONLY` 材料；
- 不展示学生草稿；
- 已提交和已撤回版本保持只读；
- 文件下载权限继续由后端兜底；
- 只调整现有作品页面的材料展示，不新做第二套教师作品页。

#### 阶段 6 PR 拆分

```text
阶段 6A：评委任务列表、盲评详情和评分确认
阶段 6B：教师作品材料可见范围
```

#### 阶段 6 完成验证

- 评委只能看到本人任务；
- 评委看不到队伍、成员、教师、学校和原始文件名；
- 任务取消后立即不可见或不可处理；
- 部分评分保存后刷新可恢复；
- 未填完不能确认；
- 确认后不可修改；
- 截止后只读；
- 学生不能进入评委页面；
- 教师只可查看 `BLIND_REVIEW`；
- 375、768、1024、1280、1440、1920 无横向溢出；
- 使用真实评委账号完成“加载任务 → 保存 → 确认”闭环。

### 阶段 7：旧模型清理

前置：

- 阶段 0～6 已完成并合并。
- 开工前重新同步最新 `origin/develop`，并从最新基线创建 `codex/work-review-stage7-cleanup`。
- 最新 `develop` 上的前端生产构建和后端完整测试通过。
- 真实数据库验证只在备份后的独立 MySQL 8 测试库执行，不连接正式数据库。

#### 7.1 冻结清理清单（6 项）

1. **前端旧材料类型按文件区分清理**
   - 删除废弃组件 `frontend/src/components/contest/WorkMaterialPolicyEditor.vue`。
   - 删除 `frontend/src/api/contest.ts` 中只服务该旧组件的 `getEditionWorkPolicyForManage`、`updateEditionWorkPolicy`。
   - 删除 `frontend/src/types/contest.ts` 中的 `EditionWorkPolicy`、`EditionWorkPolicyUpdateRequest` 和 `WORK_MATERIAL_MODE_OPTIONS`。
   - 保留 `frontend/src/types/review.ts` 的 `WORK_MATERIAL_MODE_OPTIONS`，它服务于正式动态材料页面。
   - 保留 `frontend/src/types/contest.ts` 的 `WorkMaterialMode`，因为 `frontend/src/types/work.ts` 仍依赖它。

2. **数据库文档区分当前态、目标态和不同统计口径**
   - `OpenAPI x-database-tables`：清理前为 32；删除 `edition_work_policy` 及其对应实体后为 31。
   - `docs/db/data-persistence-overview.md` 不再把历史 `uk_work_file_type(submission_id, file_type)` 描述为清理后的有效结构，也不能同时把 `edition_work_policy` 写成现存表和已删除。
   - 实际物理表数量必须等隔离 MySQL 8 执行 cleanup 后通过 `information_schema.tables` 现场核对并回填文档，不按旧口径推算。
   - 文档中分别说明“物理表数量”和“OpenAPI 有效表数量”的统计来源、统计时间和清理前后状态。

3. **历史 URL 回填增加 cleanup 前独立校验**
   - 保留 cleanup 脚本现有的动态材料映射和快照完整性检查。
   - 执行 cleanup 前独立核对历史 `work_submission.demo_video_url`、`git_repo_url` 是否完整迁移到对应的动态 URL 材料快照，覆盖非空值、对应关系及内容一致性。
   - 该校验是 cleanup 前置门禁，不得仅凭 `work_file` 映射检查通过就删除旧列。

4. **开工前重新同步主线并重跑基线**
   - 正式开工前执行 `git fetch origin` 核对最新 `develop`，从最新基线创建或同步阶段 7 工作分支。
   - 在最新 `develop` 上重新运行前端生产构建、后端完整测试和适用校验脚本。
   - 当前已知主线已包含 PR #101 的 Redis 字典缓存，但不得把该提交号当作后续最新基线。

5. **固定清理执行顺序**
   - 先清理旧代码、旧实体映射和旧前端组件，确保运行时不再访问旧模型。
   - 确认所有旧后端实例已经下线，不再读写旧字段。
   - 备份数据库。
   - 在隔离 MySQL 8 测试库执行预检和最后一次幂等回填。
   - 执行独立的历史 URL 完整性校验。
   - 执行 cleanup，验证 `submission_material_id NOT NULL`、旧列旧表已移除且业务行未被删除。
   - 启动清理后的新后端，验证动态材料、学生作品、教师只读、管理员查看、文件下载和评审回归。
   - 严禁旧实体或旧实例仍可能访问旧列时先删除数据库列。

6. **清理过期校验脚本中的全局基线硬编码**
   - 当前契约校验脚本统一校验当前 OpenAPI 版本、接口数和清理后的有效表数量，不再写死已过期的历史数字。
   - 阶段 0、阶段 1 等历史阶段脚本只校验本阶段负责的领域契约，不再把旧版本、旧接口总数或旧表总数作为当前全局门禁。
   - 移除硬编码或改为读取统一维护的当前基线，不在多个脚本中分别维护同一组全局数字。

#### 7.2 具体代码清理范围

后端直接删除的旧代码：

- `EditionWorkPolicyDO.java`、`EditionWorkPolicyMapper.java`：只绑定旧 `edition_work_policy` 表，当前没有业务注入或调用。
- `WorkFileType.java`：旧固定文件类型枚举，当前零引用。
- `WorkFileDO.submissionId`、`WorkFileDO.fileType`：只保留旧实体字段，活跃业务读写使用 `submissionMaterialId`、`fileId`、`sortNo` 等新字段。
- `WorkSubmissionDO.demoVideoUrl`、`WorkSubmissionDO.gitRepoUrl`：当前无活跃读写调用。

后端必须保留的现行实现：

- `EditionWorkPolicyController`、`EditionWorkPolicyService`、`EditionWorkPolicyServiceImpl`、相关 DTO/VO 仍承载 EP-109～EP-111。
- 当前实现实际读写 `edition_work_config`、`edition_work_material`，不能按 `Policy` 名称误删。
- `/editions/{edition_id}/work-policy` 与 `/editions/{edition_id}/work-policy/manage` 仍是冻结的动态材料接口路径。
- 已通过 `EditionMaterialsPanel`、`EditionRubricsPanel` 及相关组件挂载的正式页面保留；不再恢复旧内嵌表单或旧入口。

前端必须保留的现行实现：

- `frontend/src/api/review.ts` 的 `getEditionWorkPolicyConfig`、`saveEditionWorkPolicyConfig`。
- `frontend/src/types/review.ts` 的 `EditionWorkPolicyConfig`、`WorkMaterialMode`、`WORK_MATERIAL_MODE_OPTIONS`。
- `EditionMaterialsPanel.vue`、`MaterialEditorDrawer.vue`、`EditionRubricsPanel.vue` 等正式动态材料与评分维度页面。

清理完成后确认当前代码、当前 OpenAPI 和当前 SQL 中不再存在：

```text
edition_work_policy
demo_video_url
git_repo_url
work_file.file_type
work_file.submission_id
```

历史归档允许保留旧编号和旧定义。

#### 7.3 数据库 cleanup 目标与保留项

数据库 DDL 目标：

- 将 `work_file.submission_material_id` 收紧为 `NOT NULL`。
- 删除 `work_file.submission_id`、`work_file.file_type`、旧 `uk_work_file_type` 和 `chk_work_file_type`。
- 删除 `work_submission.demo_video_url`、`work_submission.git_repo_url`。
- 删除 `edition_work_policy` 表。
- 保留全部作品、报名、动态材料快照、文件元数据和评审业务行，不执行 `DELETE` 或 `TRUNCATE`。

在隔离 MySQL 8 测试库中必须覆盖：

- 最新基线下的 preflight、最后一次幂等 backfill 和 cleanup 实跑。
- 所有 `work_file` 均有有效的动态材料快照映射，且不存在旧 `submission_id` 冲突。
- 历史 URL 与动态 URL 快照对应关系和内容一致。
- cleanup 成功路径和冲突中止路径均可验证。
- cleanup 后动态材料读取、作品提交、教师只读、管理员查看、文件下载和评审接口正常。
- 清理后通过 `information_schema.tables` 核对实际物理表数量，并核对 OpenAPI `x-database-tables = 31`。

历史 migration、rollback 和 rollout 说明：

- `2026-12-09-work-review-scoring-preflight.sql`、阶段 1 `foundation/backfill` 依赖旧表和旧列，只能在 cleanup 前使用。
- 阶段 1 `rollback.sql` 依赖旧列存在；cleanup 执行后不能再依靠它回退，应按数据库备份恢复或前向修复处理。
- 历史 migration 脚本作为审计和迁移历史保留；运行手册必须说明 cleanup 是兼容窗口终点，cleanup 后不能再执行旧 backfill。

#### 7.4 校验脚本修复与验证

清理前先修复以下脚本，使其能在当前 `develop` 上通过：

- `scripts/validate-work-review-scoring-stage0.mjs`：当前写死 `1.9.1 / 109`；当前 OpenAPI 为 `1.11.2 / 105`。
- `scripts/validate-work-review-scoring-stage1.mjs`：当前写死 `x-database-tables = 32`；cleanup 后应为 31，同时保留对 cleanup 删除旧表、旧列的专项检查。
- `scripts/validate-business-core.mjs`：当前写死 `1.9.1 / 109 / 32`，统一改为当前基线校验。
- 阶段 0～4 其他适用校验脚本、相关说明、任务卡和交付文档中的版本、接口数、表数量口径同步更新。

校验脚本修复只处理验证口径，不等于执行代码或数据库 cleanup。

#### 7.5 完成验证与留证

- 最新 `develop` 基线测试和构建结果已记录。
- 旧代码清理后再次运行前端构建和后端完整测试。
- 隔离 MySQL 8 的 preflight、回填、URL 校验、cleanup 成功路径和冲突中止路径结果已记录；记录实际命令、退出码和结果。
- 清理后重新运行阶段 0～4、business-core 等适用校验脚本，全部通过。
- 数据库文档、OpenAPI 表数量和实际 `information_schema` 结果一致。
- 不留下任何未备份、未验证或为通过检查而弱化的清理项。

### 阶段 8：完整回归和 PR

前置：

- 阶段 7 清理、文档更新和校验脚本修复已完成。
- 清理后的代码和 SQL 已在隔离 MySQL 8 测试库验证通过。

执行：

- `mvn -B clean test`
- `corepack pnpm run build`
- 阶段 0～4、business-core 等适用校验脚本
- 隔离 MySQL 8 的 preflight、回填、URL 校验、cleanup 成功与冲突中止验证
- 清理后动态材料、学生作品、教师只读、管理员查看、文件下载和评审接口冒烟
- `git diff --check`
- 受影响页面和接口的真实冒烟验证

提交 Ready PR，包含：

- 分支和 HEAD。
- 修改文件清单。
- 旧代码、旧实体字段、旧前端类型和旧后端实例清理说明。
- 迁移、回填、历史 URL 校验、cleanup 成功和冲突中止结果。
- cleanup 后数据库实际结构、`information_schema` 物理表数量和 OpenAPI `x-database-tables` 核对结果。
- 构建、测试和校验脚本的实际命令、退出码和结果。
- 受影响页面、文件下载和评审接口冒烟证据。
- 使用的 EP 编号。
- 未解决风险。

未经集成人确认，不直接合并。

## 5. 停止条件

出现以下情况立即停止并交段欣懿处理：

- 最新 `develop` 同步后构建、测试或领域校验无法通过，且无法判定为已知的过期脚本硬编码问题。
- 旧数据预检失败、动态材料映射不完整、旧 `submission_id` 冲突或历史 URL 无法完整对应。
- 无法完成数据库备份，或无法在隔离 MySQL 8 测试库执行验证。
- 旧后端实例仍在线，或当前代码仍会读写待删除的旧字段。
- cleanup 需要删除、猜测或清空任何业务数据，或需要删除冻结目标之外的数据库表。
- cleanup 结果没有保持 `submission_material_id NOT NULL`、旧列旧表清理完成和业务行数量不变。
- 校验脚本仍依赖过期版本/接口数/表数硬编码，或只能通过弱化领域检查才能通过。
- OpenAPI、数据库文档和隔离环境 `information_schema` 结果无法统一。
- 清理后动态材料、作品、文件下载或评审接口出现回归。
- 需要修改冻结业务规则或扩大为新的功能范围。

## 6. 最终交付记录

阶段 0～8 的代码与文档已完成、已合并，并在合并后 `develop@e7dca9a` 上完成回归：

1. 本任务卡已合入 `develop`。
2. 已重新同步最新 `origin/develop`，创建 `codex/work-review-stage7-cleanup`。
3. 已修复阶段 0、阶段 1 和 business-core 等过期校验脚本，使其在 cleanup 前通过当前基线。
4. 已完成阶段 7 的旧代码、旧实体字段、旧前端组件和旧类型清理，并完成构建与后端完整测试。
5. 已按冻结顺序完成旧实例下线确认、备份、预检、最后一次幂等回填、历史 URL 独立校验和隔离 MySQL 8 cleanup。
6. 已验证 cleanup 结果、业务行保留、新接口和受影响页面；已更新数据库文档、OpenAPI 有效表数量并重跑适用校验脚本。
7. 阶段 8 已完成完整回归；PR #103 已合并到 `develop`，合并提交为 `e7dca9a1d7ac01e809b11a546ac76d02a085062c`。
8. 合并后已在 `develop@e7dca9a` 上重新运行：前端生产构建通过（2497 modules），后端完整测试 915 项、0 失败、0 错误、105 跳过，阶段 0、1、2、3、4、7 和 business-core 校验全部通过。

本任务内的正式 `contest_db` cleanup 尚未执行。后续如清理正式库，仍须由集成人单独确认维护窗口，完成旧实例下线确认和正式库备份后，按 preflight → 最后一次幂等 backfill → 独立历史 URL 校验 → cleanup → 新接口回归的顺序执行。
