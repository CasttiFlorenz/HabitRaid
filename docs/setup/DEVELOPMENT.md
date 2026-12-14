# 开发环境与构建

## 工具链

| 工具 | 版本及用途 |
| --- | --- |
| Git | 本地版本控制 |
| .NET SDK | 10.0，构建 ASP.NET Core、REST 和 SignalR |
| JDK | 17 或 21，产出 Java 17 字节码 |
| Gradle / AGP | 8.11.1 / 8.9.2 |
| Android SDK | Platform 35、Build-Tools 35.0.0、Platform-Tools |
| Docker Desktop / Compose | 以 Linux 容器运行 PostgreSQL、API 和 Nginx |

Android 暂以 API 26 为最低版本。Gradle 会解析 Kotlin 2.1.20、Compose BOM、Lifecycle、Retrofit、OkHttp、Room 和 DataStore。后端使用 .NET 共享框架和 EF Core／Npgsql 10.0.0。账号、登录状态、习惯和打卡方案表通过 EF Core 迁移创建。证据存储将在业务实现阶段接入。

## 本机 API

在仓库根目录运行：

```powershell
dotnet restore HabitRaid.slnx
dotnet build HabitRaid.slnx --no-restore
dotnet run --project server/HabitRaid.Api --no-launch-profile -- --urls http://127.0.0.1:5080
```

另开终端验证：

```powershell
curl.exe -f http://127.0.0.1:5080/health/live
curl.exe -f http://127.0.0.1:5080/api/v1/modules
curl.exe -f -X POST 'http://127.0.0.1:5080/hubs/raid/negotiate?negotiateVersion=1'
```

## Android

通过 Android Studio 的 SDK Manager 安装上表列出的 SDK 组件，或在有 JDK 17 或 21 的环境下通过 `sdkmanager --sdk_root=<SDK路径> "platforms;android-35" "build-tools;35.0.0" "platform-tools"` 安装缺少的组件，并完成 `sdkmanager --licenses`。已有的 Platform-Tools 可继续使用。

将 `JAVA_HOME` 指向 JDK 17 或 21，`ANDROID_HOME` 指向完整 SDK。也可在 `android/local.properties` 写入 `sdk.dir=C:/path/to/Android/Sdk`。在 Android Studio 打开 `android/`，或在 PowerShell 构建：

```powershell
cd android
.\gradlew.bat :app:assembleDebug
```

APK 位于 `android/app/build/outputs/apk/debug/app-debug.apk`。使用 Android 模拟器运行调试包，运行下节的 Compose 容器，模拟器通过 `http://10.0.2.2:8080/` 连接。调试清单允许 HTTP，发布版本应配置 HTTPS 后端地址。

## 容器部署

启动 Docker Desktop 的 Linux 引擎，在仓库根目录运行：

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
docker compose config --quiet
docker compose up --build -d
docker compose ps
curl.exe -f http://127.0.0.1:8080/health/live
curl.exe -f http://127.0.0.1:8080/health/ready
docker compose down
```

Compose 将 PostgreSQL 数据保存在命名卷，数据库仅在容器网络内可达。存活探针检查 API 进程状态。就绪探针通过 EF Core 验证数据库连接。本机单独启动 API 时，没有设置 Database__Host 会使就绪探针返回 503，存活探针和模块清单仍可使用。示例口令用于本地开发。

`.tooling/`、`.env`、本机 SDK 路径、编辑器配置、签名文件及构建输出都由 `.gitignore` 排除。

## 本机已配置的工具路径

当前 Windows 工作区复用已有的 Git、.NET SDK、JDK 21、Docker Desktop 和 Android Platform-Tools。补充安装的 Android SDK 和 Gradle 缓存位于仓库的 `.tooling/`，忽略的 `android/local.properties` 已指向本机 SDK。

在仓库根目录设置当前 PowerShell 会话即可使用已下载的缓存。

```powershell
$env:JAVA_HOME = 'C:/Program Files/Java/latest/jdk-21'
$env:GRADLE_USER_HOME = "$PWD/.tooling/gradle-cache"
$env:DOTNET_CLI_HOME = "$PWD/.tooling/dotnet"
$env:NUGET_PACKAGES = "$PWD/.tooling/nuget/packages"
```


## 账号与习惯联调

本机调用地址为 `http://127.0.0.1:8080`，Android 模拟器使用 `http://10.0.2.2:8080`。请求字段、响应、鉴权和失败处理见 [HTTP API 契约](../standards/API.md)。

PostgreSQL 运行在 Compose 的 `db` 服务，数据库名为 `habitraid`。日常开发数据位于 `habitraid_postgres-data` 卷。普通 `docker compose down` 保留该卷，带 `-v` 会删除它。API 启动时应用缺少的 EF Core 迁移。

在仓库根目录可执行下列命令进入 psql。执行 `\dt` 查看表清单。

```powershell
docker compose exec db psql -U habitraid -d habitraid
```

### 手动验证退出与重新登录

先启动当前分支的 API。使用已有测试账号，或在 Android 注册页向自己可访问的邮箱发码并注册。真实发码使用本机 `.env` 配置的 `RESEND_API_KEY` 和 `RESEND_FROM`。在 PowerShell 7 执行下面的验证步骤，令牌保存在当前终端变量中。

```powershell
$api = 'http://127.0.0.1:8080/api/v1'
$loginBody = @{
    email = Read-Host '测试账号邮箱'
    password = Read-Host '测试账号密码' -MaskInput
} | ConvertTo-Json -Compress

$login = Invoke-RestMethod "$api/auth/login" -Method Post -ContentType 'application/json' -Body $loginBody
$auth = @{ Authorization = "Bearer $($login.accessToken)" }
(Invoke-WebRequest "$api/auth/me" -Headers $auth).StatusCode                         # 200
(Invoke-WebRequest "$api/auth/logout" -Method Post -Headers $auth).StatusCode        # 204
(Invoke-WebRequest "$api/auth/me" -Headers $auth -SkipHttpErrorCheck).StatusCode     # 401

$login = Invoke-RestMethod "$api/auth/login" -Method Post -ContentType 'application/json' -Body $loginBody
$auth = @{ Authorization = "Bearer $($login.accessToken)" }
(Invoke-WebRequest "$api/auth/me" -Headers $auth).StatusCode                         # 200
Invoke-RestMethod "$api/habits" -Headers $auth
Remove-Variable loginBody,login,auth
```

### 自动化验收

| Issue | 用例与执行命令 | 断言 |
| --- | --- | --- |
| #31 | `dotnet run --project server/HabitRaid.Identity.Tests` 与 `python scripts/test-account.py` | 注册输入、合法注册、重复邮箱、验证码错误、过期与并发消费。 |
| #35、#48 | 同上 | 正确及错误登录、会话归属、退出后旧令牌失效、其他会话保留、重新登录后身份可用。 |
| #42 | `dotnet run --project server/HabitRaid.Habits.Tests` 与 `python scripts/test-habits.py` | 名称校验、初始方案、请求重放与并发幂等。 |
| #43 | `python scripts/test-habits.py` | 空列表、账号隔离、退出后查询被拒绝、重新登录后原数据仍在。 |
| 数据迁移 | `python scripts/test-data-model.py` | 空库建表、旧账号升级与登录、外键和方案版本约束。脚本管理自己的测试容器和卷。 |

单元测试使用内存替身。两个 API 集成脚本需要测试 API 和隔离 PostgreSQL，验证码由脚本直接写入测试库。在新开的 PowerShell 终端，从仓库根目录运行下面的命令。

```powershell
$env:COMPOSE_PROJECT_NAME = "habitraid-api-test-$(Get-Random)"
$env:POSTGRES_PASSWORD = 'local-integration-test-only'
$env:RESEND_API_KEY = 'local-test-key'
$composeFiles = @('-f', 'compose.yaml', '-f', 'compose.data-model-test.yaml')
try {
    docker compose @composeFiles up -d --build api
    if ($LASTEXITCODE -ne 0) { throw '测试服务启动失败' }
    $env:HABITRAID_TEST_URL = "http://$(docker compose @composeFiles port api 8080)"
    curl.exe --fail --silent --show-error --retry 20 --retry-all-errors --retry-delay 1 "$env:HABITRAID_TEST_URL/health/ready"
    if ($LASTEXITCODE -ne 0) { throw '测试 API 未就绪' }
    python scripts/test-account.py
    if ($LASTEXITCODE -ne 0) { throw '账号 API 测试失败' }
    python scripts/test-habits.py
    if ($LASTEXITCODE -ne 0) { throw '习惯 API 测试失败' }
} finally {
    docker compose @composeFiles down -v
}
```

测试结束后关闭该终端。CI 在独立容器中运行同一套测试，实际开发记录见 [开发日志](../logs/DEV_LOG.md)。

## Windows 一键启动与 Android 预览

先打开 Docker Desktop，确认 Linux 引擎已启动。在项目根目录的 PowerShell 中运行：

```powershell
.\scripts\start-dev.ps1 -Android
```

脚本会启动 PostgreSQL、API 和 Nginx，等待数据库就绪，打开 HabitRaid_API_35 模拟器，再构建并安装调试版。本机已经缓存 Android 依赖，可以追加 -Offline 跳过 Gradle 的网络检查。只启动后端时，省略 -Android。用完可关闭模拟器窗口，并运行 docker compose down 停止服务。

本项目的虚拟设备文件位于 .tooling/android-user/avd。新环境可通过 Android SDK 命令行工具安装 emulator 和 system-images;android-35;default;x86_64。将 ANDROID_HOME 指向 .tooling/android-sdk，将 ANDROID_AVD_HOME 指向 .tooling/android-user/avd，然后执行：

```powershell
'no' | & "$env:ANDROID_HOME/cmdline-tools/latest/bin/avdmanager.bat" create avd -n HabitRaid_API_35 -k 'system-images;android-35;default;x86_64' -d pixel_6
```

可运行 .tooling/android-sdk/emulator/emulator.exe -accel-check 检查 Windows 虚拟化支持。

## 小队邀请联调（#111）

Compose 自动持久化 Data Protection 密钥到 data-protection-keys 卷，用于邀请码加密副本及既有 Bearer 保护。Dockerfile 已为 /app/keys 设置应用用户权限。保持数据库与密钥卷一同备份；`docker compose down -v` 会删除两类卷，仅用于可丢弃环境。非 Compose 启动时可设置 DataProtection__KeyPath 为应用可读写的持久目录。

运行 `python scripts/test-squad-invitations.py` 创建独立测试栈，覆盖签发、预览、撤销、密钥跨容器重建和旧库升级。已有本地编译镜像时可传 `--api-image <tag>`；CI 直接使用仓库 Dockerfile。报告使用脱敏证据，不粘贴邀请码、CodeHash、密文或密钥到公开讨论或日志。
