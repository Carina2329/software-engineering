# 评审成绩排名导出前端验收证据

来源分支：`codex/review-result-export-ui`

验收方式：

- Vite 开发服务器真实渲染页面；
- 无头 Edge 通过 CDP 拦截 `/api/v1` 请求，按 EP-120、EP-121 与现有评审接口契约返回测试数据；
- 使用 `node scripts/verify-review-ranking-export.mjs` 执行页面级和元素级检查；
- 后端 EP-120、EP-121 数据口径、事务与真实 MySQL 8 验证见 PR #83。

验证结果：**75 项检查，0 失败**。

覆盖内容：

- 仅具备 `review:result:view` 的管理员可以看到“作品与评审”入口、工作列表中的排名入口并进入“成绩排名”页签。
- 工作列表不会提前请求 EP-120。
- 有 `publish_start` 的归档届次进入工作列表；无 `publish_start` 的归档届次不进入。
- `publish_start` 未达到时，列表仍返回既有评审进度动作；达到后返回“查看成绩排名”。
- `ranking` 页签隐藏旧准备摘要和“仅展示已分配任务”提示。
- 默认请求省略 `top_n`；输入 10 后重新请求只展示前 10 队。
- `0`、负数、小数、空值等非法输入提示“请输入正整数。”并禁用导出。
- 输入大于完成队伍数时提示“当前只有 12 队，将导出全部 12 队。”。
- 已开放、空数据、评审未开放、缺少开放时间、数据异常、无权限、导出失败与导出中状态完整。
- EP-121 401 后刷新令牌并重试一次；JSON 错误不下载文件；失败后保留范围与预览并可重试。
- `Content-Disposition` 的 UTF-8 文件名正确解析，下载文件内容与二进制响应一致。
- 375px、768px 使用卡片；1024px、1280px 使用固定五列表格。
- 五列顺序、队伍名称、成员顿号连接和平均分字符串直接使用接口返回值，不重新排序或自行舍入。
- 四档宽度无整页横向溢出、无表格内部横向溢出、无按钮裁切、无短于 44px 的可见按钮、无非预期隐藏溢出。

证据文件：

- `review-ranking-375.png`
- `review-ranking-768.png`
- `review-ranking-1024.png`
- `review-ranking-1280.png`
- `review-ranking-empty-1280.png`
- `review-ranking-unopened-1280.png`
- `review-ranking-error-1280.png`
- `review-ranking-export-error-1280.png`
- `report.json`

边界说明：

- 本目录截图来自实际运行页面，不是静态设计稿。
- 前端验收使用浏览器级接口替身，不包含真实账号、Cookie、Token 或生产数据。
- 后端接口的真实数据库与事务一致性由 PR #83 的后端测试覆盖。
