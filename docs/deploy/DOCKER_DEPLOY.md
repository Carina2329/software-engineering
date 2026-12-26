# Docker 部署说明

## 本机源码构建部署

先打开 Docker Desktop，然后在仓库根目录执行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\deploy-docker.ps1 -Tag local
```

脚本首次运行会生成 `docker/.env`，随机生成 root 数据库、RabbitMQ 和 Canal 密钥。以下五个团队变量只能由团队提供，脚本不会生成或打印：`JASYPT_ENCRYPTOR_PASSWORD`、`PAYLOAD_CRYPTO_KEY`、`DB_FIELD_EMAIL_ENCRYPT_KEY`、`DB_FIELD_EMAIL_INDEX_KEY`、`AUTH_JWT_SECRET`。`MYSQL_APP_PASSWORD` 必须与 `application-secure.yml` 中 `ENC(...)` 解密出的明文一致。

如果手动复制的 `.env` 仍带有 `replace-with-local-secret` 占位值，部署脚本会在启动前自动换成随机本地密码。五个团队密钥不会被自动生成；仍需提前通过进程环境变量或 `docker/.env` 提供。

`docker/.env`、进程环境变量均不得提交 Git。`PAYLOAD_CRYPTO_KEY` 构建 gateway 时会作为同名前端构建变量 `VITE_PAYLOAD_CRYPTO_KEY` 注入。

部署脚本固定使用 Compose 项目名 `contestdeploy`。手工执行部署态的 `docker compose ps`、`logs` 或 `down` 时也必须带 `-p contestdeploy`。脚本会在启动前检查已有 `contest-*` 容器是否属于其他 Compose 项目，并检查 gateway 主机端口是否被非本项目进程占用。后端重建完成后会自动执行 `nginx -s reload`，确保 gateway 重新解析后端容器地址。

新库初始化会先执行认证角色种子，再执行业务权限种子，最后执行 AI 与操作日志增量，避免业务菜单尚未绑定到 `ADMIN`、`TEACHER`、`REVIEWER`。演示环境还会加载 `docs/sql/2026-12-21-defense-demo-seed.sql`，为全部活跃演示届次准备赛道、作品材料和评分维度，并同时提供待教师确认、待管理员终审、已通过和学校归属待审核数据。公示演示届的全部作品均已完成评分，可查看平均分 `84.85`、成绩排名并导出 Excel；独立的评审中演示届评分截止时间仍在未来，展示评审完成、评审中和待评审三态。

部署后后端默认允许 `http://localhost:8088` 与 `http://127.0.0.1:8088` 同源访问；如通过其他主机名或局域网 IP 打开，需要在 `docker/.env` 的 `APP_CORS_ALLOWED_ORIGINS` 中加入实际来源。

### AI 助手（可选）

`AI_ENABLED` 默认是 `false`，前端会明确显示“当前未开启 AI 助手”并禁用输入。仅修改开关不足以启用真实模型，还需要：

1. 一个可访问的 OpenAI 兼容 Chat 模型服务，项目验证口径为 `Qwen3-8B-AWQ`（vLLM）；
2. 一个可访问的 OpenAI 兼容 BGE-M3 Embedding 服务；
3. 至少一次知识库入库，让 `kb_chunk_live` 别名可用。

在 `docker/.env` 中按实际模型地址配置：

```text
AI_ENABLED=true
AI_CHAT_BASE_URL=http://host.docker.internal:8000/v1
AI_CHAT_MODEL=qwen3-8b-awq
AI_EMBED_BASE_URL=http://host.docker.internal:8001/v1
AI_EMBED_MODEL=bge-m3
```

`host.docker.internal` 适用于模型服务运行在同一台 Windows/Docker Desktop 主机；如果模型运行在校内 GPU 或其他电脑，请改为该机器的可达 IP/域名，并确认 8000、8001 端口可从后端容器访问。

`docker/ai-kb/` 已提供三份演示规则文档并只读挂载到后端。首次启用模型后把 `AI_KB_INGEST_ENABLED=true`，只让 `backend-a` 执行一次入库；确认完成后再改回 `false` 或保留，重复内容会按 SHA-256 幂等处理。当前 Compose 的 `backend-a` 独立接收该开关，`backend-b` 不执行自动入库。

已验证模型需要 A10 24G 或同等级 GPU。没有可用 GPU/模型服务时保留 `AI_ENABLED=false`，不要把数据库降级回答当作真实大模型能力展示。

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

答辩电脑只需安装并启动 Docker Desktop。离线包故意不包含 `app\docker\.env`，因为该文件含有团队密钥。首次启动前，应把通过私聊、U 盘或密码管理器另行取得的 `.env` 放到离线包的 `app\docker\.env`，再双击 `Start-Contest.cmd`，或执行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\app\scripts\deploy-docker.ps1 -FromImages -PackageRoot . -Tag local -OpenBrowser
```

`Start-Contest.cmd` 不会交互索取五个团队密钥；缺少 `.env` 或任一团队密钥会在启动容器前停止。模板中的三个 `replace-with-local-secret` 占位密码会在首次部署时自动替换。

部署和自动验证成功后，`Start-Contest.cmd` 会使用系统默认浏览器打开 `http://localhost:8088`。如果系统未正确关联默认浏览器，脚本会保留已成功部署的容器并提示手动访问该地址。

离线模式会先校验 `images/contest-images.tar.sha256`，校验失败时不会执行 `docker load`。

## 清理

普通停止不会删除数据：

在仓库根目录：

```powershell
docker compose -p contestdeploy -f docker/docker-compose.yml --env-file docker/.env --profile deploy down
```

在离线包根目录：

```powershell
docker compose -p contestdeploy -f app/docker/docker-compose.yml --env-file app/docker/.env --profile deploy down
```

带 `-Clean` 会删除 Compose 命名数据卷。交互执行时必须输入 `DELETE` 才会继续；自动化环境需显式使用 `-ForceClean`。

## 验证

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-docker-deploy.ps1
```

离线包根目录执行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\app\scripts\verify-docker-deploy.ps1
```

验证脚本检查容器健康、一次性任务、网关、首页、API、浏览器 Origin 的 CORS、双后端命中、MySQL 表与关键权限、演示数据、AI 基础表、Elasticsearch 和 Flink。
