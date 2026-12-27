# 本地部署与排障

[仓库首页](../README.md) / [开发工具与构建](../docs/setup/DEVELOPMENT.md) / [后端模块](../server/README.md)

[compose.yaml](../compose.yaml) 在本机启动三个服务。所有命令从仓库根目录执行。

| 服务 | 访问方式 | 职责 |
| --- | --- | --- |
| `proxy` | 主机 `127.0.0.1:8080`，模拟器 `10.0.2.2:8080` | [Nginx](nginx.conf) 转发 HTTP 请求和 SignalR 升级连接 |
| `api` | 容器网络 `api:8080` | [构建 ASP.NET Core 镜像](Dockerfile)，数据库就绪后应用迁移 |
| `db` | 容器网络 `db:5432` | PostgreSQL 17，数据库和用户均为 `habitraid` |

## 配置

首次启动时复制 [.env.example](../.env.example) 为 `.env`。已有配置无需覆盖。

| 变量 | 用途 |
| --- | --- |
| `POSTGRES_PASSWORD` | 初始化数据库并供 API 连接。已有数据卷时，仅改环境变量不会更新库内密码 |
| `RESEND_API_KEY`、`RESEND_FROM` | 发信密钥与发件地址。使用真实邮箱注册和找回密码时配置 |
| `ACCOUNT_RECOVERY_RESET_LINK_BASE_URL` | 重置链接基础地址，需能从收信设备访问 |

[个人模型配置](../README.md#个人-ai-模型设置)在应用内完成。请勿把个人密钥填入仓库配置或提交到 Git。

## 启动与停止

```powershell
docker compose config --quiet
docker compose up --build -d
docker compose ps
curl.exe -f --retry 20 --retry-all-errors --retry-delay 1 http://127.0.0.1:8080/health/ready
```

就绪检查返回 HTTP 200 后运行客户端。停止服务使用 `docker compose down`。保留 `postgres-data` 和 `data-protection-keys` 两个卷，前者保存业务数据，后者保存解密个人模型密钥需要的密钥环。备份和恢复时两者必须配套。

## 常见问题

| 现象 | 先检查 |
| --- | --- |
| 启动时报 8080 已占用 | 用 `docker ps` 检查是否已有其他环境占用该端口 |
| 存活检查成功，就绪检查失败 | 运行 `docker compose logs --tail=80 db api`，确认数据库健康、密码匹配、迁移完成 |
| 主机能连，模拟器不能连 | 确认使用调试包和 `10.0.2.2`，检查构建时是否覆盖了 `apiBaseUrl` |
| 无法收到验证码 | 检查发件地址与密钥，更新配置后运行 `docker compose up -d api` |

该编排只绑定本机回环地址。对外部署需单独配置 HTTPS、访问控制与备份。
