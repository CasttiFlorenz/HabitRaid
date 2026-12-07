# HabitRaid

![Status](https://img.shields.io/badge/status-scaffold-blue)
![Android](https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-3DDC84)
![Backend](https://img.shields.io/badge/backend-.NET%2010-512BD4)
![Database](https://img.shields.io/badge/database-PostgreSQL%2017-4169E1)

HabitRaid 是一个 Android 习惯管理与小队协作项目。用户通过有效打卡获得行动点，在七日副本中使用行动点攻击 Boss 或支援队友。Agent 提供打卡方案草稿，用户确认后才能保存为正式方案。

## 目录

| 路径 | 职责 |
| --- | --- |
| `android/` | Compose 应用、ViewModel／StateFlow 和 Retrofit 数据访问 |
| `server/HabitRaid.Api/` | ASP.NET Core 模块化单体、REST 和 SignalR |
| `scripts/` | Windows 开发启动脚本与账号接口集成测试 |
| `docs/` | 需求与设计、迭代计划、工程规约、环境教程和开发日志 |
| `.github/` | Issue、PR 模板及 GitHub Actions 工作流 |
| `deploy/`、`compose.yaml` | API 镜像、Nginx 反向代理和 PostgreSQL 开发服务 |
| [开发环境与构建](docs/setup/DEVELOPMENT.md) | 工具版本、依赖、运行和验证步骤 |

## 文档与协作

- **准备开发环境**：安装依赖、启动 API 与 PostgreSQL、构建 APK 并用模拟器预览。[开发环境与构建](docs/setup/DEVELOPMENT.md)
- **领取任务**：按用户功能安排迭代，每条 Issue 指定一位负责人和一个可验证的结果。[两周推进计划](docs/project/ASSIGNMENT_3_PLAN.md)
- **实现功能**：模块分层、代码命名、HTTP 契约和数据库迁移统一参照[工程规约](docs/standards/README.md)。
- **提交变更**：从 Issue 开分支，在 PR 附验证结果与设计差异，解决评审意见并完成验收后合并。[贡献指南](docs/contributing/CONTRIBUTING.md) · [开发日志](docs/logs/DEV_LOG.md)

## 当前进度

API 提供存活探针、PostgreSQL 就绪探针、模块清单和空的 Raid Hub。Android 调试版支持邮箱注册、登录和退出，并通过受保护的接口获取当前账户。后端业务目录覆盖账户、习惯、打卡、Agent、小队、副本、奖励、通知和管理。其余业务接口、业务实体及迁移、私有证据存储、真实模型调用和副本同步仍待实现。

后续按 SRS 和作业 2 设计推进。打卡发点、副本扣点和奖励结算应分别保持事务一致性，重复请求通过 requestId 去重，副本启动时锁定参与名单及规则版本。Agent 输入限定为授权字段，用户可在模型不可用时手动配置。

**主题标签** `android` `jetpack-compose` `aspnet-core` `postgresql` `signalr` `habit-tracker`
