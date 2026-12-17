# AI 规则助手前端真实浏览器验收（v1）

## 环境与方式

- 前端：真实 Vite 开发服务（`VITE_USE_MOCK=false`）+ 真实 Chrome Headless（CDP）。
- 接口：通过 CDP `Fetch` 拦截全部 `/api/v1/**`，按 `同学B-AI模块-v1.1接口样例与整改说明.md` 的契约返回 mock 响应（含 SSE 事件序列、资格 verdict、引用、降级 done）。
- 原因：当前开发机只有 MySQL 在运行，缺少 ES / Redis / vLLM 环境与 MySQL 凭据，无法本地启动完整后端联调；GPU 环境真实联调见 `docs` 中联调说明/桌面文档。前端交互、布局与状态机均在真实浏览器中渲染验证。

## 覆盖范围

| 场景 | 说明 |
| --- | --- |
| 届次详情入口 | `EditionDetailPage` 顶部“问规则”按钮，打开抽屉 |
| 队伍详情入口 | `TeamDetailPage` 顶部“我的报名状态”按钮，带 editionId/teamId 打开抽屉 |
| 抽屉默认态 | 欢迎文案、资格结论说明、4 个快捷问题、输入框与字数统计 |
| 资格阻断 | “我能不能报名？”→ 红色结论卡“当前不能报名：学校名额已满”、阻断原因标签、下一步建议、回答 `[1]` 引用、事实卡、引用卡、反馈条 |
| 普通规则回答 | “什么时候截止？”→ 回答含 `2027 年 1 月 14 日 23:59` 与 `[1]` 脚注、事实卡 4 项、引用卡、反馈条 |
| 资格允许 | 队伍入口“我们队还差什么？”→ 绿色结论卡“当前可以报名：报名条件已满足” |
| 降级态 | “降级态：我的报名状态怎么样？”→ 提示“AI 解释暂不可用，以上为确定性信息。”、确定性回答、事实卡，无错误告警 |
| 宽度 | 375 / 768 / 1024 / 1280，共 28 张截图（每宽度 7 张：届次入口、抽屉默认、资格阻断、普通回答、队伍入口、资格允许、降级态） |

## 结果

- 命令：`node scripts/verify-ai-assistant.mjs`
- 输出：`AI_ASSISTANT_ACCEPTANCE_PASS screenshots=28 checks=28`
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
