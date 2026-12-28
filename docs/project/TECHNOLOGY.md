# 技术选型与设计边界

| 层级 | 当前方案 | 选择依据与边界 |
| --- | --- | --- |
| Android | Kotlin 2.1.20、Jetpack Compose、ViewModel、StateFlow、Retrofit、OkHttp | 适配频繁打卡与小队交互。界面、状态和网络请求分层。本机使用 SharedPreferences 保存会话相关数据、待确认行动及提醒等状态。 |
| 构建 | Gradle 8.11.1、AGP 8.9.2、Android SDK 35、Java 17 字节码 | Wrapper 固定 Gradle 版本。使用 JDK 17 或 21 构建，最低支持 Android API 26。 |
| 后端 | .NET 10、ASP.NET Core、REST、SignalR | 模块化单体便于小组联调和统一部署。SignalR 推送战况与结算通知，客户端可通过 HTTP 查询恢复最新状态。 |
| 持久化 | PostgreSQL 17、EF Core 10.0.9 与 Npgsql EF Core 10.0.0 | 使用数据库唯一约束和事务承载一致性。API 启动时应用缺少的迁移。 |
| 开发部署 | Docker Compose、Nginx | 容器内运行数据库和 API，Nginx 提供本机入口并转发请求。开发 HTTP 绑定回环地址。 |
| Agent | 兼容 OpenAI Chat Completions 的远程网关 | 个人配置按账号隔离，密钥由 ASP.NET Core Data Protection 保护。正式方案须经用户确认。周报按周生成，查看时不触发模型调用。 |

作业 2 的事务边界仍是实现依据。打卡与行动点发放、副本扣点与战斗状态更新、结算与奖励发放分别保持一致，并用请求标识处理重试。变更架构、业务规则、权限或数据模型时，在 PR 和[开发日志](../logs/DEV_LOG.md)中说明基线、改动与理由。
