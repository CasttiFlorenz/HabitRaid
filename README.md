# HabitRaid

[![CI](https://github.com/CasttiFlorenz/HabitRaid/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/CasttiFlorenz/HabitRaid/actions/workflows/ci.yml)
![Android](https://img.shields.io/badge/Android-8.0%2B-287852)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-6152D9)
![Backend](https://img.shields.io/badge/ASP.NET%20Core-10-512BD4)
![Database](https://img.shields.io/badge/PostgreSQL-17-4169E1)

**同济大学 2026 年秋季学期《系统分析与设计》课程项目**

HabitRaid 是一款支持小队协作的 Android 习惯管理应用。你可以独立记录每天的习惯，按周回顾进度，也可以邀请队友审核图文打卡，用打卡获得的行动点共同挑战「Habits守护者」。

[快速启动](#快速启动)　[仓库目录](#仓库目录)　[项目文档](docs/README.md)　[贡献指南](CONTRIBUTING.md)　[变更记录](CHANGELOG.md)

| 图文互审 | 个人周报 | 小队战斗 | 副本结算 |
| :---: | :---: | :---: | :---: |
| ![队友查看跑步记录并审核](docs/assets/screens/review.png) | ![按习惯查看每周进度](docs/assets/screens/week.png) | ![鼓舞加成与夜袭预告](docs/assets/screens/battle.png) | ![个人贡献与奖励](docs/assets/screens/settlement.png) |

## 功能一览

- **个人习惯**　设置计次、计时或图文打卡目标。按日期查看打卡详情、审核记录与行动点收支。
- **小队互审**　通过邀请码加入小队。图文打卡可跨小队邀请审核人，一人通过即生效。跨周后未决申请过期。
- **副本挑战**　队长选择难度和时长，成员确认参战。每日达标积累鼓舞，攻击、防御、支援与救援可获得贡献。到期或全员倒下时按个人贡献与难度结算。
- **AI 辅助**　根据目标生成习惯草案，确认后生效。周报展示完成情况，并结合上一周的记录给出频率和时间安排建议。

新建与启动副本仅支持[限时贡献挑战](docs/standards/RAID_PREPARATION.md)（`timed-contribution`）。升级前已启动的击杀制场次按原规则完成，历史战报保留。尚未启动的旧备战需由队长重新配置，成员重新确认。

## 快速启动

准备 Docker Desktop（Linux 容器）、PowerShell 和 Android Studio。Android SDK 与 JDK 版本见[开发环境与构建](docs/setup/DEVELOPMENT.md)。

**1. 配置本地环境。** 在仓库根目录执行，已有的 `.env` 会保留。

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
```

在 `.env` 设置 `POSTGRES_PASSWORD`。首次使用邮箱注册前，还需配置 [Resend 发信参数](deploy/README.md)。启动服务不需要模型密钥。

**2. 启动数据库、API 和反向代理。**

```powershell
.\scripts\start-dev.ps1
```

脚本会等待[就绪检查](http://127.0.0.1:8080/health/ready)返回 200。若启动失败，先运行 `docker compose ps` 和 `docker compose logs --tail=80 api proxy db`。

**3. 运行 Android 应用。** 用 Android Studio 打开 `android/`，选择模拟器并运行 `app`。调试版通过 `http://10.0.2.2:8080/` 访问宿主机。结束调试后，在仓库根目录运行 `docker compose down` 保留数据并停止服务。

## 个人 AI 模型设置

在「我的」进入「AI 模型设置」，填写兼容 Chat Completions 的公网 HTTPS 网关、模型名称和个人密钥。网关填写到版本路径，例如 `https://agi.tongji.edu.cn/v1`。更换网关需重新输入密钥。

应用不提供共享密钥。未配置时仍可手动创建习惯、查看进度和历史周报。配置后，后台于每周一北京时间 00:00 起自动生成上周报告，查看报告不会再次调用模型。

## 仓库目录

| 目录 | 内容 | 常用入口 |
| --- | --- | --- |
| [android/](android/README.md) | Kotlin、Compose 界面、状态与数据访问 | [应用入口](android/app/src/main/java/com/habitraid/app/MainActivity.kt) |
| [server/](server/README.md) | ASP.NET Core 模块、SignalR、EF Core 及测试 | [服务入口](server/HabitRaid.Api/Program.cs) |
| [deploy/](deploy/README.md) | API 镜像、Nginx 与运行配置 | [Compose 编排](compose.yaml) |
| [scripts/](scripts/README.md) | 启动、测试数据准备和场景验收 | [一键启动](scripts/start-dev.ps1) |
| [docs/](docs/README.md) | 课程文档、规约、图册和测试证据 | [项目概况](docs/project/OVERVIEW.md) |
| [.github/](.github/) | CI、Issue 状态自动化和协作模板 | [工作流](.github/workflows/) |

<details>
<summary>展开完整目录导航</summary>

```text
.
├── .config/dotnet-tools.json                  # 本地 .NET 工具
├── .github/
│   ├── ISSUE_TEMPLATE/                       # 开发事项与缺陷模板
│   ├── workflows/                            # 持续集成与任务状态同步
│   └── pull_request_template.md              # 验收与复测清单
├── android/
│   ├── app/
│   │   ├── build.gradle.kts                  # SDK、依赖与调试参数
│   │   └── src/
│   │       ├── main/java/com/habitraid/app/  # 应用入口、ui、data
│   │       ├── main/res/                     # 主题、图标与游戏资源
│   │       ├── debug/                        # 调试网络配置
│   │       ├── test/                         # JVM 单元测试
│   │       └── androidTest/                  # 设备测试
│   ├── gradle/wrapper/                       # 固定 Gradle 版本
│   └── gradlew.bat                           # Windows 构建入口
├── server/
│   ├── HabitRaid.Api/
│   │   ├── Modules/                          # 账号、习惯、打卡、小队、副本、奖励与 Agent
│   │   ├── Persistence/                      # 数据库上下文、实体映射与迁移
│   │   ├── Realtime/                         # SignalR 战况订阅
│   │   ├── Testing/                          # 测试时钟
│   │   └── Program.cs                        # 依赖注册与路由
│   └── HabitRaid.*.Tests/                    # 后端分模块测试
├── deploy/
│   ├── Dockerfile                            # API 镜像
│   └── nginx.conf                            # HTTP 与实时连接代理
├── scripts/                                  # 按用途查阅目录内 README
├── docs/
│   ├── assets/screens/                       # 首页演示截图
│   ├── baseline/                             # SRS 与 Design 原稿
│   ├── diagrams/                             # 分类插图与可编辑源文件
│   ├── project/                              # 概况、选型与课程计划
│   ├── setup/                                # 开发环境与构建
│   ├── standards/                            # 架构、接口和数据库规约
│   ├── testing/                              # 测试索引及原始验收证据
│   └── logs/                                 # 开发日志和决策理由
├── .env.example                              # 本机配置示例
├── compose.yaml                              # 本地服务
├── compose.data-model-test.yaml              # 数据模型测试
├── HabitRaid.slnx                            # .NET 解决方案
├── CHANGELOG.md                              # 版本变化
├── CONTRIBUTING.md                           # Git 协作流程
└── README.md                                 # 仓库首页
```

</details>

## 进一步阅读

- **了解设计**　[需求规格](docs/baseline/SRS.docx) / [系统设计](docs/baseline/Design.docx) / [设计图册](docs/diagrams/README.md) / [技术选型](docs/project/TECHNOLOGY.md)
- **参与开发**　[工程规约](docs/standards/README.md) / [接口契约](docs/standards/API.md) / [数据库](docs/standards/DATABASE.md) / [开发日志](docs/logs/DEV_LOG.md)
- **复查交付**　[测试与验收](docs/testing/README.md) / [持续集成](https://github.com/CasttiFlorenz/HabitRaid/actions) / [提交问题](https://github.com/CasttiFlorenz/HabitRaid/issues/new/choose)
