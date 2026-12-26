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
7. 双击教师包的 `Start-Contest.cmd` 后，脚本会在部署和自动验证成功后打开 `http://localhost:8088`；如果默认浏览器未自动打开，请手动访问该地址。使用合成演示账号 `admin_demo / Admin#2026Demo` 登录，确认赛事配置、报名与队伍、作品与评审、大屏和日志审计入口可见。在赛事配置中打开主演示届次，可展示 4 个已启用赛程节点；报名与队伍中的资格名单包含 2 条有效记录和 1 条已撤销记录。
8. 展示全文检索：搜索“建模”“程序设计”“电子设计”，再展示级别与分类筛选。
9. 展示推荐：用 `student_a` 打开一个程序设计类竞赛，说明行为事件经 Kafka → Flink 计入最近浏览分类，随后返回同分类其他正在报名竞赛。
10. 展示多状态报名与评审数据：
   - `创新萌芽队`：待教师确认；
   - `数字未来队`：教师已确认、待管理员终审；
   - `青创实践队`、`星火软件队`：已通过；
   - `2027年软件工程创新挑战赛（评审中演示届）`：评分截止时间仍在未来，3 份作品分别为 `2/2` 评委已确认、`1/2` 评委已确认（另一位评委草稿进度 `1/3`）和 `0/2` 评委完成。
11. 在“作品与评审”进入公示状态的 `2027年软件工程创新挑战赛（自拟项目组）`，确认所有作品均已完成评分、平均分 `84.85`，再进入“成绩排名”点击“导出 Excel”，确认下载文件可打开。
12. 如需展示 AI：先确认独立 GPU 模型服务已启动且 `AI_ENABLED=true`，再打开届次详情中的 AI 规则助手，询问报名截止、队伍人数、报名资格和材料要求。
13. 普通停止时保留数据卷：
   ```powershell
   docker compose -p contestdeploy -f app/docker/docker-compose.yml --env-file app/docker/.env --profile deploy down
   ```
   只有明确需要清空演示环境时才执行部署脚本并指定 `-Clean`；自动化环境才显式增加 `-ForceClean`。

新增演示账号的密码哈希复用现有开发账号：`teacher_demo`、`reviewer_a`、`reviewer_b` 与 `admin_demo` 同密码；`student_c`、`student_d`、`student_e`、`student_f`、`student_g`、`student_h`、`student_i`、`student_j`、`student_school_pending` 与 `student_a` 同密码；`student_b` 继续使用原有密码。
