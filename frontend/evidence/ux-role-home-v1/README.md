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
- 学生队伍列表、队伍成员、作品附件和作品版本在手机端改为纵向信息布局，
  不依赖横向滚动表格；
- 长附件名可以在卡片内换行，按钮随文案扩展且保留右侧内边距；
- 管理员作品版本页同时复核桌面表格和手机端版本列表。

证据：

- `student_a-1280.png`、`student_a-1024.png`、`student_a-768.png`、`student_a-375.png`
- `student_a-1440.png`、`student_a-1920.png`
- `student_a-contests-1280.png`
- `student_a-contests-375.png`
- `student_a-profile-1280.png`
- `student_a-profile-375.png`
- `student_a-edition-detail-1280.png`、`student_a-edition-detail-375.png`
- `student_a-teams-1280.png`、`student_a-teams-375.png`
- `student_a-team-detail-1280.png`、`student_a-team-detail-375.png`
- `student_a-team-work-1280.png`、`student_a-team-work-375.png`
- `student_a-schools-1280.png`、`student_a-schools-375.png`
- 上述学生手机核心页同时提供 `*-full.png` 全页截图，用于核对首屏以下内容；
- `admin_demo-1280.png`、`admin_demo-1024.png`、`admin_demo-768.png`、`admin_demo-375.png`
- `admin_demo-1440.png`、`admin_demo-1920.png`
- `admin_demo-team-work-history-1280.png`、`admin_demo-team-work-history-375.png`
- `it_reviewer-1280.png`、`it_reviewer-1024.png`、`it_reviewer-768.png`、`it_reviewer-375.png`
- `it_reviewer-1440.png`、`it_reviewer-1920.png`
- `report.json`

页面范围：

- 本轮视觉校准覆盖公共应用壳、学生角色首页、竞赛中心与届次详情、
  学生队伍列表与队伍详情、作品提交与版本历史、个人资料和学校目录；
- 管理员角色首页与管理员只读作品版本页完成公共壳接入和响应式复核；
- 评委角色首页完成公共壳接入和真实会话资料渲染；
- 管理后台配置页、教师真实账号页面和评审评分页面不在本轮视觉校准范围内。

验证边界：

- 教师账号的测试密码当前不可用，因此教师角色没有包含在真实登录截图内；
- 教师导航逻辑与角色识别已通过 TypeScript 构建，但未声称完成真实教师账号截图验收；
- 验收使用本地开发账号，不包含任何令牌、Cookie 或密码文件；
- 角色首页不伪造待办数量，只展示当前真实存在的页面入口。
