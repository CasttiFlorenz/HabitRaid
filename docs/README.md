# HabitRaid 文档导航

| 任务 | 入口 |
| --- | --- |
| 了解系统 | [项目概况](project/OVERVIEW.md) / [界面截图](assets/screens/) / [仓库目录](../README.md#仓库目录) / [技术选型](project/TECHNOLOGY.md) |
| 搭建环境 | [开发环境与构建](setup/DEVELOPMENT.md) / [账号与习惯联调](setup/DEVELOPMENT.md#账号与习惯联调) |
| 开发与联调 | [工程规约索引](standards/README.md) / [HTTP API](standards/API.md) / [数据模型与迁移](standards/DATABASE.md) |
| 提交变更 | [协作指南](../CONTRIBUTING.md) / [开发日志](logs/DEV_LOG.md) / [版本变更](../CHANGELOG.md) |
| 查找验收证据 | [按场景查阅报告、截图与复测步骤](testing/README.md) / [测试脚本](../scripts/) / [CI 工作流](../.github/workflows/ci.yml) |

## 课程原稿与设计资料

[需求规格说明书](baseline/SRS.docx)与[系统设计文档](baseline/Design.docx)保留课程原稿。[设计图册](diagrams/README.md)按图号对应原文章节，按图类收录插图与可编辑源文件。

[作业 3 推进规划书](project/ASSIGNMENT_3_PLAN.md)记录两周迭代安排。核对后续调整时，请对照开发日志中的设计变更理由与现行接口规约。

## 按功能查阅

- **账号、习惯与行动点** [接口及错误码](standards/API.md) / [Android 读取契约](standards/ANDROID_READ_CONTRACTS.md)
- **AI 建议与周报** [个人模型配置](standards/API.md#个人模型配置) / [Agent 模块说明](../server/HabitRaid.Api/Modules/Agent/README.md)
- **图文互审与限时挑战** [审核权限、挑战难度和奖励](standards/CHALLENGE_REVIEWS.md)
- **小队副本** [备战](standards/RAID_PREPARATION.md) / [战斗](standards/RAID_BATTLE.md) / [结算](standards/RAID_SETTLEMENT_API.md)
