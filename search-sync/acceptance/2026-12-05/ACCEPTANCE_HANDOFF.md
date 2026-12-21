# 全文检索最终联合验收环境

## 持久化位置与托管方式

- 执行主机：`谷`
- Windows 用户：`谷\mm315`
- 工作网络 IPv4：`10.75.152.114`
- 共享主机 `印斯茅斯鱼头`/用户 `段欣懿` 与执行主机不是同一环境。
- 运行目录：`C:\ruanjan\.runtime\search-acceptance`
- 代码基线：`feature/business-core@7307d6a`
- Canal 计划任务：`ContestSearchAcceptance-Canal`
- search-sync 计划任务：`ContestSearchAcceptance-SearchSync`
- 后端计划任务：`ContestSearchAcceptance-Backend`
- 上述任务均由 Windows Task Scheduler 托管，不依赖 Codex 执行会话。

## 可访问地址

- 后端 LAN 地址：`http://10.75.152.114:8080`
- API LAN 前缀：`http://10.75.152.114:8080/api/v1`
- OpenAPI：`http://10.75.152.114:8080/v3/api-docs`
- Canal LAN 地址：`10.75.152.114:11111`
- 前端开发地址：在项目前端目录执行 `npm run dev` 后为 `http://127.0.0.1:5173`

Vite 已将 `/api` 代理到 `http://localhost:8080`。

注意：后端和 Canal 已监听 `0.0.0.0`，从执行主机连接自身 LAN 地址成功。
当前执行身份无权创建 Windows 防火墙入站规则，因此必须从共享主机实测：

```powershell
Test-NetConnection 10.75.152.114 -Port 8080
Test-NetConnection 10.75.152.114 -Port 11111
```

## 数据与索引

- MySQL：`127.0.0.1:3306`
- 测试数据库：`contest_search_acceptance_it_20261205`
- Elasticsearch：`http://127.0.0.1:9200`
- 测试 alias：`contest_search_acceptance_20261205`
- 当前物理索引：`contest_search_v1_20261205124537923_6169bade`
- MySQL 文档数：`6`
- Elasticsearch 文档数：`6`

## search-sync 状态

- checkpoint 文件：
  `C:\ruanjan\.runtime\search-acceptance\state\search-sync-state.json`
- phase：`READY`
- checkpoint：`mysql-bin.000001:806330`
- 当前 search-sync PID：`35220`
- 当前 Canal PID：`27100`
- 当前后端 PID：`31044`

## 测试账号

| 用户名 | 密码 | 用途 |
| --- | --- | --- |
| `student_a` | 本地开发密码，使用公共契约 | A 校学生 |
| `student_b` | 本地开发密码，使用公共契约 | B 校学生 |
| `school_admin_a` | 本地开发密码，使用公共契约 | A 校组织管理员 |
| `province_admin_sc` | 本地开发密码，使用公共契约 | 四川省范围管理员 |
| `national_admin` | 本地开发密码，使用公共契约 | 国家级主办组织管理员 |
| `search_reviewer` | 本地开发密码，使用公共契约 | REVIEWER + EVENT |
| `admin_demo` | 本地开发密码，使用公共契约 | 全局管理员 |

登录入口：

```text
GET /api/v1/auth/captcha?scene=LOGIN
POST /api/v1/auth/login
```

## 可用数据

### contest_id = 1

全国大学生统计建模大赛：

- edition_id 1：A 大学校赛，SCHOOL，REGISTERING
- edition_id 2：B 大学校赛，SCHOOL，SUBMITTING
- edition_id 3：四川省省赛，PROVINCE，REVIEWING
- edition_id 4：全国决赛，PUBLIC，PUBLISHING

### contest_id = 2

四川省软件设计大赛：

- edition_id 5：UNLISTED，ARCHIVED，仅 EVENT 授权可见
- edition_id 6：DRAFT，普通用户不可见

## 已验证

- `student_a` 登录成功。
- `student_a` 搜索“统计”命中 contest 1，matched editions 为 `1,3,4`。
- `student_b` 搜索“统计”命中 `2,3,4`。
- `search_reviewer` 搜索“软件”仅命中 UNLISTED edition `5`。
- 未登录请求 `GET /api/v1/search/contests?q=统计` 返回 HTTP 401：

```json
{
  "code": 30001,
  "message": "未登录或令牌缺失",
  "data": null,
  "trace_id": "..."
}
```

- OpenAPI 返回 HTTP 200。

## B 侧验收

1. 登录并验证角色/权限快照。
2. 验证 EP-109 和 EP-110。
3. 验证 SCHOOL、PROVINCE、PUBLIC、UNLISTED、DRAFT 权限矩阵。
4. 验证空结果、参数错误、`search_after`、排序、高亮和 ES 错误边界。

## C 侧验收

1. 在 `frontend` 目录执行 `npm run dev`。
2. 验证图片验证码登录。
3. 验证竞赛中心搜索框、防抖和旧请求取消。
4. 验证联想、筛选、加载更多、URL 恢复、错误重试、键盘和响应式布局。

## 协调规则

- 联调期间不要重建、删除或切换 `contest_search_acceptance_20261205`。
- 不修改测试库中的权限数据。
- 问题反馈请附请求、响应、trace_id、时间点和账号。
- 验收结束后由 A 停止计划任务并清理临时数据库、账号、ES 索引、alias 和运行目录。
