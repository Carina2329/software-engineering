# 2026-12-20 全流程功能验收记录

## 给测试汇总的四项确认

1. 被测提交为 `dc321fc2ee4acf8457019a46546378cd05406922`。当前 `origin/develop` 为 `a2692185ccebde29a13d10619a812d1f14654934`（PR #119），经剥除注释和空白后的 70 个变更文件对比确认：该提交只增加代码注释，没有业务行为变化。本次全流程功能验收结论对应 `dc321fc`，同样适用于 `a269218` 的业务行为。
2. 本测试分支没有业务代码改动。本 PR 仅包含 `docs/testing/2026-12-20-full-flow-acceptance/` 下的验收文档和脱敏截图，不涉及业务代码，不需要按代码改动单独复审。
3. 验收记录和脱敏证据保存在 `docs/testing/2026-12-20-full-flow-acceptance/`。
4. 状态汇总：
   - 全流程功能验收：通过（主链路，无阻断性问题）
   - 前端 Vitest：通过（6 个测试文件、31 个测试全部通过，已归档终端输出和 JUnit 报告）
   - JMeter 最终性能：已准备运行入口和机器配置记录，原始 JTL / HTML 报告待实际执行后归档
   - JaCoCo 覆盖率：无最终报告（`backend/pom.xml` 未配置 JaCoCo）
   - Docker 最终部署验收：待完成，等待部署分支修复并重新导出最终离线包后在隔离环境补跑

## 1. 基线信息

- 验收日期：2026-12-20（Asia/Shanghai）
- 被测提交：`dc321fc2ee4acf8457019a46546378cd05406922`
  - 提交说明：`Merge pull request #118: 收口平台运行总览文案并清理无入口旧页面`
- 当时 `develop`：`dc321fc2ee4acf8457019a46546378cd05406922`
- 当前 `origin/develop`：`a2692185ccebde29a13d10619a812d1f14654934`（PR #119，仅注释变更，无业务行为变化）
- 验收分支：`test/full-flow-acceptance`
- 业务代码改动：无
- 测试环境：本机 Windows 开发环境，前后端本地运行；使用独立测试库 `contest_full_flow_20261220_001`
- 数据安全：未操作共享库 `contest_db`；临时测试库已删除；本文档不记录真实 Token、Cookie、密码或密钥

## 2. 总体结论

全流程主链功能验收通过，无阻断性问题。

为在独立测试库中快速覆盖后续阶段时间，验收期间仅在临时测试库中模拟了作品截止、评审中、公示中阶段时间；未修改共享数据库，未提交测试数据。

## 3. 通过项

1. 管理员登录、JWT、Redis 会话、刷新、退出与 RBAC 权限校验
2. 管理员创建、修改竞赛，测试库落库与 `sys_oper_log` 审计
3. 发布第 5 个届次（四川省软件设计大赛 / 2026年四川省软件设计赛）
4. 学生端创建 3 人队伍、保存成员、选择指导教师并提交报名
5. 教师确认报名
6. 管理员终审通过报名
7. 学生创建作品草稿、保存动态材料、正式提交作品
8. 教师查看正式提交的作品版本 V1
9. 管理员配置 3 个评分维度，权重 40 / 30 / 30，合计 100
10. 管理员分配 2 名评委
11. 两名评委分别完成评分并提交
12. 管理员查看评审进度：2 / 2 已确认
13. 管理员查看成绩排名：第 1 名，最终平均分 76.00

## 4. 关键结果

- 团队状态：`team.status = 3`（APPROVED）
- 报名状态：`team_registration.status = APPROVED`
- 作品状态：`work_submission.status = 1`（SUBMITTED）
- 评委 A（`student_b`）：总分 `81.00`
- 评委 B（`reviewer_test`）：总分 `71.00`
- 最终平均分：`(81.00 + 71.00) / 2 = 76.00`
- 排名：第 1 名
- 测试结束后已执行 `DROP DATABASE contest_full_flow_20261220_001`，并用 `SHOW DATABASES LIKE` 确认已删除

## 5. 验收发现与建议

1. **新库迁移补齐**：仅按当前基础建库流程初始化时，发布届次会因缺少 `edition_work_config` 导致 500。需要补齐 `2026-12-10-work-review-scoring-foundation.sql`、`backfill`、`stage3`、`stage3-permissions-seed`、`stage4` 等评审阶段迁移。
2. **权限拒绝返回码**：管理员会话权限不足时，`GET /api/v1/editions/{id}/rubrics` 返回 500（日志为 `AuthorizationDeniedException`），而不是 403。建议统一将方法级权限拒绝映射为 403，或在文档中明确补权限后需重新登录刷新会话。
3. **评审页签刷新体验**：在管理端同一届次内切换“评委分配 / 评审进度 / 成绩排名”时，页面会复用已加载的工作区数据；评委提交评分后需刷新页面才能看到最新进度。
4. **终端字符集**：在 PowerShell 中使用 MySQL 客户端查询时，个别中文显示为乱码，属于终端/客户端字符集显示问题，浏览器页面与数据库内容正常。

## 6. 其他测试报告状态

### 6.1 JMeter 最终性能测试（待执行）

- 已准备运行说明：`performance/README.md`
- 机器配置记录：`performance/machine-config.md`
- 测试脚本：`tests/jmeter/auth-high-concurrency.jmx`（JMeter 5.6.3）
- 计划输出：
  - 原始 JTL：`performance/raw/auth-high-concurrency.jtl`
  - HTML 报告：`performance/html/index.html`
- 当前状态：**待执行**。当前验收环境未安装 JMeter，尚未生成最终 JTL / HTML，不能用历史 `tests/jmeter/evidence/nginx-verification.json` 或 `jmeter-assertions.png` 代替最终性能汇总。
- `tests/jmeter/evidence/` 中的历史文件只保留为认证高并发/Nginx 限流的早期证据。

### 6.2 JaCoCo 覆盖率

- `backend/pom.xml` 未配置 JaCoCo 插件。
- 未发现 `backend/target/site/jacoco` 报告。
- 当前结论：**无 JaCoCo 覆盖率报告**。

### 6.3 前端 Vitest（已通过并归档）

- 执行时间：2026-12-20 20:53:23（Asia/Shanghai）
- 执行命令：`pnpm exec vitest run --reporter=verbose --reporter=junit --outputFile.junit=...`
- 测试结果：
  - `Test Files 6 passed (6)`
  - `Tests 31 passed (31)`
  - `failures = 0`、`errors = 0`
  - 耗时约 `657ms`
- 已归档：
  - `evidence/vitest-output.txt`：终端输出（已去除 ANSI 控制字符并脱敏本机仓库路径）
  - `evidence/vitest-junit.xml`：JUnit 报告（hostname 已脱敏为 `test-host`）

### 6.4 最终 Docker 部署验收（待完成）

- 仓库有 `docker/docker-compose.yml`、`docker/.env.example` 和 README 启动说明。
- `docs/auth-rbac/CHANGELOG.md` 中有历史 `docker compose config`、Nginx `nginx -t` 和 `/nginx-health` 验证记录，但不等于最终部署验收。
- 当前状态：**待完成**。等待部署分支修复并重新导出最终离线包后，再在隔离环境补跑最终 Docker 部署验收。

## 7. 证据索引

脱敏截图位于 `evidence/`：

- `01-edition-publish-material-config.png`：届次材料配置与届次状态查询
- `02-contest-update-audit.png`：竞赛修改与操作审计
- `03-team-registration-approved.png`：报名终审通过状态
- `04-team-registration-audit.png`：角色调整、报名提交、教师确认、管理员终审审计
- `05-work-submission-audit.png`：作品草稿、提交与审计
- `06-review-assignment.png`：两个评审任务分配
- `07-review-scores.png`：两位评委评分结果与评分明细
- `08-review-progress.png`：评审进度 2 / 2 完成
- `09-review-ranking.png`：最终成绩排名与平均分
- `10-ranking-average-db.png`：平均分 SQL 核对结果
- itest-output.txt：前端 Vitest 终端输出（已脱敏）
- itest-junit.xml：前端 Vitest JUnit 报告（hostname 已脱敏）

关键审计事件摘录见 `evidence/key-events.md`。