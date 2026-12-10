# 公共应用壳与角色首页验收证据

来源分支：`codex/ux-shell-role-home`

验证内容：

- 学生、管理员、评委使用真实本地账号资料渲染角色首页；
- 导航项按角色变化，不出现无权限或不存在页面的假入口；
- 375、768、1024、1280 均无整页横向溢出；
- 额外复核 1440、1920 宽屏下的卡片和按钮边界；
- 可见按钮满足至少 44px 触控高度；
- 按钮文字完全位于按钮边界内；
- 没有非预期的容器内部裁切或 `overflow: hidden` 掩盖溢出；
- 页面没有 JavaScript 运行时异常。
- 学生进入竞赛中心和个人资料页后，公共导航仍然存在；
- 竞赛中心分页与个人资料操作按钮满足 44px 触控高度。

证据：

- `student_a-1280.png`、`student_a-1024.png`、`student_a-768.png`、`student_a-375.png`
- `student_a-1440.png`、`student_a-1920.png`
- `student_a-contests-1280.png`
- `student_a-contests-375.png`
- `student_a-profile-1280.png`
- `admin_demo-1280.png`、`admin_demo-1024.png`、`admin_demo-768.png`、`admin_demo-375.png`
- `admin_demo-1440.png`、`admin_demo-1920.png`
- `it_reviewer-1280.png`、`it_reviewer-1024.png`、`it_reviewer-768.png`、`it_reviewer-375.png`
- `it_reviewer-1440.png`、`it_reviewer-1920.png`
- `report.json`

验证边界：

- 教师账号的测试密码当前不可用，因此教师角色没有包含在真实登录截图内；
- 教师导航逻辑与角色识别已通过 TypeScript 构建，但未声称完成真实教师账号截图验收；
- 验收使用本地开发账号，不包含任何令牌、Cookie 或密码文件；
- 角色首页不伪造待办数量，只展示当前真实存在的页面入口。
