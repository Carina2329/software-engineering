# 前端规范入口

## 当前有效规范

- [前端 UX 实现与视觉验收规范 v1.0](./前端UX实现与视觉验收规范-v1.0.md)
- [后续业务页面整改执行清单 v1.0](./后续业务页面整改执行清单-v1.0.md)
- [管理员全平台信息架构 v2.0](./管理员全平台信息架构-v2.0.md)
- [组织与权限导航结构 v1.0](./管理后台导航结构-v1.0.md)
- [管理员内容页后续整改清单 v1.0](./管理员内容页后续整改清单-v1.0.md)
- [全站 UX 基线 v1](./ux-baseline-v1.md)
- 可点击原型：[ux-redesign-v1.html](./previews/ux-redesign-v1.html)

新页面和整改页面必须使用上述 v1.0 规范。页面类型复用已批准模板，不需要每个页面单独制作样板。

历史文档继续保留，用于追溯第一阶段过程和结论，不再作为新任务的直接执行依据。

## 历史阶段：前端规范第一阶段收口 v0.3

状态：第一阶段已收口。公共基础、AdminLayout、学校目录列表样板和组织管理表单样板均已合并并完成授权范围内验收。

## 1. PR 合并状态

| PR | 修改范围 | 目标分支 | 最终状态 | 链接 |
|---|---|---|---|---|
| #43 | 公共 token、Element Plus 衔接样式、PageHeader、PageState、StatusTag、FilterPanel、main.ts 样式入口 | feature/business-core | 已合并 | https://github.com/Carina2329/software-engineering/pull/43 |
| #44 | AdminLayout 响应式导航 | feature/business-core | 已合并 | https://github.com/Carina2329/software-engineering/pull/44 |
| #45 | SchoolDirectoryPage 列表样板页 | feature/business-core | 已合并 | https://github.com/Carina2329/software-engineering/pull/45 |
| #46 | OrganizationManagementPage 表单样板页 | feature/business-core | 已合并 | https://github.com/Carina2329/software-engineering/pull/46 |

## 2. 本阶段完成内容

- 建立设计 token 和 Element Plus 衔接样式。
- 建立 PageHeader、PageState、StatusTag、FilterPanel 四个公共组件。
- 完成后台 AdminLayout 响应式导航。
- 完成学校目录列表样板页整改。
- 完成组织管理表单样板页整改。
- 完成构建、四宽度、状态、键盘、焦点、分页保护和防重复提交验收。
- 保留原始审计问题、主规范和颜色检查，不在收口中重写历史结论。

## 3. 文档目录

### 历史入口与规范

- [前端组件化与页面工程化规范-v0.2.md](./前端组件化与页面工程化规范-v0.2.md)
- [颜色对比度检查-v0.2.md](./颜色对比度检查-v0.2.md)
- [静态预览 sample-preview-v0.2.html](./previews/sample-preview-v0.2.html)

### 实施与验收

- [第一批公共组件实现记录-v0.2.md](./第一批公共组件实现记录-v0.2.md)
- [公共样式入口最小修改清单-v0.2.md](./公共样式入口最小修改清单-v0.2.md)
- [样板页与公共布局验收记录-v0.2.md](./样板页与公共布局验收记录-v0.2.md)
- [组织管理样板页验收记录-v0.1.md](./组织管理样板页验收记录-v0.1.md)
- [验收证据索引-v0.3.md](./验收证据索引-v0.3.md)

### 历史状态与后续执行

- [页面审计表-v0.3.md](./页面审计表-v0.3.md)
- [后续业务页面整改执行清单-v0.1.md](./后续业务页面整改执行清单-v0.1.md)

### 完整验收证据

完整截图证据保存在 v0.3 收口包和对应 PR Conversation 中，不随本目录进入 Git：

- `screenshots/frontend-audit/`：AdminLayout、学校目录和公共基础截图
- `screenshots/frontend-organization-sample/`：组织管理截图
- `evidence/historical-audit/`：第一阶段历史审计截图

《验收证据索引-v0.3.md》中的 `screenshots/` 和 `evidence/` 均指收口包内路径，不是仓库相对路径。

## 4. 验收摘要

### 公共基础

- `vue-tsc`、Vite build 通过。
- 四个公共组件通过两个样板页实际运行验证。
- FilterPanel loading/disabled 使用 fieldset disabled + inert，键盘和鼠标均不可重复操作。

### AdminLayout

- 375/768：顶部菜单按钮 + 抽屉导航。
- 遮罩关闭、Esc 关闭、菜单跳转后关闭和焦点返回通过。
- 1024/1280：固定 220px 侧栏保持。
- 主内容 `min-width: 0`，表格局部滚动。

### 学校目录

- 375/768/1024/1280 pageOverflow false。
- 375/768 表格局部滚动，分页可见。
- 加载、空、错、重试、查询保护、Tab 和 44px 状态按钮通过。
- 分页 loading 保护通过。

### 组织管理

- 375/768/1024/1280 pageOverflow false。
- 列表加载、空、错、重试和分页保护通过。
- 创建/编辑弹窗、字段校验、后端字段错误映射、loading、防重复提交、Tab、Esc、焦点返回通过。
- 375px 行内“编辑”按钮 44×44px，操作列 sticky right，表格局部滚动。

## 5. 验证边界

- 学校目录状态验收使用 mock、延迟响应或可控错误响应。
- 组织管理使用浏览器 DevTools/CDP 和 mock 接口。
- 不声称真实后端、数据库或全站联调全部通过。
- 两个样板页完成不等于全站整改完成。
- 公共组件没有单独 Storybook，通过实际样板页验收。

## 6. 当前审计状态

- AdminLayout、学校目录、组织管理已整改并合并。
- 其他页面仍按原始审计表保留为后续任务。
- 不删除原始审计问题、证据和待运行确认项。

## 7. 后续工作

- 按《后续业务页面整改执行清单-v0.1.md》由各业务负责人分页面整改。
- 公共文件修改前必须找组长确认。
- 不开始全站一次性整改，不提前开发第二批公共组件。

## 8. 归档信息

- 来源收口包：`前端规范第一阶段最终收口包-v0.3.zip`
- SHA-256：`582E58D916DCCB1EFCCDCDC307C72C194077889473FC15CE2D26778FB888ED67`
- 本目录提交 Markdown 源文档和静态预览；DOCX、ZIP 和完整截图证据作为外部归档保留。
