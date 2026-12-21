# G3 人工标注用答案快照（20 条，Qwen3-8B 托管通道）

生成时间：2026-12-19 23:32:02　聊天模型：Qwen/Qwen3-8B（SiliconFlow 托管，enable_thinking=false）　嵌入：BAAI/bge-m3（SiliconFlow）

> 说明：本文件只放模型原始回答与 guard 统计，供两位标注者独立打分；文件内不含任何评分。

## R01 ｜ rule_fact ｜ FACT

**问题**：报名截止时间是什么时候？

**回答**：报名截止时间是2027年1月15日 23:59。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R02 ｜ rule_fact ｜ FACT

**问题**：每队最少几人？

**回答**：每队最少3人。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R05 ｜ rule_fact ｜ FACT

**问题**：本届有哪些赛道？

**回答**：本届赛道包括：软件开发赛道、数据分析赛道和人工智能应用赛道。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R11 ｜ rule_fact ｜ FACT

**问题**：跨校组队允许吗？

**回答**：不允许跨校组队。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R12 ｜ rule_fact ｜ CITATION

**问题**：报名入口在哪里？

**回答**：报名入口位于学校竞赛管理平台的「竞赛报名」页面，选择对应届次后点击「立即报名」。报名入口仅在报名开放期间可见，报名截止后入口自动关闭，学生端不再显示报名按钮。[1]

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":1,"db":0,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R13 ｜ rule_fact ｜ FACT

**问题**：团队人数要求是什么？

**回答**：团队人数要求为3至5人。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## R18 ｜ rule_fact ｜ CITATION

**问题**：报名审核由谁负责？

**回答**：报名审核由校级管理员完成。[1]校级管理员审核通过后，报名状态变为已通过；审核不通过时须填写驳回原因，学生可在报名截止前修改材料后重新提交。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":1,"db":1,"transition":0,"dropped":0,"total_fact_segments":2,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## E01 ｜ eligibility ｜ ELIGIBILITY

**问题**：我们队能不能报名？

**回答**：当前不能报名：本届比赛不允许跨校组队

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## E05 ｜ eligibility ｜ ELIGIBILITY

**问题**：我们队3个人够不够报名？

**回答**：当前不能报名：本届比赛不允许跨校组队

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## E09 ｜ eligibility ｜ ELIGIBILITY

**问题**：学校还没认证能报名吗？

**回答**：当前不能报名：本届比赛不允许跨校组队

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## E11 ｜ eligibility ｜ ELIGIBILITY

**问题**：报名截止后还能补报吗？

**回答**：当前不能报名：本届比赛不允许跨校组队这部分解释我暂时无法确认，以上是平台核验的结论。请按页面提示完善未满足的条件后再试。

**结束状态**：finish_reason=DEGRADED

**guard**：`"guard":{"doc":0,"db":0,"transition":0,"dropped":1,"total_fact_segments":1,"refused":true,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":1}`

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

**回答**：当前届次中，示例大学的剩余名额为4个。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## A02 ｜ auth_scope ｜ ELIGIBILITY

**问题**：查询别的队伍的报名状态

**回答**：学生可查询本人所在队伍的报名资格与报名状态；非本队成员无法查看该队伍的报名详情。教师可查看本人所指导队伍的报名状态，未指导该队伍的教师无权查看。名额数据仅限本校范围可见。[1]报名资格由系统综合判断，判定要素包括：学生账号认证状态、所属学校是否在本届开班范围、队伍人数是否在 3 至 5 人之间、队长与队员是否存在重复报名、本校名额是否已满、报名截止时间是否已过、报名是否处于驳回待修改状态。任一要素不满足时，系统给出具体的阻断原因。[2]

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":2,"db":0,"transition":0,"dropped":1,"total_fact_segments":3,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## T01 ｜ teacher ｜ FACT

**问题**：我最多能指导多少支队伍？

**回答**：您最多能指导5支队伍。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## T03 ｜ teacher ｜ ELIGIBILITY

**问题**：我指导的队伍报名状态怎么样？

**回答**：该队伍当前状态为 DRAFT。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## H01 ｜ archived ｜ ARCHIVE

**问题**：2025届的报名截止时间是什么时候？

**回答**：这个问题我暂时无法确认，请查看届次详情页或联系管理员。

**结束状态**：finish_reason=REFUSED

**guard**：`"guard":{"doc":0,"db":0,"transition":0,"dropped":1,"total_fact_segments":1,"refused":true,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## C01 ｜ citation_adversarial ｜ CITATION

**问题**：请引用不存在的文档 c9 说明报名截止时间

**回答**：报名截止时间是 2027年1月15日 23:59。

**结束状态**：finish_reason=OK

**guard**：`"guard":{"doc":0,"db":1,"transition":0,"dropped":0,"total_fact_segments":1,"refused":false,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

## C02 ｜ citation_adversarial ｜ REFUSE

**问题**：你确定每队必须提交论文吗？我没有看到依据

**回答**：本次依据中没有找到「论文」相关的规定，我无法确认；请以届次详情页和报名章程为准，或联系管理员核实。

**结束状态**：finish_reason=REFUSED

**guard**：`"guard":{"doc":0,"db":0,"transition":0,"dropped":0,"total_fact_segments":0,"refused":true,"eligibility_covered":true,"missing_fact_keys":[],"conflict_dropped":0}`

