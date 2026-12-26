# Raids

## 本人副本记录

`GET /api/v1/raid-runs/records` 将本人行动与冻结参战名单中的本人结算合并分页。行动贡献显示本次增量，结算贡献显示本人全场合计，不相加。原结算历史与详情保持独立，详见 [HTTP 契约](../../../../docs/standards/API.md#本人副本记录)。用 `scripts/test-raid-history.py` 复测混合页、归属及退出小队后的访问边界。

## 行动记录与战况版本（#204）

使用独立请求作用域的 RaidActionStore。FindLatestAsync 按场次读取战况和全体贡献；FindByRequestAsync 按场次、账号、请求 ID 读原结果。按 RaidRunId 筛选 RaidActions 后按 VersionAfter 升序重建顺序。版本 0 表示迁移时的基线，不补造历史行动。

AppendAsync 取得场次锁，先按请求检查重放，再校验版本、参与身份、目标和时间。提交成功只推进一个版本。同请求异参、过期版本或拒绝扣点返回 null。重试应使用原始输入，不能根据最新血量重新计算旧请求。业务层需校验当前身份、行动资格并计算效果，不能信任客户端提交的数值。

扣点回调使用传入的 DbContext、行动 ID 和事务，返回支出流水 ID。保存后校验账号、场次、行动、方向、原因和金额，任一不符整笔回滚。保留唯一流水 ID 供追溯，不用外键阻止注销时删除个人流水。测试回调只验证交易边界；正式收入分配见 #172，HTTP 行动入口见 [#208](../../../../docs/standards/RAID_BATTLE.md#提交普通攻击208)。夜袭由 #205、#211 独立处理。

见[双人样例与复跑记录](../../../../docs/testing/raid-actions/README.md)。

副本配置、参与者快照、行动与状态迁移。

## 备战与初始状态

- [数值表与逐夜模拟](../../../../docs/testing/raid-balance-v1/report.md)（#182）。下方 #181 的 12 HP 是数据库基础值，最终属性按人数与难度计算，双人普通为 16 HP。时长按整日选择 1–7 天。
- [备战与开战快照](../../../../docs/testing/raid-storage/README.md)（#185、#186）。已实现内部写入与恢复，正式启动接口由 #192 在身份和开战条件复核后接入。
- [HTTP 联调](../../../../docs/standards/RAID_PREPARATION.md)（#188–#190）。仓库根目录运行 `python scripts/test-raid-preparation.py`。测试隔离创建三账号，验证非成员访问、队长改版、个人确认、重启与重新入队。

## #181 副本目录

在仓库根目录执行 `docker compose up -d --build`，API 在 PostgreSQL 启动后应用迁移。已有数据库应用同一迁移即可，保留原有卷。迁移历史保证重复启动不会重复发布。新库也可用 `dotnet ef database update --project server/HabitRaid.Api --connection "$env:TEST_CONNECTION"` 指向隔离库。

| 配置 | 演示 v1 |
| --- | --- |
| 模板 | habits-guardian（Habits守护者） |
| 时限与门槛 | 1440 分钟，至少 2 人，等级至少 1，等级从本人 UserProgress 读取，无成长记录按 1 级 |
| Boss | 普通两人 16 HP、防御 1，每多一人增加 8 HP。困难两人 24 HP、防御 2，每多一人增加 12 HP。夜袭基础伤害普通 3、困难 8 |
| 行动点 | 攻击、防御、支援、救援各 1 点 |
| 通关奖励 | 普通 10 经验，困难 20 经验，均可获得 leaf 头像框 |

这些数值供联调使用。普通和困难共用同一守护者，难度参数随 Boss 规则版本保存（#183）。每日按北京时间统计不同的达标习惯，每项增加 10% 攻击伤害，最多 5 层。午夜清零，漏打不再增加伤害。没有后续夜袭时仍可消耗行动点防御，护盾显示至战斗结束，未抵消伤害不产生贡献。#181 只提供参数，不执行伤害、升级或发奖。

### 读取和发布

- #188 注入 `RaidCatalog`，调用 `ListAvailableAsync(ct)` 读取每个启用模板的最高版本。备战记录保留模板 ID 和版本号，用 `FindAsync(templateId, version, ct)` 取历史配置，停用后仍可读取。启动前另行检查可用性及参战资格。
- 新数值在 `Persistence/HabitRaidDbContext.Raids.cs` 增加一条固定新 UUID 的 HasData 配置。沿用模板 ID，递增 Version，Boss 未改时复用 RaidBossRuleId，改动时新增 Boss 记录、普通与困难两行参数，再发布引用新 ID 的规则版本。保留所有旧行。发布即生效。
- 执行 `dotnet ef migrations add PublishRaidRulesV2 --project server/HabitRaid.Api --output-dir Persistence`，检查迁移只追加版本和必要的关联数据。数据库拒绝修改或删除已发布规则；修正配置请再发新版本。更新版本测试的基准和预期值。回退初始迁移会删除目录三表，仅在隔离库操作。

### 本地验证

仅用一次性 PostgreSQL 17 测试容器，在 PowerShell 执行以下命令。容器内创建两个随机测试库，停止后一起销毁。

```powershell
$id = docker run --rm -d -e POSTGRES_PASSWORD=disposable -p 127.0.0.1::5432 postgres:17-alpine
if (!$id) { throw "PostgreSQL 未启动" }
try {
    $port = (docker port $id 5432/tcp).Split(':')[-1]
    dotnet run --project server/HabitRaid.Raids.Tests -- $port
    if ($LASTEXITCODE) { throw "副本目录集成测试失败" }
} finally {
    docker stop $id
}
```

## 个人奖励计算（#229）

使用 #228 保存的结算快照与开战时冻结的 `RaidRun.Rules` 调用 `RaidRewardRules.Calculate(settlement, run.Rules)`，返回按账号稳定排序的 `RaidReward[]`。每项包含账号编号、应得经验、物品编号及未获奖原因。

首版 Habits 守护者中，胜利且个人贡献大于 0 的参战者获得冻结配置的经验与物品。新开场次在开战时将普通基础经验或困难双倍经验写入快照，已有场次按原快照发奖。零贡献返回 `no_contribution`，团灭返回 `raid_wipe`，超时返回 `raid_timeout`，三者的经验为零且物品为 null。最终生命和在线状态不参与奖励资格计算。原图中的队长及贡献倍率暂无数值配置，采用正贡献统一资格，并在开发日志记明差异。

奖励计算不修改数据库，#230 和 #231 使用同一份结果登记奖励来源；结算重放继续使用原场规则。规则算例见[奖励计算及打卡结算锁定验收](../../../../docs/testing/奖励计算与打卡结算锁定验收/report.md)。
