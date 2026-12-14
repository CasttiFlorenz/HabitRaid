# HabitRaid 每周达标进度验收记录

关联：[Issue #123](https://github.com/CasttiFlorenz/HabitRaid/issues/123)。

## 1. 实现与规则

新增 `GET /api/v1/habits/{habitId}/weekly-progress`。默认本周，可用 `date=YYYY-MM-DD` 查询指定日期所在的历史周。返回周起止、UTC 时区、所选方案版本、目标天数、有效达标天数、目标是否完成、当前 UTC 日期与今日达标状态。

沿用现有打卡提交的 UTC 日期、周一开周和完整单次提交规则。周中保存新目标立即影响本周查询；历史周采用结束前最后生效方案，后续周修改不替换旧周目标。统计只读取该账号、该习惯的有效记录并对日期去重；撤回后重新计算，不修改原打卡或行动点。未配置目标时返回 null，目标未完成。完整字段与错误码见 [API 契约](../../standards/API.md#f06-每周达标进度123)。

本次以远端 main `9596152` 为基线，不依赖尚未合入主线的 #103，也未修改数据库模型、迁移或原打卡提交响应的历史快照。

## 2. 测试文件与复跑

- 单元测试：[WeeklyProgressTests.cs](../../../server/HabitRaid.CheckIns.Tests/WeeklyProgressTests.cs)，由现有 CheckIns 测试程序执行。
- 集成测试：[test-weekly-progress.py](../../../scripts/test-weekly-progress.py)。

标准命令：

```sh
dotnet run --project server/HabitRaid.CheckIns.Tests
python scripts/test-weekly-progress.py
```

集成脚本默认按仓库 Dockerfile 构建 API，自动使用随机 Compose 项目、独立 PostgreSQL 17 数据卷和随机回环端口。生成两个虚构账号并直接在测试库种验证码，不依赖真实邮件服务。结束后保存报告与容器日志并执行 `down -v --remove-orphans`。

本机使用缓存的 .NET 10 SDK 容器及同版本 NuGet 包发布当前 API，将发布输出装入本地临时镜像，实际执行：

```sh
python scripts/test-weekly-progress.py --api-image habitraid-weekly-verified:local
```

`--api-image` 仅指定 API 构建产物，数据库仍由脚本独立创建；CI 不使用这个参数。临时构建文件与镜像输出位于忽略的 `artifacts/`，项目依赖及生产 Dockerfile未改动。

## 3. 数据安排和实际结果

本次集成运行时间为 2026-12-14 10:39:36–10:40:00（Asia/Shanghai），项目 `habitraid-week-test-f9151a79`。12 组检查全部通过，脚本退出码 0，资源清理退出码 0。

当前打卡通过真实创建习惯、保存目标和提交 API 生成。为不等待一周，历史记录从真实打卡种子克隆到隔离库的上周一、周三等日期，并将方案初始生效时间调整至历史周之前；另建立同日及其他日期的撤回记录。该历史日期安排仅用于读取测试，不声称通过生产撤回接口完成撤回。后续在当前周通过正式保存 API 将目标从 3 天改为 4 天，验证旧周仍按原版本查询。

每次周查询都与 SQL 的对应方案版本、周目标及不同有效日期比对，完整样例见 [database-comparison.json](database-comparison.json)。原始运行摘要见 [results.json](results.json)，均不包含密码或登录令牌。

| 检查 | 实际结果 |
| --- | --- |
| 无凭据、伪造凭据、他人习惯和不存在的习惯 | 401 / 404，符合契约 |
| 初始化方案、空进度和未配置目标 | 目标 null，达标 0，未达标 |
| 真实提交、今日达标、相同请求重放及同日重复提交 | 只计 1 天，重复操作不增加 |
| 历史周一、周三有效，两条撤回记录 | 显示 2/3，撤回记录不计入；周日查询仍属同周 |
| 当前周修改目标至 4 天 | 本周立即读回版本 3、目标 4；旧周仍为版本 2、目标 3 |
| 历史周增加第三个有效日期 | 3/3，targetMet 为 true |
| 将本周唯一有效记录设为撤回测试状态 | 本周为 0，todayAchieved 为 false；旧周记录不混入 |
| 查询第一份方案生效之前的周 | 版本和目标 null，进度 0 |
| 无效日期、未来周及当前周日选周 | 无效/未来周 400；当前周日正常返回本周 |
| 查询前后对比打卡、方案和余额 | 数据未发生变化 |
| 退出后使用原凭据读取 | 401 |
| 现有打卡提交、计时及并发事务回归 | test-checkins.py 全部通过 |

## 4. 单元测试与 CI

单元用例覆盖 2/3、同日去重、空进度、未配置目标、目标达成、历史周不计今天、新周重置、未来日期排除，以及跨年周的起止与统计；连同现有规则、周日/周一边界和计时测试执行。

[ci.yml](../../../.github/workflows/ci.yml) 的 API 任务继续运行扩展后的 CheckIns 单元测试。新增 `weekly-progress` 任务执行隔离库测试，无论成功失败均上传 `weekly-progress-results` artifact：结果摘要、数据库比对样例和容器日志。远端 CI 待推送后产生运行结果。
