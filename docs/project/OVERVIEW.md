# 项目概况

HabitRaid 是 Android 习惯管理与小队协作应用。目标流程为建立习惯、确认打卡方案、有效打卡获得行动点、参与七日副本并结算奖励。Agent 提供方案草稿，由用户确认后才保存为正式方案。

## 仓库目录

```text
HabitRaid/
├── android/                     Android Gradle 工程和 Wrapper
│   └── app/src/                 Compose 界面、状态管理、网络层和调试配置
├── server/HabitRaid.Api/
│   ├── Modules/                 九个业务模块，Identity 已接通
│   ├── Persistence/             EF Core、账户迁移和数据库健康检查
│   └── Realtime/                SignalR 副本 Hub 入口
├── deploy/                      API Dockerfile 和 Nginx 配置
├── scripts/                     Windows 开发启动脚本
├── docs/
│   ├── project/                 项目概况与技术选型
│   ├── setup/                   环境、构建和运行教程
│   ├── contributing/            团队协作规范
│   ├── standards/               架构、命名、API 和数据库规约
│   └── logs/                    开发日志与设计变更
├── .github/                     Issue 和 PR 模板
├── compose.yaml                 API、PostgreSQL 和 Nginx 的开发编排
├── HabitRaid.slnx                .NET 解决方案
└── README.md                    仓库入口
```

## 当前状态

- Android 调试版提供邮箱注册、登录和退出界面。登录时通过 Bearer 令牌查询当前账户，界面状态保存在内存。
- API 已接入 PostgreSQL，启动迁移创建账户表。邮箱有唯一约束，密码保存为哈希。容器验证覆盖注册、重复邮箱、错误密码和账户接口的鉴权。
- 开发环境已验证后端就绪、APK 构建和模拟器显示登录页。模拟器内的注册和登录点测仍待记录。
- 习惯、打卡、Agent、小队、副本、奖励、通知及管理模块目前以职责划分为主。SignalR 已有通信入口，副本事件同步待实现。

本机 SDK、模拟器、Gradle/NuGet 缓存、密钥和构建产物由忽略规则排除。

## 账号模块分层

Presentation 承接 HTTP 与 Bearer 响应，Application 的 IdentityService 编排注册和登录，只通过 IAccountRepository 查询或保存账号。Domain 的 Account 独立于 HTTP 与 EF Core。Infrastructure 实现数据库查询并处理邮箱唯一约束冲突。Program.cs 负责装配，共用的上下文与迁移仍在 Persistence。后续模块沿用此依赖方向，多实体写操作由用例统一控制提交边界。
