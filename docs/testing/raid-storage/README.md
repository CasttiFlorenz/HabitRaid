# 备战版本及开战快照验收（#185、#186）

## 存储和事务

- `RaidPreparations` 每队最多一份开放备战。每个配置版本及其名单独立保存，第二版起通过 `PreviousVersion` 指向上一版。确认通过 `(RaidPreparationId, Version, AccountId)` 定位，同时保存当次 `MembershipId`。本次队伍关系有效且本人已确认参加的记录才进入开战名单。
- `RaidSnapshotStore.StartAsync(squadId, preparationId, version, ct)` 在 PostgreSQL 事务中锁定队伍行，和成员关系及配置变更使用同一把锁。等待中的同版本请求在前一笔提交后读回同一场次。数据库对 `RaidRuns.RaidPreparationId` 的唯一约束也拒绝直接插入第二场，即使写入不同版本。
- 成功时关闭备战、保存场次及其参战名单，并在同一次提交将个人贡献初始化为零。队伍可以创建下一份备战。首领初始生命与防御按已确认人数和所选难度计算并冻结。角色生命、攻击、防御及角色批量写入由 F08-17 衔接。
- 快照保存起止时间、首领状态、队伍和模板当时的显示信息，以及独立规则副本。历史账号 ID 和成员关系 ID 随场次保存，账号永久删除后仍可恢复该场次；历史副本不会引用已删除账号。

## 重查示例

按场次查询完整初始战况可调用 `RaidSnapshotStore.FindAsync(runId, ct)`。数据库可用下列查询按小队、配置版本和成员检查确认历史。

```sql
SELECT p."Id", v."Version", v."PreviousVersion", m."MembershipId",
       m."Participating", m."ConfirmedAt"
FROM "RaidPreparations" p
JOIN "RaidPreparationVersions" v ON v."RaidPreparationId" = p."Id"
JOIN "RaidPreparationMembers" m
  ON m."RaidPreparationId" = v."RaidPreparationId" AND m."Version" = v."Version"
WHERE p."SquadId" = $1
ORDER BY p."Id", v."Version", m."MembershipId";
```

| 场景 | 甲 | 乙 |
| --- | --- | --- |
| 版本 1，二人已确认参加 | true | true |
| 队长更新后，版本 2 | 待确认 | 待确认 |
| 版本 2 再次确认后开战 | 初始贡献 0 | 初始贡献 0 |
| 开战后队伍及模板改名、乙退出并注销，重查场次 | 恢复开战时的队伍和模板名 | 仍保留乙的参战记录和贡献 |

## 复跑

在项目根目录执行 `python scripts/test-raid-storage.py`。已有本地 API 镜像可用 `python scripts/test-raid-storage.py --api-image <镜像>`，其中镜像用于随后执行的 HTTP 回归。已有一次性 PostgreSQL 实例时，可直接用 `dotnet run --project server/HabitRaid.Raids.Tests -- <端口>`。该实例应允许用 `postgres` / `disposable` 登录并创建测试库。

集成测试从空库及含旧账号的升级库运行同一组断言，复查配置版本、拒绝无效确认和外键冲突、并行启动、直接重复插入、恢复冻结状态及账号删除的兼容性。

本次验收中，PostgreSQL 空库和升级库均通过，EF 模型与迁移快照一致。
