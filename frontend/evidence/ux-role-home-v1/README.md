# 公共应用壳与角色首页验收证据

来源分支：`codex/ux-shell-role-home`

验证内容：

- 学生、教师、平台管理员和评委使用本地账号会话渲染角色首页；
- 学校管理员使用与后端角色返回结构一致的会话夹具验证范围管理员映射；
- 导航项按角色变化，不出现无权限或不存在页面的假入口；
- 教师一级导航只保留“首页、报名确认、指导队伍”，不展示学生式的竞赛中心入口；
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
- 学生和教师的队伍入口在没有届次上下文时提供可见届次选择，不再只显示
  “请先选择竞赛届次”的空提示；
- 作品页滚动后公共导航与页面标题不重叠；
- 每个公共壳页面只有一个 main landmark，当前导航使用 aria-current。
- 管理员的赛事配置、报名审核入口直接进入真实后台页面。

证据：

- `student_a-1280.png`、`student_a-1024.png`、`student_a-768.png`、`student_a-375.png`
- `student_a-1440.png`、`student_a-1920.png`
- `student_a-contests-1280.png`
- `student_a-contests-375.png`
- `student_a-profile-1280.png`
- `student_a-profile-375.png`
- `student_a-edition-detail-1280.png`、`student_a-edition-detail-375.png`
- `student_a-teams-1280.png`、`student_a-teams-375.png`
- `student_a-teams-picker-1280.png`、`student_a-teams-picker-375.png`
- `student_a-team-detail-1280.png`、`student_a-team-detail-375.png`
- `student_a-team-work-1280.png`、`student_a-team-work-375.png`
- `student_a-schools-1280.png`、`student_a-schools-375.png`
- 上述学生手机核心页同时提供 `*-full.png` 全页截图，用于核对首屏以下内容；
- `admin_demo-1280.png`、`admin_demo-1024.png`、`admin_demo-768.png`、`admin_demo-375.png`
- `admin_demo-1440.png`、`admin_demo-1920.png`
- `admin_demo-admin-contests-1280.png`、`admin_demo-admin-contests-375.png`
- `admin_demo-admin-registration-1280.png`、`admin_demo-admin-registration-375.png`
- `admin_demo-team-work-history-1280.png`、`admin_demo-team-work-history-375.png`
- `it_teacher-1280.png`、`it_teacher-1024.png`、`it_teacher-768.png`、`it_teacher-375.png`
- `it_teacher-1440.png`、`it_teacher-1920.png`
- `it_teacher-teams-1280.png`、`it_teacher-teams-375.png`
- `it_teacher-approvals-1280.png`、`it_teacher-approvals-375.png`
- `it_teacher-approvals-picker-375.png`
- `school_admin-1280.png`、`school_admin-1024.png`、`school_admin-768.png`、`school_admin-375.png`
- `school_admin-1440.png`、`school_admin-1920.png`
- `it_reviewer-1280.png`、`it_reviewer-1024.png`、`it_reviewer-768.png`、`it_reviewer-375.png`
- `it_reviewer-1440.png`、`it_reviewer-1920.png`
- `report.json`

页面范围：

- 本轮视觉校准覆盖公共应用壳、学生角色首页、竞赛中心与届次详情、
  学生队伍列表与队伍详情、作品提交与版本历史、个人资料和学校目录；
- 平台管理员角色首页、赛事配置、报名审核与管理员只读作品版本页完成公共壳接入和响应式复核；
- 教师角色首页、指导队伍和报名确认完成桌手机页面复核；
- 评委角色首页完成公共壳接入和真实会话资料渲染；
- 管理后台深层配置控件和评审评分页面不在本轮视觉校准范围内。
- 学生“我的作品”总览需要跨届次聚合读取，本轮不提供临时假入口，拆为后续独立任务。

验证边界：

- 教师截图使用本地 it_teacher 账号的有效会话；
- 当前数据库没有学校管理员账号，因此 school_admin 截图使用会话夹具，
  只验证角色映射、导航文字和权限过滤，不冒充真实数据读取；
- 验收使用本地开发账号，不包含任何令牌、Cookie 或密码文件；
- 角色首页不伪造待办数量，只展示当前真实存在的页面入口。
