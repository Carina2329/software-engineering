# 关键事件与审计摘录

以下内容来自独立测试库 `contest_full_flow_20261220_001` 的脱敏查询结果，不包含 Token、Cookie、密码或密钥。

| 时间（2026-12-20） | 模块 | 操作 | 结果 |
| --- | --- | --- | --- |
| 17:10:54 | CONTEST | CONTEST_CREATE | 成功（0） |
| 17:20:28 | CONTEST | CONTEST_UPDATE | 成功（0） |
| 18:42:19 | CONTEST | EDITION_PUBLISH | 成功（0） |
| 18:57:49 | RBAC | USER_ACCESS_UPDATE | 成功（0） |
| 18:58:39 | TEAM | TEAM_REGISTRATION_SUBMIT | 成功（0） |
| 19:01:48 | TEAM | TEAM_TEACHER_APPROVE | 成功（0） |
| 19:08:47 | TEAM | TEAM_ADMIN_APPROVE | 成功（0） |
| 19:17:23 | WORK | WORK_SUBMISSION_CREATE | 成功（0） |
| 19:18:57 | WORK | WORK_SUBMISSION_UPDATE | 成功（0） |
| 19:21:58 | WORK | WORK_SUBMISSION_SUBMIT | 成功（0） |

最终评分结果：

- `review_assignment.id = 1`（`reviewer_test`）：`total_score = 71.00`，状态 `SUBMITTED`
- `review_assignment.id = 2`（`student_b`）：`total_score = 81.00`，状态 `SUBMITTED`
- 平均分：`76.00`
- 成绩排名：第 1 名