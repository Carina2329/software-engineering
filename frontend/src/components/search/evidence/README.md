# 全文检索真实联调证据

联调分支：

- 前端：`codex/search-frontend`
- 后端：`origin/codex/search-backend-api@6530af4`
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

页面证据：

- `real-suggestions.png`：EP-109 联想，EDITION 展示 `contest_name`
- `real-search-375.png`、`real-search-768.png`、`real-search-1024.png`、`real-search-1280.png`：真实 EP-110 结果的四宽度页面
- `real-empty.png`：真实 ES 空结果
- `real-error.png`：停止 ES 后的错误状态
- `real-retry-success.png`：恢复 ES 后点击重试成功
- `summary.json`：键盘选择、跨页 `search_after`、去重和 URL 恢复结果

跨页验证中，后端当前页先按 `contest_id` 聚合；前端用 `seenContestIds`
跨页去重。某页没有新增卡片但游标非空时继续请求，只有
`next_search_after === null` 才结束。
