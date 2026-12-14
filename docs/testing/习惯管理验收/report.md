# HabitRaid 习惯管理验收记录

关联：[Issue #115](https://github.com/CasttiFlorenz/HabitRaid/issues/115)。基于远端 main `5926597`。

## 1. 交付范围

实现本人习惯详情、改名与可见性部分更新、独立归档列表、归档、恢复和显式确认删除。默认列表只显示活跃项，数组 id/name 结构保持兼容。历史记录与方案保留；归档后禁止新打卡、新计时及修改正式方案，未完成计时过期，恢复后可新开计时。

有任何打卡历史（包括撤回）时拒绝删除。无历史时在同一事务清理方案、计时会话、Agent 配置和遗留日程。运行中的 Agent 生成暂时阻止删除；若删除抢先于 Agent 任务保留，则外键冲突转换为习惯不可见。

可见性为 private、summary、detail。旧习惯和旧打卡记录迁移为 Private；新打卡在持有习惯锁时保存当时的可见性，之后修改习惯不改写历史。当前只交付设置和账号归属校验，不开放跨账号共享展示。

详见 [API 契约](../../standards/API.md#f03-习惯详情编辑归档和删除115)和[数据库规约](../../standards/DATABASE.md)。

## 2. 迁移与兼容性

迁移 `20261214061931_AddHabitManagementVisibility` 添加 Habits.Visibility 与 DailyCheckIns.Visibility，均为非空 varchar(16)，默认 Private，数据库 CHECK 限定三种值。设计器与模型快照已生成并通过漂移检查。Up 保留原账号、习惯、打卡和方案 ID；Down 删除两列，会丢失可见性选择及其历史快照。

空库先正常迁移；另通过真实注册、创建方案、打卡建立已有数据，在独立库撤下本迁移的两列和历史条目，恢复精确的上一版表结构，再重启当前 API 应用 Up。升级前后六类实体的完整行快照一致，旧打卡和习惯均为 Private。测试发现随机端口在容器重启后可能变化，已刷新端口后复测通过。

完整 `test-data-model.py` 回归还覆盖仅 Accounts、旧 Habits/CheckInPlans 和 #59 遗留日程表的数据库；原字段与 ID 保留，同时独立断言新可见性默认为 Private。SQL 模型与迁移后的 PostgreSQL 元数据一致，故意移除列会被漂移检查捕获。

## 3. 测试命令与本地方式

核心测试：[test-habit-management.py](../../../scripts/test-habit-management.py)。标准命令：

```sh
python scripts/test-habit-management.py
dotnet run --project server/HabitRaid.Habits.Tests
dotnet run --project server/HabitRaid.CheckIns.Tests
dotnet run --project server/HabitRaid.Agent.Tests
dotnet tool restore
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api
python scripts/test-data-model.py
python scripts/test-checkin-queries.py
```

核心脚本默认从仓库 Dockerfile 构建，使用随机 Compose 项目、随机回环端口及独立 PostgreSQL 17 数据卷。验证码直接写入测试库，不依赖真实邮件或模型服务。故障触发器、延迟触发器、测试 sequence 和历史状态调整仅在该隔离库执行。

本次本地使用 .NET 10 SDK 容器及现有 NuGet 缓存编译当前代码，以本地镜像执行：

```sh
python scripts/test-habit-management.py --api-image habitraid-management-verified:local
```

#103 和完整迁移回归也使用同一 API 镜像及临时驱动：前者执行当前测试脚本的全部断言；后者使用仓库锁定的 EF 10.0.9 生成模型/旧版迁移 SQL，再执行原迁移脚本的全部场景。临时驱动和构建输出均位于忽略的 artifacts 目录。CI 仍使用标准命令和生产 Dockerfile，不使用本地镜像参数。

## 4. 核心实际结果

实测时间 2026-12-14 14:22:05–14:23:41（Asia/Shanghai），项目 `habitraid-habit-test-650597e3`。12 组检查全部通过，进程退出码 0，容器与数据卷清理退出码 0。原始摘要见 [results.json](results.json)，回滚与并发的合成数据快照见 [database-comparison.json](database-comparison.json)。不包含密码、真实邮件或访问令牌。

| 检查 | 实际结果 |
| --- | --- |
| 空库及已有真实打卡数据升级 | 原 ID/数据保留，旧习惯与打卡默认 private |
| 详情、修改、归档、恢复、删除的身份与归属 | 无效凭据 401、他人习惯 404 |
| 改名与三档可见性 | 中文/emoji/30 字符边界通过；空对象、null、错误类型、非法值被拒；多字段失败无部分保存 |
| 历史可见性 | 原 private 记录保持 private；新 summary 记录在习惯改为 detail 后仍为 summary |
| 归档、列表及恢复 | 活跃列表隐藏，归档列表出现，禁止新打卡/方案写入，恢复后重新出现；重复操作结果稳定 |
| 有效及撤回历史 | 两者均返回 409 habit_has_history，历史及方案可继续读取 |
| 未完成计时 | 归档时过期；恢复后不能继续旧会话 |
| 确认删除与故障回滚 | 缺确认 400；无历史清理所有配置；最终删除处注入异常后全部回滚，包括遗留日程 |
| Agent 生成任务 | Running 时删除 409，任务结束后可删除 |
| 打卡与删除、归档的确定性并发 | 三种顺序符合下节结果，无孤立记录 |
| 退出后管理接口 | 原凭据返回 401 |
| 原习惯创建、打卡和计时回归 | test-habits.py、test-checkins.py 通过 |

## 5. 并发与故障注入证据

测试为指定习惯安装触发器，进入临界写入后递增不随事务回滚的 sequence 并暂停 2 秒。检测到 sequence 后才发送竞争请求，确保不是两个串行操作；所有测试结束后移除触发器与 sequence。

| 已持有锁的操作 | 竞争操作 | 实际 HTTP 结果 |
| --- | --- | --- |
| 打卡先进入插入 | 删除 | 打卡 201；删除 409，历史保留 |
| 删除先进入最终删除 | 打卡 | 删除 204；打卡 404，无习惯/方案/打卡残留 |
| 归档先进入状态更新 | 打卡 | 归档 200；打卡 409，归档习惯没有新增打卡 |

故障回滚测试在最终删除 Habits 时抛出 `intentional_delete_failure`。此时配置删除语句已执行；API 返回 500 后，从独立连接重新查询六类实体快照，与操作前完全一致，遗留日程仍为 1 条。移除故障后重试返回 204，全部关联配置及日程消失。

## 6. 其他验证与 CI

- Habits、CheckIns（含周进度）、Agent、Identity 四组单元测试通过。
- EF has-pending-model-changes 返回无模型变更待迁移。
- #103 的 14 组查询检查通过，已将新增 visibility 字段纳入数据库逐字段比对。
- 空库、仅账号旧库、旧习惯库和遗留日程库迁移通过；缺列故障被识别。
- [ci.yml](../../../.github/workflows/ci.yml) 新增 habit-management 任务，始终上传 habit-management-results；其他单元、模型漂移、查询和 Agent 任务继续运行。

本次复测已保留基线新增的撤回和建队更新，现有打卡回归同时覆盖真实撤回与流水冲销。没有新增 Android 操作页面或声称模拟器验收。远端 CI 由分支推送触发。
