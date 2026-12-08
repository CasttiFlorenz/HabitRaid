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

Android 暂以 API 26 为最低版本。Gradle 会解析 Kotlin 2.1.20、Compose BOM、Lifecycle、Retrofit、OkHttp、Room 和 DataStore。后端使用 .NET 共享框架和 EF Core／Npgsql 10.0.0。账号、登录状态、习惯和正式打卡方案表通过 EF Core 迁移创建。证据存储将在业务实现阶段接入。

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


## 账户数据库与登录

PostgreSQL 运行在 Compose 的 db 服务，数据库名为 habitraid。数据位于 Docker 命名卷 habitraid_postgres-data。普通 docker compose down 保留数据，带 -v 会删除该卷。启动时 API 等待数据库接受连接，再依次执行账号、登录状态、习惯和打卡方案迁移。

数据库模型集成测试会分别创建空库与旧版 Accounts 库，在隔离的 Compose 项目中验证迁移、旧账号登录、外键和唯一约束。Docker Desktop 启动后，在仓库根目录运行：

```powershell
python scripts/test-data-model.py
```

脚本结束时删除自己的容器和测试卷，不使用普通开发库。

数据库查看命令：

```powershell
docker compose exec db psql -U habitraid -d habitraid
```

在 psql 中执行 `\dt` 查看表，或执行 `SELECT "Id", "Email" FROM "Accounts";` 查看账户。密码只以哈希形式保存。

Android 模拟器启动调试版后，输入邮箱和至少 8 位密码，点击注册，再用同一邮箱登录。API 提供 POST /api/v1/auth/register、POST /api/v1/auth/login 和受保护的 GET /api/v1/auth/me。登录返回短期 Bearer 令牌，客户端用它读取账户资料后丢弃，仅保留内存中的登录界面状态。容器重建后需重新登录，账户仍保存在数据库中。此开发配置使用本机 HTTP。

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
