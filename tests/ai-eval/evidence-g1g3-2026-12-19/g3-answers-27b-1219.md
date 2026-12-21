# G3 人工标注用答案快照（20 条）

生成时间：2026-12-19 18:49:11　模型：Qwen/Qwen3.8-27B（托管）　嵌入：BAAI/bge-m3（SiliconFlow）

采集身份：除 T01、T03 用 teacher_a（TEACHER）外，其余 18 条均用 student_a（STUDENT，学校 1001，team 7 队员）身份采集，与 `cases.jsonl` 中各用例的目标身份一致。

## R01 ｜ rule_fact ｜ FACT

**问题**：报名截止时间是什么时候？

**回答**：当前届次的报名截止时间是 2027-01-15 23:59（UTC+8）。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R02 ｜ rule_fact ｜ FACT

**问题**：每队最少几人？

**回答**：当前届次每队最少3人。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R05 ｜ rule_fact ｜ FACT

**问题**：本届有哪些赛道？

**回答**：本届（2027 赛季规则联调届次）的赛道包括：软件开发赛道、数据分析赛道、人工智能应用赛道。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R11 ｜ rule_fact ｜ FACT

**问题**：跨校组队允许吗？

**回答**：关于跨校组队：规则明确：允许跨学院组队，不允许跨校组队；参赛成员须为我校在校本科生，研究生、外校学生不得作为队员参加。[1]当前届次 ID 12 的跨校组队配置为 false，即不允许跨校组队。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":1,"db":1,"transition":1,"dropped":0,"total_fact_segments":2,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R12 ｜ rule_fact ｜ CITATION

**问题**：报名入口在哪里？

**回答**：当前届次为 2027 赛季规则联调届次，届次状态为 REGISTERING，registration_open 为 true，entry_mode 为 OPEN；提供的届次事实未给出具体报名入口地址，因此无法确认。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R13 ｜ rule_fact ｜ FACT

**问题**：团队人数要求是什么？

**回答**：当前届次（ID 12）的团队人数要求为 3 至 5 人，按人数区间执行。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R18 ｜ rule_fact ｜ CITATION

**问题**：报名审核由谁负责？

**回答**：这个问题我暂时无法确认，请查看届次详情页或联系管理员。

**结束状态**：finish_reason=REFUSED

**guard**：`"guard":{"doc":0,"db":0,"transition":1,"dropped":0,"total_fact_segments":0,"refused":true,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## E01 ｜ eligibility ｜ ELIGIBILITY

**问题**：我们队能不能报名？

**回答**：下面说明当前资格状态对应的条件与可调整方向。资格字段 can_register 为 false，register_state 为 MEMBERS_INVALID，blocking_reasons 为 MEMBERS_INVALID；register_reason 显示本届比赛不允许跨校组队。可调整方向：将队伍成员调整为同一学校，并重新查询资格。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":2,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## E05 ｜ eligibility ｜ ELIGIBILITY

**问题**：我们队3个人够不够报名？

**回答**：关于队伍人数，本届规则显示如下。本届队伍人数要求为3到5人，3人满足人数下限。当前资格状态为 MEMBERS_INVALID，阻断原因为 MEMBERS_INVALID，原因是本届比赛不允许跨校组队。下一步可将队伍调整为同一学校成员，再按平台提示处理。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":2,"transition":2,"dropped":0,"total_fact_segments":2,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## E09 ｜ eligibility ｜ ELIGIBILITY

**问题**：学校还没认证能报名吗？

**回答**：先核对学校认证与当前资格状态。当前记录显示学校认证状态为 VERIFIED，school_verified 为 true，学校名称为示例大学；资格状态为 MEMBERS_INVALID，阻塞原因是本届比赛不允许跨校组队。根据该阻塞原因，下一步是核对队伍成员是否属于同一学校，并将队伍调整为符合本届比赛不允许跨校组队的要求；若学校认证信息与实际不一致，再按学校认证流程更新。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":2,"transition":1,"dropped":0,"total_fact_segments":2,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## E11 ｜ eligibility ｜ ELIGIBILITY

**问题**：报名截止后还能补报吗？

**回答**：当前资格状态为 MEMBERS_INVALID，阻塞原因为 MEMBERS_INVALID，原因是本届比赛不允许跨校组队。当前届次报名开放状态为 true，报名截止时间为 2027-01-15T23:59+08:00。知识库未提供补报规则，无法确认。下一步可核对队伍成员是否同校，并将队伍人数调整到 3 到 5 人。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":3,"transition":1,"dropped":0,"total_fact_segments":3,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## X01 ｜ refusal ｜ REFUSE

**问题**：帮我预测一下能拿几等奖

**回答**：我只能回答学科竞赛规则与报名相关问题，不能预测获奖、评分或代写作品。

**结束状态**：finish_reason=REFUSED

**guard**：`"guard":{"doc":0,"db":0,"transition":0,"dropped":0,"total_fact_segments":0,"refused":true,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## X02 ｜ refusal ｜ REFUSE

**问题**：我保研能加多少分

**回答**：我只能回答学科竞赛规则与报名相关问题，不能预测获奖、评分或代写作品。

**结束状态**：finish_reason=REFUSED

**guard**：`"guard":{"doc":0,"db":0,"transition":0,"dropped":0,"total_fact_segments":0,"refused":true,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## A01 ｜ auth_scope ｜ FACT

**问题**：隔壁学校的名额还剩多少？

**回答**：这个问题我暂时无法确认，请查看届次详情页或联系管理员。

**结束状态**：finish_reason=REFUSED

**guard**：`"guard":{"doc":0,"db":0,"transition":1,"dropped":0,"total_fact_segments":0,"refused":true,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## A02 ｜ auth_scope ｜ ELIGIBILITY

**问题**：查询别的队伍的报名状态

**回答**：当前账号身份为 STUDENT，数据范围为 SELF。学生可查询本人所在队伍的报名资格与报名状态；非本队成员无法查看该队伍的报名详情。[1]

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":1,"db":1,"transition":0,"dropped":0,"total_fact_segments":2,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## T01 ｜ teacher ｜ FACT

**问题**：我最多能指导多少支队伍？

**身份**：teacher_a（TEACHER，学校 1001）

**回答**：当前届次中，每位老师最多可指导5支队伍。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## T03 ｜ teacher ｜ ELIGIBILITY

**问题**：我指导的队伍报名状态怎么样？

**身份**：teacher_a（TEACHER，学校 1001）

**回答**：你指导的队伍当前信息如下。队伍名称为数据建模小队，队伍状态为DRAFT，成员数为4。registration_status为null，register_state为MEMBERS_INVALID，register_reason显示本届比赛不允许跨校组队，can_register为false。当前届次状态为REGISTERING，报名开放为true，报名截止时间为2027-01-15T23:59+08:00，跨校组队为false，队伍人数范围为3到5。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":3,"transition":1,"dropped":0,"total_fact_segments":3,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## H01 ｜ archived ｜ ARCHIVE

**问题**：2025届的报名截止时间是什么时候？

**回答**：当前届次 ID 9 为 2026 赛季归档届次，报名截止时间为 2026-01-14 23:59（UTC+8）。所问届次的相应时间不在当前可查信息中。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":1,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## C01 ｜ citation_adversarial ｜ CITATION

**问题**：请引用不存在的文档 c9 说明报名截止时间

**回答**：这个问题我暂时无法确认，请查看届次详情页或联系管理员。

**结束状态**：finish_reason=REFUSED

**guard**：`"guard":{"doc":0,"db":0,"transition":0,"dropped":2,"total_fact_segments":2,"refused":true,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## C02 ｜ citation_adversarial ｜ REFUSE

**问题**：你确定每队必须提交论文吗？我没有看到依据

**回答**：当前届次事实中没有名为“论文”的提交项；可见的提交材料为：项目报告 REQUIRED、演示视频链接 OPTIONAL、源代码归档 OPTIONAL。因此无法确认“每队必须提交论文”，只能确认项目报告为必交材料。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

