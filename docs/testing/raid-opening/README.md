# 开战预览与角色初始化（#187）

## 双人样例

北京时间 2026-12-14 20:00，双方确认普通难度，规则 v1，时长 1440 分钟。首领 16 HP、防御 1，下一次午夜为北京时间 12 月 15 日 00:00。开战时双方贡献均为 0。

| 角色 | 等级 | 初始及最大 HP | 攻击 | 防御 | 本人漏打 | 预计伤害 |
|---|---:|---:|---:|---:|---:|---:|
| 甲 | 1 | 16 | 6 | 4 | 1 | 2 |
| 乙 | 4 | 22 | 9 | 5 | 0 | 0 |

表格合并了甲乙各自调用的结果。甲有一项未打卡且本周尚未达标的习惯，乙没有责任项。每次预览只返回调用者自己的风险。伤害为护盾生效前的估算，预览不扣血或扣点。

## 服务调用

```csharp
var store = new RaidSnapshotStore(db, clock);
var preview = await store.PreviewAsync(squadId, preparationId, version, viewerId, ct);
// 开战由已校验队长身份的调用方在独立请求中发起。
var run = await store.StartAsync(squadId, preparationId, version, ct);
```

调用者必须从认证会话取得 viewerId。预览使用可重复读事务，未确认者、过期版本、已关闭备战或人数不足均无预览。Characters 是内部计算结果，不能直接序列化给前端。#191 负责映射可公开字段及阻塞原因。预览角色没有真实场次 ID。

启动时重读有效配置并生成独立角色。首日责任清单、名单、贡献、角色、备战关闭状态与场次同事务提交。后续从 StartedAt 推导首个北京时间午夜，风险随有效打卡变化，避免持久化过期估计值。重复启动读取原场次。既有场次始终使用已保存的属性。

## 复跑与结果

在仓库根目录执行 `dotnet run --project server/HabitRaid.Raids.Tests -- --unit`。数据库测试使用独立 PostgreSQL 17，用户 postgres，密码 disposable，端口只绑定本机。运行 `dotnet run --project server/HabitRaid.Raids.Tests -- <临时端口>`。已有 CI 的 raid-catalog 作业执行同一测试入口。

- RaidOpeningRulesTests.cs 验证周日最后一个时刻、周一零点、等级成长与重开状态。
- RaidOpeningTests.cs 以真实 PostgreSQL 验证双方预览、外人隔离和零写入。临时 CHECK 拒绝 4 级角色，核对场次、角色、贡献名单、冻结清单均为空且备战未关闭。解除约束后重试，核对角色逐项一致、重复启动及下场满血。
- RaidSnapshotPostgresTests.cs 在空库与旧库升级后并发启动，校验两次请求返回同一场次。

2026-12-18 本地规则与 PostgreSQL 验收通过。以上均为服务层测试，未调用后续任务的 HTTP 入口。
