# 开发环境与构建

[本地部署与排障](../../deploy/README.md) / [Android 开发](../../android/README.md) / [服务端开发](../../server/README.md) / [验收命令](../../scripts/README.md)

## 工具链

| 工具 | 版本及用途 |
| --- | --- |
| Git | 本地版本控制 |
| .NET SDK | 10.0，构建 ASP.NET Core、REST 和 SignalR |
| JDK | 17 或 21，产出 Java 17 字节码 |
| Gradle / AGP | 8.11.1 / 8.9.2 |
| Android SDK | Platform 35、Build-Tools 35.0.0、Platform-Tools |
| Docker Desktop / Compose | 以 Linux 容器运行 PostgreSQL、API 和 Nginx |
| Python | 3.11 或更高版本，运行集成测试脚本 |

Android 最低支持 API 26。Gradle Wrapper 解析 Kotlin 2.1.20、Compose、Retrofit、OkHttp、Room、DataStore 和 SignalR 等依赖。后端通过 NuGet 还原 EF Core 10.0.9、Npgsql EF Core 提供程序 10.0.0 和 SkiaSharp 4.159.0。数据库结构由 EF Core 迁移维护。

## 本机 API

以下命令适用于本机编译与存活检查。完整联调优先使用[容器部署](#容器部署)，不需要同时启动两套 API。未配置 `Database__Host` 时，仅能检查存活和模块清单，就绪探针返回 503，业务路由未注册。SignalR 副本订阅需要有效登录凭据。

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
```

## Android

通过 Android Studio 的 SDK Manager 安装上表列出的 SDK 组件，或在有 JDK 17 或 21 的环境下通过 `sdkmanager --sdk_root=<SDK路径> "platforms;android-35" "build-tools;35.0.0" "platform-tools"` 安装缺少的组件，并完成 `sdkmanager --licenses`。已有的 Platform-Tools 可继续使用。

将 `JAVA_HOME` 指向 JDK 17 或 21，`ANDROID_HOME` 指向完整 SDK。也可在 `android/local.properties` 写入 `sdk.dir=C:/path/to/Android/Sdk`。在 Android Studio 打开 `android/`，或在 PowerShell 构建：

```powershell
.\android\gradlew.bat -p android :app:assembleDebug :app:testDebugUnitTest
```

APK 位于 `android/app/build/outputs/apk/debug/app-debug.apk`。使用 Android 模拟器运行调试包，运行下节的 Compose 容器，模拟器通过 `http://10.0.2.2:8080/` 连接。调试清单允许 HTTP，发布版本应配置 HTTPS 后端地址。

隔离验收可通过 Gradle 属性同时配置 REST 和 SignalR 地址，以及独立包名和应用名称：

```powershell
.\android\gradlew.bat -p android :app:assembleDebug '-PapiBaseUrl=http://10.0.2.2:19080/' '-PacceptanceApplicationId=com.habitraid.acceptance.fresh' '-PacceptanceAppName=HabitRaid 新注册验收'
```

空库真实邮箱注册、最小首胜和既有队伍的双端启动步骤见[空库注册与备战启动验收操作说明](../testing/空库注册与备战启动验收/README.md)。

## 容器部署

启动 Docker Desktop 的 Linux 引擎，在仓库根目录运行：

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
```

在 `.env` 中设置 `POSTGRES_PASSWORD`。真实邮箱发码需配置 `RESEND_API_KEY` 和 `RESEND_FROM`，找回密码还需核对 `ACCOUNT_RECOVERY_RESET_LINK_BASE_URL`。个人模型密钥在 Android「我的」中设置，详见[个人 AI 模型设置](../../README.md#个人-ai-模型设置)。不要提交真实凭据。

```powershell
docker compose config --quiet
docker compose up --build -d
docker compose ps
curl.exe -f --retry 20 --retry-all-errors --retry-delay 1 http://127.0.0.1:8080/health/ready
curl.exe -f http://127.0.0.1:8080/health/live
```

用完执行 `docker compose down`。数据库仅在容器网络内可达。Compose 项目有两个持久卷，`postgres-data` 保存业务数据，`data-protection-keys` 保存解密个人模型密钥所需的密钥环。备份、恢复时要同时保留两者。`down -v` 会删除卷，只能对可丢弃的隔离测试项目使用。

`.tooling/`、`.env`、本机 SDK 路径、编辑器配置、签名文件及构建输出都由 `.gitignore` 排除。

## 账号与习惯联调

本机调用地址为 `http://127.0.0.1:8080`，Android 模拟器使用 `http://10.0.2.2:8080`。请求字段、响应、鉴权和失败处理见 [HTTP API 契约](../standards/API.md)。

PostgreSQL 运行在 Compose 的 `db` 服务，数据库名为 `habitraid`。实际卷名含 Compose 项目前缀。API 启动时应用缺少的 EF Core 迁移。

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

### 其他场景验收

以下脚本各自启动隔离测试环境。在新终端从仓库根目录按需执行。周报测试使用模拟网关，不需要真实模型密钥。

```powershell
python scripts/test-agent-draft.py
python scripts/test-weekly-report-acceptance.py
python scripts/test-challenge-reviews.py
```

## Windows 一键启动与 Android 预览

只启动服务时，在仓库根目录运行 `.\scripts\start-dev.ps1`。使用常规 Android Studio SDK 时直接从 IDE 启动客户端。以下 `-Android` 选项只适合按脚本约定准备了本地 `.tooling/` 的工作区。

```powershell
.\scripts\start-dev.ps1 -Android
```

脚本会启动 PostgreSQL、API 和 Nginx，等待数据库就绪，打开 HabitRaid_API_35 模拟器，再构建并安装调试版。脚本固定使用 `emulator-5554`。仅在 `.tooling/gradle-cache` 已缓存全部依赖时追加 `-Offline`。

该脚本从 `.tooling/android-user/avd` 读取虚拟设备。新环境可通过 Android SDK 命令行工具安装 emulator 和 system-images;android-35;default;x86_64。将 `ANDROID_HOME` 指向 `.tooling/android-sdk`，`ANDROID_AVD_HOME` 指向 `.tooling/android-user/avd`，然后执行以下命令。

```powershell
'no' | & "$env:ANDROID_HOME/cmdline-tools/latest/bin/avdmanager.bat" create avd -n HabitRaid_API_35 -k 'system-images;android-35;default;x86_64' -d pixel_6
```

可运行 .tooling/android-sdk/emulator/emulator.exe -accel-check 检查 Windows 虚拟化支持。
