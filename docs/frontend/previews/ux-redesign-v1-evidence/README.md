# UX 原型验收证据 v1

生成命令：

```powershell
node docs/frontend/previews/verify-ux-prototype.mjs
```

脚本使用本机无头 Chrome，通过 DevTools Protocol 打开静态原型，在 375px 和 1280px 下检查：

- 页面是否整体横向溢出；
- 可见按钮是否小于 44px；
- 手机端筛选字段是否位于查询动作之前；
- 查询和保存反馈是否就地出现，重要反馈是否误用 toast；
- 作品错误摘要是否能正常出现；
- 是否存在 JavaScript 运行时异常。

当前结果：

- 13 个场景；
- 0 个失败；
- 0 个运行时异常。
- 学生、教师、管理员和评委的导航文案分别校验。

证据文件：

- `account-375.png`
- `account-1280.png`
- `account-demo-feedback-1280.png`
- `account-teacher-1280.png`
- `account-admin-1280.png`
- `account-reviewer-1280.png`
- `contests-375.png`
- `contests-1280.png`
- `contests-search-1280.png`
- `work-375.png`
- `work-1280.png`
- `work-save-375.png`
- `work-error-375.png`
- `report.json`

验证边界：

- 原型不连接真实后端；
- 未使用真实业务数据提交；
- 尚未完成 5 人可用性测试；
- 通过本检查不等于现有 Vue 业务页面已经整改。
