# Docker 部署说明

## 本机源码构建部署

先打开 Docker Desktop，然后在仓库根目录执行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\deploy-docker.ps1 -Tag local
```

脚本首次运行会生成 `docker/.env`，随机生成 root 数据库、RabbitMQ 和 Canal 密钥。以下五个团队变量只能由团队提供，脚本不会生成或打印：`JASYPT_ENCRYPTOR_PASSWORD`、`PAYLOAD_CRYPTO_KEY`、`DB_FIELD_EMAIL_ENCRYPT_KEY`、`DB_FIELD_EMAIL_INDEX_KEY`、`AUTH_JWT_SECRET`。`MYSQL_APP_PASSWORD` 必须与 `application-secure.yml` 中 `ENC(...)` 解密出的明文一致。

`docker/.env`、进程环境变量均不得提交 Git。`PAYLOAD_CRYPTO_KEY` 构建 gateway 时会作为同名前端构建变量 `VITE_PAYLOAD_CRYPTO_KEY` 注入。

部署脚本会在启动前检查已有 `contest-*` 容器是否属于其他 Compose 项目，并检查 gateway 主机端口是否被非本项目进程占用。后端重建完成后会自动执行 `nginx -s reload`，确保 gateway 重新解析后端容器地址。

只检查配置：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\deploy-docker.ps1 -ConfigOnly
```

## 构建与导出离线包

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\build-deploy-images.ps1 -Tag local
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\export-deploy-package.ps1 -Tag local
```

导出包位于 `dist\contest-docker-deploy-local`。包内不包含 `docker/.env`、Jasypt 主密钥或任何本地密钥。

## 离线部署

答辩电脑只需安装并启动 Docker Desktop。复制整个离线包后双击 `Start-Contest.cmd`，或执行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\app\scripts\deploy-docker.ps1 -FromImages -PackageRoot . -Tag local
```

成功后访问 `http://localhost:8088`。

离线模式会先校验 `images/contest-images.tar.sha256`，校验失败时不会执行 `docker load`。

## 清理

普通停止不会删除数据。只有明确需要重建演示环境时才执行：

```powershell
docker compose -f docker/docker-compose.yml --profile deploy down
```

带 `-Clean` 会删除 Compose 命名数据卷。交互执行时必须输入 `DELETE` 才会继续；自动化环境需显式使用 `-ForceClean`。

## 验证

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-docker-deploy.ps1
```

验证脚本检查容器健康、一次性任务、网关、首页、API、双后端命中、MySQL、Elasticsearch 和 Flink。
