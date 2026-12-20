# JMeter 验收执行机配置记录

- 记录日期：2026-12-20（Asia/Shanghai）
- 最终 JMeter 运行时间：2026-12-20 22:16:22（Asia/Shanghai）
- 操作系统：Windows 11 x64（版本 26H2，Build 26300.10248）
- CPU：AMD Ryzen 9 7945HX with Radeon Graphics，32 个逻辑处理器
- 内存：约 15.7 GiB
- Java：17.0.4.1 LTS（64-bit）
- Node.js：v24.18.0
- JMeter：5.6.3，路径 `D:\tools\apache-jmeter-5.6.3`
- 测试入口：`http://localhost:8088`（Nginx）；后端 `http://localhost:8080`
- 依赖服务：Redis、RabbitMQ、Mailpit 本次运行正常
- Docker / Compose：本次 JMeter 运行未使用最终 Docker 部署环境；最终 Docker 部署验收仍为待完成，Compose 版本待最终部署环境补录
- 数据隔离：JMeter 运行使用临时测试库 `contest_full_flow_20261220_001`，运行结束后已删除；未操作共享库 `contest_db`
- 敏感数据：本记录及本次报告不包含 Token、Cookie、密码或密钥
