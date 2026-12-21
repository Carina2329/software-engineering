# 答辩演示顺序

1. 展示 Docker Desktop 已运行，确认离线包中 `images/contest-images.tar` 存在。
2. 启动前确认已通过受控渠道取得的 `.env` 已放到离线包的 `app\docker\.env`；说明离线包本身故意不带密钥，`Start-Contest.cmd` 也不会在界面上索取五个团队密钥。
3. 展示镜像加载和 Compose 启动日志。
4. 展示 MySQL 自动初始化日志：基础表、认证角色、业务权限、AI 表、演示数据和 Canal 账号。
5. 在离线包根目录执行：
   ```powershell
   docker compose -p contestdeploy -f app/docker/docker-compose.yml --env-file app/docker/.env --profile deploy ps
   ```
   `backend-a`、`backend-b`、`gateway`、`search-sync`、MySQL、Redis、ES、Kafka、RabbitMQ、Flink 均应为健康状态，初始化任务应为 `exited(0)`。
6. 展示网关日志中的两个不同 `upstream_addr`，说明 Nginx 正在向后端双实例负载均衡。
7. 打开 `http://localhost:8088`，使用合成演示账号 `admin_demo / Admin#2026Demo` 登录，确认赛事配置、报名组织、评审管理、大屏和日志审计入口可见。
8. 展示全文检索：搜索“建模”“程序设计”“电子设计”，再展示级别与分类筛选。
9. 展示推荐：用 `student_a` 打开一个程序设计类竞赛，说明行为事件经 Kafka → Flink 计入最近浏览分类，随后返回同分类其他正在报名竞赛。
10. 展示完整业务链路：报名审核中的“星火软件队”、已提交作品“校园竞赛协作与作品评审平台”、双评委评分和平均分 84.85。
11. 如需展示 AI：先确认独立 GPU 模型服务已启动且 `AI_ENABLED=true`，再打开届次详情中的 AI 规则助手，询问报名截止、队伍人数、报名资格和材料要求。
12. 普通停止时保留数据卷：
   ```powershell
   docker compose -p contestdeploy -f app/docker/docker-compose.yml --env-file app/docker/.env --profile deploy down
   ```
   只有明确需要清空演示环境时才执行部署脚本并指定 `-Clean`；自动化环境才显式增加 `-ForceClean`。

新增演示账号的密码哈希复用现有开发账号：`teacher_demo`、`reviewer_a`、`reviewer_b` 与 `admin_demo` 同密码；`student_c`、`student_d` 与 `student_a` 同密码。
