# 项目概况

HabitRaid 是 Android 习惯管理与小队协作应用。用户可以独立记录习惯，也可以通过有效打卡获得行动点，参与小队副本。组队和个人模型配置均为可选功能。

## 当前状态

| 场景 | 可用功能 | 相关资料 |
| --- | --- | --- |
| 账号与个人资料 | 邮箱注册、登录、退出、密码找回、资料及装饰管理 | [账号接口](../standards/API.md) |
| 日常打卡 | 计数、计时、图文互审、每周目标、行动点流水 | [互审与归档](../standards/CHALLENGE_REVIEWS.md) |
| AI 辅助 | 个人网关与模型设置、可编辑方案建议、上周报告和本周实时统计 | [模型设置](../standards/API.md#个人模型配置) |
| 小队协作 | 创建小队、邀请码加入、选择难度、成员确认与启动 | [副本备战](../standards/RAID_PREPARATION.md) |
| 限时挑战 | 攻击、防御、支援、鼓舞和固定夜袭，按个人贡献与难度结算 | [战况同步](../standards/RAID_BATTLE.md) / [奖励结算](../standards/RAID_SETTLEMENT_API.md) |

## 仓库目录

客户端位于 `android/`，服务端业务模块位于 `server/HabitRaid.Api/Modules/`，迁移位于 `server/HabitRaid.Api/Persistence/`。构建与验收分别参阅[仓库目录](../../README.md#仓库目录)、[环境搭建](../setup/DEVELOPMENT.md)及[验收索引](../testing/README.md)。原始需求与设计、开发规约和协作流程见[文档导航](../README.md)。

## 账号模块分层

以 `Identity` 为例，`Presentation` 处理 HTTP 请求和身份响应，`Application` 中的 `IdentityService`、`LoginService` 分别编排注册和登录，`Domain` 定义账号实体，`Infrastructure` 负责存取数据。`Program.cs` 负责服务装配。跨模块依赖及事务边界见[架构规约](../standards/ARCHITECTURE.md)。
