# HabitRaid

![Status](https://img.shields.io/badge/status-scaffold-blue)
![Android](https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-3DDC84)
![Backend](https://img.shields.io/badge/backend-.NET%2010-512BD4)
![Database](https://img.shields.io/badge/database-PostgreSQL%2017-4169E1)

HabitRaid 是一个 Android 习惯管理与小队协作项目。用户通过有效打卡获得行动点，在七日副本中使用行动点攻击 Boss 或支援队友。Agent 提供打卡方案草稿，用户确认后才能保存为正式方案。

## 个人 AI 模型设置

在「我的」打开「AI 模型设置」，填写兼容 OpenAI Chat Completions 的公网 HTTPS 网关地址（例如 `https://agi.tongji.edu.cn/v1`）、模型名和个人 API 密钥。网关地址不含 `/chat/completions`。更换网关时需重新输入密钥。

习惯建议和周报生成均使用当前账号的配置。每周一北京时间 00:00 后，后台自动生成上周报告。打开周报只读取数据，不会额外消耗模型额度。未配置或清除后，仍可手动设置习惯、查看统计和已生成的周报。部署环境不提供共享模型密钥。服务端按账号加密保存个人密钥，部署时应保留数据保护密钥卷，并通过 HTTPS 提供应用 API。仅在本机调试时使用模拟器的 HTTP 地址和测试凭据。

## 仓库目录

```text
.
├── .github/
│   ├── workflows/ci.yml                  # API 与 PostgreSQL 集成测试、Android 单测任务与 APK 构建
│   ├── ISSUE_TEMPLATE/                   # bug.md 报缺陷，work-item.md 派开发任务
│   └── pull_request_template.md          # PR 的验收证据、设计差异与复测记录
├── android/                              # Kotlin / Jetpack Compose 客户端
│   ├── app/
│   │   ├── build.gradle.kts              # 应用依赖、SDK 版本与编译选项
│   │   └── src/
│   │       ├── debug/AndroidManifest.xml # 调试版网络访问配置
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
│   │   ├── Raids/                       # 副本与战斗
│   │   ├── Agent/                       # 打卡方案建议与草稿
│   │   ├── Notifications/               # 通知
│   │   └── Administration/              # 管理功能
│   ├── Persistence/
│   │   ├── HabitRaidDbContext.cs         # EF Core 实体映射与约束
│   │   ├── CreateAccounts.cs             # 创建 PostgreSQL 账号表的首个迁移
│   │   └── DatabaseHealthCheck.cs        # 数据库就绪检查
│   ├── Realtime/RaidHub.cs               # SignalR 副本实时通信入口
│   ├── Properties/launchSettings.json    # 本地启动配置
│   ├── appsettings.json                  # 服务默认配置
│   └── HabitRaid.Api.csproj              # .NET 项目与 NuGet 依赖
├── deploy/
│   ├── Dockerfile                        # 构建 API 容器镜像
│   └── nginx.conf                        # 开发环境反向代理
├── scripts/
│   ├── start-dev.ps1                     # Windows 本地开发启动入口
│   └── test-account.py                   # 注册、登录与账号鉴权集成测试
├── docs/
│   ├── diagrams/                       # 分类设计图、可编辑源文件与文档图号索引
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
│   │   └── DATABASE.md                   # 数据库范式、约束、事务与迁移
│   ├── setup/DEVELOPMENT.md              # 环境搭建、构建命令与安卓预览
│   ├── contributing/CONTRIBUTING.md      # Issue、分支、提交与 PR 规范
│   └── logs/DEV_LOG.md                   # 开发日志与设计变更理由
├── .env.example                          # Compose 本地环境变量示例
├── .dockerignore                         # Docker 构建上下文排除项
├── .gitattributes                        # Git 文件处理规则
├── .gitignore                            # 本地环境、临时文件与构建产物排除项
├── compose.yaml                          # API、PostgreSQL 与 Nginx 服务编排
├── HabitRaid.slnx                        # .NET 解决方案入口
└── README.md                             # 仓库首页
```

## 文档与协作

- **准备开发环境**：安装依赖、启动 API 与 PostgreSQL、构建 APK 并用模拟器预览。[开发环境与构建](docs/setup/DEVELOPMENT.md)
- **领取任务**：按用户功能安排迭代，每条 Issue 指定一位负责人和一个可验证的结果。[两周推进计划](docs/project/ASSIGNMENT_3_PLAN.md)
- **实现功能**：模块分层、代码命名、HTTP 契约和数据库迁移统一参照[工程规约](docs/standards/README.md)。
- **提交变更**：从 Issue 开分支，在 PR 附验证结果与设计差异，解决评审意见并完成验收后合并。[贡献指南](docs/contributing/CONTRIBUTING.md) · [开发日志](docs/logs/DEV_LOG.md)

## 当前进度

API 提供存活探针、PostgreSQL 就绪探针、模块清单和空的 Raid Hub。Android 调试版支持邮箱注册、登录和退出，并通过受保护的接口获取当前账户。后端已建账号、登录状态、习惯和正式打卡方案的数据表；登录状态与认证流程的联动、习惯业务接口及其余业务模块仍待实现。

后续按 SRS 和作业 2 设计推进。打卡发点、副本扣点和奖励结算应分别保持事务一致性，重复请求通过 requestId 去重，副本启动时锁定参与名单及规则版本。Agent 输入限定为授权字段，用户可在模型不可用时手动配置。

**主题标签** `android` `jetpack-compose` `aspnet-core` `postgresql` `signalr` `habit-tracker`

[浏览设计图册](docs/diagrams/README.md)
