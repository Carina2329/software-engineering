# 全文检索真实联调证据

联调分支：

- 前端：`codex/search-frontend`
- 公共基线：`feature/business-core@c620b30`
- 后端：已通过 PR #52 合并到公共基线
- Elasticsearch：`contest_search_live`
- 文档数：6
- MySQL 隔离库：`contest_search_it_20261204`

真实后端测试：

```text
mvn -B -Dtest=SearchRealIntegrationTest test
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
```

前端构建：

```text
pnpm run build
vue-tsc -b && vite build
2388 modules transformed
```

Rebase 后真实页面 smoke：

- EP-109 completion + fallback 联想正常；
- EDITION 联想继续展示所属 `contest_name`；
- 键盘选择后回填并执行 EP-110，不直接跳详情；
- EP-110 返回当前页按 `contest_id` 聚合的真实结果；
- 跨页去重、空页继续请求和 `next_search_after=null` 停止行为不变；
- 结构化高亮和 URL 刷新恢复正常。

页面证据：

- `real-suggestions.png`：EP-109 联想，EDITION 展示 `contest_name`
- `real-search-375.png`、`real-search-768.png`、`real-search-1024.png`、`real-search-1280.png`：真实 EP-110 结果的四宽度页面
- `real-empty.png`：真实 ES 空结果
- `real-error.png`：停止 ES 后的错误状态
- `real-retry-success.png`：恢复 ES 后点击重试成功
- `real-merged-smoke.png`：rebase 到 `c620b30` 并使用合并后后端执行真实页面 smoke
- `summary.json`：键盘选择、跨页 `search_after`、去重和 URL 恢复结果

跨页验证中，后端当前页先按 `contest_id` 聚合；前端用 `seenContestIds`
跨页去重。某页没有新增卡片但游标非空时继续请求，只有
`next_search_after === null` 才结束。
