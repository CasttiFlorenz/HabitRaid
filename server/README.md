# HabitRaid 服务端

服务端是一个按业务划分模块的 ASP.NET Core 10 应用。HTTP 接口、SignalR 和后台任务运行在同一进程，数据存于 PostgreSQL 17。

## 从一次请求读起

从 [Program.cs](HabitRaid.Api/Program.cs) 查看服务注册、认证和路由。以图文审核为例，从 [CheckInEndpoints.cs](HabitRaid.Api/Modules/CheckIns/Presentation/CheckInEndpoints.cs) 找到提交入口，沿 [CheckInService.Reviews.cs](HabitRaid.Api/Modules/CheckIns/Application/CheckInService.Reviews.cs) 查看成员校验、投票和计奖，再到 [ReviewAccess.cs](HabitRaid.Api/Modules/CheckIns/Application/ReviewAccess.cs) 核对谁可以读取记录和图片。

| 要改的功能 | 从哪里开始 |
| --- | --- |
| 注册、登录、资料与会话 | [Identity](HabitRaid.Api/Modules/Identity/) 的 `Presentation/` 和 `Application/` |
| 习惯配置、目标生效时间 | [Habits](HabitRaid.Api/Modules/Habits/) 的 `PlanConfiguration.cs`、`PlanRepository.cs` |
| 打卡、计时、行动点与每周统计 | [CheckIns/Application](HabitRaid.Api/Modules/CheckIns/Application/) 的 `CheckInService*.cs` |
| 组队、邀请、成员权限 | [Squads](HabitRaid.Api/Modules/Squads/) 的 `Presentation/` 和 `Application/` |
| 备战、战斗、夜袭与结算 | [Raids](HabitRaid.Api/Modules/Raids/) 的 `Application/`、`Domain/`。实时订阅见 [RaidHub.cs](HabitRaid.Api/Realtime/RaidHub.cs) |
| 经验、物品与结算通知 | [Rewards](HabitRaid.Api/Modules/Rewards/) 和 [Notifications](HabitRaid.Api/Modules/Notifications/) |
| 个人模型、习惯建议与周报 | [Agent](HabitRaid.Api/Modules/Agent/README.md)。周一排队见 `WeeklyReportScheduler.cs`，消费任务见 `WeeklyReportWorker.cs` |

表结构从 [Persistence](HabitRaid.Api/Persistence/) 的 `HabitRaidDbContext*.cs` 查起。修改映射后按[数据库规约](../docs/standards/DATABASE.md)新增迁移。接口变更同时核对 [API 文档](../docs/standards/API.md)和 [Android 数据层](../android/app/src/main/java/com/habitraid/app/data/)。

## 启动与验证

以下 PowerShell 命令均从仓库根目录执行。按[环境指南](../docs/setup/DEVELOPMENT.md)准备 Docker 和 `.env` 后，运行 `.\scripts\start-dev.ps1`。访问 `http://127.0.0.1:8080/health/ready`，返回 200 表示服务已就绪。

本机安装 .NET 10 SDK 后，可按改动范围运行对应测试。测试项目是可执行程序。

```powershell
dotnet build server/HabitRaid.Api
dotnet run --project server/HabitRaid.Identity.Tests
dotnet run --project server/HabitRaid.Habits.Tests
dotnet run --project server/HabitRaid.CheckIns.Tests
dotnet run --project server/HabitRaid.Agent.Tests
dotnet run --project server/HabitRaid.Raids.Tests -- --unit
```

副本数值模拟使用 `--balance` 替换 `--unit`。并发、迁移和故障恢复需要独立 PostgreSQL 测试库，运行方式见 [CI](../.github/workflows/ci.yml)。
