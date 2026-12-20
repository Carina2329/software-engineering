# 答辩演示顺序

1. 展示 Docker Desktop 已运行，确认离线包中 `images/contest-images.tar` 存在。
2. 双击 `Start-Contest.cmd`，输入 Jasypt 主密钥时说明输入不会显示。
3. 展示镜像加载和 Compose 启动日志。
4. 展示 MySQL 自动初始化日志：建表、权限、演示数据、Canal 账号。
5. 展示 `backend-a`、`backend-b`、`gateway`、`search-sync` 等健康状态。
6. 展示网关日志中的两个不同 `upstream_addr`。
7. 打开 `http://localhost:8088`，展示登录、搜索、推荐和文件功能。
8. 说明普通停止后数据保留，只有显式 `-Clean` 才会清空卷。
