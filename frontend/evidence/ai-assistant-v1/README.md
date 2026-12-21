# AI 规则助手前端真实浏览器验收（v1）

## 环境与方式

- 前端：真实 Vite 开发服务（`VITE_USE_MOCK=false`）+ 真实 Chrome Headless（CDP）。
- 接口：通过 CDP `Fetch` 拦截全部 `/api/v1/**`，按 `同学B-AI模块-v1.5-完整说明.md` 的契约返回 mock 响应（含 snake_case 请求/verdict、SSE 事件序列、引用、降级 done）。
- 原因：本脚本用于脱离后端验证前端交互、布局、状态机与用户文案；后端全链路联调与 60 条评测证据见 `tests/ai-eval/evidence-local-stub/`。

## 覆盖范围

| 场景 | 说明 |
| --- | --- |
| 届次详情入口 | `EditionDetailPage` 顶部“问规则”按钮，打开抽屉 |
| 队伍详情入口 | `TeamDetailPage` 顶部“我的报名状态”按钮，带 editionId/teamId 打开抽屉 |
| 抽屉默认态 | 欢迎文案、资格结论说明、4 个快捷问题、输入框与字数统计 |
| 资格阻断 | “我能不能报名？”→ 红色结论卡“当前不能报名：学校名额已满”、未满足条件标签、下一步建议、回答 `[1]` 引用、事实卡、引用卡、反馈条 |
| 普通规则回答 | “什么时候截止？”→ 回答含 `2027 年 1 月 14 日 23:59` 与 `[1]` 脚注、事实卡 4 项、引用卡、反馈条 |
| 资格允许 | 队伍入口“我们队还差什么？”→ 绿色结论卡“当前可以报名：报名条件已满足” |
| 降级态 | “降级态：我的报名状态怎么样？”→ 提示“AI 暂时无法解释，以下为你展示已核验的信息。”、已核验回答、事实卡，无错误告警 |
| 宽度 | 375 / 768 / 1024 / 1280，共 28 张截图（每宽度 7 张：届次入口、抽屉默认、资格阻断、普通回答、队伍入口、资格允许、降级态） |

## 用户文案规范

- 面向参赛学生、队长和教师，只出现业务语言：平台核验、当前报名信息、未满足条件。
- 不出现开发词（后端、数据库、trace、HTTP、模型、引用校验、解析、生成中等）。
- 枚举值（如 `SCHOOL_QUOTA_FULL`、`REGISTERING`）统一映射为中文，未知值使用中文兜底。
- 引用版本显示“第 2 版”，不显示 `v2`；用户消息卡不显示 trace。
- 服务异常统一提示“AI 助手暂时不可用，请稍后重试”。
- 日期统一按 `Asia/Shanghai` 显示为“YYYY年M月D日 HH:mm”，不出现 ISO T 格式，也不随浏览器本地时区变化。
- 队伍相关提示统一为“创建队伍并维护成员信息”，不出现“邀请成员/加入队伍”。

## 结果

- 命令：`node scripts/verify-ai-assistant.mjs`
- 输出：`AI_ASSISTANT_ACCEPTANCE_PASS screenshots=28 checks=28`
- 跨时区日期检查：`$env:TZ='UTC'; node scripts/check-date-format.mjs` → `DATE_FORMAT_CHECK_PASS tz=UTC cases=4`；`TZ=America/New_York` 同样通过。
- 横向溢出检查：28 次全部通过（`documentElement.scrollWidth`、`body.scrollWidth`、抽屉 shell/body 滚动宽度均不超过视口，抽屉内无 `right > innerWidth` 的可见元素）。
- 运行时异常：0；console error：0。
- 明细见 `report.json`。

## 截图索引

- `edition-entry-{375,768,1024,1280}.png`
- `drawer-default-{375,768,1024,1280}.png`
- `eligibility-blocked-{375,768,1024,1280}.png`
- `rule-answer-{375,768,1024,1280}.png`
- `team-entry-{375,768,1024,1280}.png`
- `eligibility-allowed-{375,768,1024,1280}.png`
- `degraded-{375,768,1024,1280}.png`

## 复现

```powershell
cd frontend
$env:VITE_USE_MOCK='false'
npm run dev -- --host 127.0.0.1 --port 5173 --strictPort
# 新开终端
node scripts/verify-ai-assistant.mjs
```
