# HabitRaid 工程规约

适用于接下来新增或修改的 Android、API 和数据库代码。需求与业务规则以 [SRS](../baseline/SRS.docx) 为准，领域对象、用例与事务边界对照[设计文档](../baseline/Design.docx)。改变基线时，在关联 PR 和[开发日志](../logs/DEV_LOG.md)写清原规则、新行为、理由及受影响的调用方。

| 开发时遇到的问题 | 查阅 |
| --- | --- |
| 一个用例放在哪个模块？Android 页面如何取数？类、方法、字段怎样命名？ | [架构、分层与命名](ARCHITECTURE.md) |
| URL、JSON、身份、错误、重试与版本如何约定？ | [HTTP API 契约](API.md) |
| 表怎样拆？哪个字段要加约束？迁移和事务怎样验收？ | [数据库设计与迁移](DATABASE.md) |
| Android 个人记录与周报如何读取？ | [读取契约基线](ANDROID_READ_CONTRACTS.md) / [现行个人记录与周报](API.md#个人记录周报和图文方案381382) |
| 如何接入模型设置、习惯建议与周报？ | [Agent 模块](../../server/HabitRaid.Api/Modules/Agent/README.md) / [个人模型配置](API.md#个人模型配置) |
| 限时挑战与图文互审有哪些规则？ | [挑战与互审](CHALLENGE_REVIEWS.md) |
| 如何从组队进入副本并查询结果？ | [备战](RAID_PREPARATION.md) / [战斗](RAID_BATTLE.md) / [结算](RAID_SETTLEMENT_API.md) |
| 怎样认领 Issue、开分支、提 PR 和写提交信息？ | [协作规范](../../CONTRIBUTING.md) |

以“创建习惯”为例，数据库 Issue 交付可升级的表结构，API Issue 交付可调用的请求和响应，Android Issue 交付可操作的页面，测试 Issue 用同一账号核对页面与数据库结果。每单引用所用契约，接口字段有改动时同步告知依赖它的 Issue 负责人。
