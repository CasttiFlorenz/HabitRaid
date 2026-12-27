# HabitRaid

[![HabitRaid CI](https://github.com/CasttiFlorenz/HabitRaid/actions/workflows/ci.yml/badge.svg)](https://github.com/CasttiFlorenz/HabitRaid/actions/workflows/ci.yml)
![Android](https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-3DDC84)
![Backend](https://img.shields.io/badge/backend-.NET%2010-512BD4)
![Database](https://img.shields.io/badge/database-PostgreSQL%2017-4169E1)

HabitRaid 是一款将个人习惯管理与小队协作结合的 Android 应用。用户可以独立记录习惯，也可以将打卡获得的行动点用于小队副本。

## 快速启动

1. 启动 Docker Desktop 的 Linux 引擎。在仓库根目录将 `.env.example` 复制为 `.env`，保留已有配置。真实邮箱注册需要配置发信服务。
2. 在 PowerShell 运行 `.\scripts\start-dev.ps1`，等待 `http://127.0.0.1:8080/health/ready` 返回 200。
3. 用 Android Studio 打开 `android/`，选择模拟器运行 `app` 调试版。默认服务地址为 `http://10.0.2.2:8080/`。

容器部署、独立构建与测试见[开发环境与构建](docs/setup/DEVELOPMENT.md)。

## 个人 AI 模型设置

在「我的」打开「AI 模型设置」，填写兼容 OpenAI Chat Completions 的公网 HTTPS 网关地址（例如 `https://agi.tongji.edu.cn/v1`）、模型名和个人 API 密钥。网关地址不含 `/chat/completions`。更换网关时需重新输入密钥。

习惯建议和周报生成均使用当前账号的配置。每周一北京时间 00:00 后，后台自动生成上周报告。打开周报只读取数据，不会额外消耗模型额度。未配置或清除后，仍可手动设置习惯、查看统计和已生成的周报。部署环境不提供共享模型密钥。服务端按账号加密保存个人密钥，部署时应保留数据保护密钥卷，并通过 HTTPS 提供应用 API。仅在本机调试时使用模拟器的 HTTP 地址和测试凭据。

## 仓库目录

```text
.
├── .config/dotnet-tools.json             # 本地 .NET 工具清单
├── .github/
│   ├── workflows/ci.yml                  # API 与 PostgreSQL 集成测试、Android 单测任务与 APK 构建
│   ├── workflows/issue-status.yml        # 根据 GitHub 依赖更新任务状态
│   ├── ISSUE_TEMPLATE/                   # bug.md 报缺陷，work-item.md 派开发任务
│   └── pull_request_template.md          # PR 的验收证据、设计差异与复测记录
├── android/                              # Kotlin / Jetpack Compose 客户端
│   ├── app/
│   │   ├── build.gradle.kts              # 应用依赖、SDK 版本与编译选项
│   │   └── src/
│   │       ├── debug/AndroidManifest.xml # 调试版网络访问配置
│   │       ├── test/                     # JVM 单元测试
│   │       ├── androidTest/              # 设备与模拟器测试
│   │       └── main/
│   │           ├── AndroidManifest.xml   # 应用权限与启动 Activity
│   │           └── java/com/habitraid/app/
│   │               ├── MainActivity.kt           # 应用入口与 Compose 界面
│   │               ├── ui/HomeViewModel.kt       # 首页与登录界面状态
│   │               └── data/ServerRepository.kt  # Retrofit 接口与账号数据访问
│   ├── gradle/wrapper/                   # 固定 Gradle 发行版本与校验值
│   ├── gradlew                           # Linux、macOS 与 CI 的 Gradle 入口
│   ├── gradlew.bat                       # Windows 的 Gradle 入口
│   ├── gradle.properties                 # Android 工程构建属性
│   └── settings.gradle.kts               # 模块声明与依赖仓库
├── server/HabitRaid.Api/                 # ASP.NET Core 后端
│   ├── Program.cs                        # 服务注册、中间件与路由入口
│   ├── Modules/
│   │   ├── ModuleCatalog.cs              # 业务模块清单
│   │   ├── Identity/                     # 账号模块
│   │   │   ├── Presentation/             # HTTP 接口、鉴权响应
│   │   │   ├── Application/              # 注册与登录用例、仓储接口
│   │   │   ├── Domain/                   # Account 实体
│   │   │   └── Infrastructure/           # EF Core 账号仓储
│   │   ├── Habits/                       # 习惯与打卡方案
│   │   ├── CheckIns/                     # 打卡记录与证据
│   │   ├── Rewards/                      # 行动点与奖励
│   │   ├── Squads/                       # 小队与成员
│   │   ├── Raids/                        # 备战、挑战、结算与历史
│   │   ├── Agent/                        # 个人模型设置、方案草稿与周报
│   │   ├── Notifications/                # 通知
│   │   └── Administration/               # 管理模块预留说明
│   ├── Persistence/
│   │   ├── HabitRaidDbContext.cs         # EF Core 实体映射与约束
│   │   ├── CreateAccounts.cs             # 创建 PostgreSQL 账号表的首个迁移
│   │   └── DatabaseHealthCheck.cs        # 数据库就绪检查
│   ├── Realtime/RaidHub.cs               # 鉴权后的 SignalR 战况订阅
│   ├── Testing/                          # 测试环境的可控时钟
│   ├── Properties/launchSettings.json    # 本地启动配置
│   ├── appsettings.json                  # 服务默认配置
│   └── HabitRaid.Api.csproj              # .NET 项目与 NuGet 依赖
├── server/HabitRaid.*.Tests/             # Identity、Habits、CheckIns、Raids、Agent 测试项目
├── deploy/
│   ├── Dockerfile                        # 构建 API 容器镜像
│   └── nginx.conf                        # 开发环境反向代理
├── scripts/
│   ├── start-dev.ps1                     # Windows 本地开发启动入口
│   └── test-*.py                         # API、数据迁移、Android 与业务场景验收
├── docs/
│   ├── diagrams/                         # 分类设计图、可编辑源文件与文档图号索引
│   ├── README.md                         # 文档索引
│   ├── SRS.docx                          # 软件需求规格说明书
│   ├── Design.docx                       # 系统设计文档
│   ├── project/
│   │   ├── OVERVIEW.md                   # 项目概况与实现状态
│   │   ├── TECHNOLOGY.md                 # 技术选型及设计边界
│   │   └── ASSIGNMENT_3_PLAN.md          # 两周迭代计划、验收与缺陷处理流程
│   ├── standards/
│   │   ├── README.md                     # 工程规约索引
│   │   ├── ARCHITECTURE.md               # 模块分层、代码职责与命名
│   │   ├── API.md                        # HTTP 路由、请求响应与错误约定
│   │   ├── DATABASE.md                   # 数据库范式、约束、事务与迁移
│   │   ├── ANDROID_READ_CONTRACTS.md     # 客户端读取契约
│   │   ├── CHALLENGE_REVIEWS.md          # 限时挑战与图文互审
│   │   └── RAID_*.md                     # 备战、战斗与结算接口
│   ├── testing/                          # 分场景的验收记录与复测材料
│   ├── setup/DEVELOPMENT.md              # 环境搭建、构建命令与安卓预览
│   ├── contributing/CONTRIBUTING.md      # Issue、分支、提交与 PR 规范
│   └── logs/DEV_LOG.md                   # 开发日志与设计变更理由
├── CHANGELOG.md                          # 版本变更记录
├── .env.example                          # Compose 本地环境变量示例
├── .dockerignore                         # Docker 构建上下文排除项
├── .gitattributes                        # Git 文件处理规则
├── .gitignore                            # 本地环境、临时文件与构建产物排除项
├── compose.yaml                          # API、PostgreSQL 与 Nginx 服务编排
├── HabitRaid.slnx                        # .NET 解决方案入口
└── README.md                             # 仓库首页
```

## 当前功能

- **账号与资料** 支持邮箱验证注册、登录与退出、密码找回、资料编辑和装饰物品管理。
- **习惯与打卡** 支持计次、计时和图文互审。可跨小队选择审核人，查看每周进度、打卡历史与行动点流水。
- **小队与副本** 支持创建小队、邀请码入队和成员备战。限时挑战中可攻击、防御或支援队友，查看夜袭预告、鼓舞效果、贡献排名和结算记录。
- **AI 辅助** 生成习惯方案草稿，用户确认后生效。周报结合习惯统计给出调整建议。

## 文档与协作

[文档索引](docs/README.md) / [设计图册](docs/diagrams/README.md) / [工程规约](docs/standards/README.md) / [贡献指南](docs/contributing/CONTRIBUTING.md) / [开发日志](docs/logs/DEV_LOG.md)

**主题标签** `android` `jetpack-compose` `aspnet-core` `postgresql` `signalr` `habit-tracker`
