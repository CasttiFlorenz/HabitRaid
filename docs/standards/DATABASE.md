# PostgreSQL 与 EF Core 规约

互审迁移与按次口径见[挑战与图文互审](CHALLENGE_REVIEWS.md)。

## 个人模型配置与周报

- `AgentSettings` 以 `AccountId` 为主键，按账号保存模型、网关和经 ASP.NET Core Data Protection 保护的 `ProtectedApiKey`。同一账号的首次设置、更新和清除共用账号锁。迁移数据库时一并保留[数据保护密钥卷](../setup/DEVELOPMENT.md#容器部署)。
- `WeeklyReports` 以 `AccountId` 和 `WeekStart` 为联合主键，保存已结束周的统计与生成状态。仅完成状态保存建议。本周 `Live` 统计按请求读取，不写入正式报告。请求和状态见[周报接口](API.md#个人记录周报和图文方案381382)。

## 关系模型与命名

迁移 `20261214015402_AddSquadsAndMemberships` 新增 Squads、SquadMemberships、SquadInvitations。部分唯一索引与延迟约束共同保证活动成员唯一、容量合规和活动队伍恰有一位队长。触发器由增量迁移创建，建库须应用迁移。回退删除三表和触发器函数，仅用于临时库。见[事务顺序与历史保留说明](../../server/HabitRaid.Api/Modules/Squads/README.md#数据和并发交接)。

业务表默认按第三范式设计：一列一个值，一行代表一个实体或关系，非键业务属性依赖该表的键。习惯引用所属账号，邮箱只在 Accounts 维护；可独立演进的打卡方案用关联记录及版本表达。小队成员等多对多关系使用关联表，并限制同一对成员关系重复写入。副本启动快照需要保留当时的规则，允许存历史副本，在迁移说明中注明生成时机与后续是否允许更新。

沿用现有 PostgreSQL 物理命名。表用复数 PascalCase（Accounts、Habits），列用 PascalCase（Id、AccountId）。原生 SQL 查询这些标识符时使用双引号，如 `SELECT "Id" FROM "Accounts"`。EF 实体名单数，DbSet 名复数。主键沿用 uuid；外键用“引用对象名 + Id”，与主键同类型。新事件时间列使用 timestamptz，并按 UTC 读写。仅在业务明确允许缺失时设置可空。

| 对象 | 命名示例 | 约束与用途 |
| --- | --- | --- |
| 主键 | PK_Accounts | 标识一行 |
| 外键 | FK_Habits_Accounts_AccountId | 防止无主习惯；明确删除行为，保留流水与历史所需引用 |
| 索引、唯一索引 | IX_Accounts_Email、IX_Habits_AccountId | 唯一性落实到数据库；列表按账号过滤时核对索引 |
| 迁移 | 20261130000100_CreateAccounts | 时间前缀加动宾名称；已应用迁移后续用新迁移修正 |

## 写入、并发与验证

- 创建习惯和初始方案在一次事务内提交。打卡与发点、攻击与扣点、结算与发奖分别以整次业务操作为事务边界；任一步失败，关联写入一起回滚。
- 需要幂等的写入，对“账号、操作、requestId”建立唯一约束或等效组合唯一键。重复提交读取原结果；并发测试核对记录数及余额增量。方案更新将 expectedVersion 纳入更新条件，成功后递增 version，未匹配时检查归属及冲突原因。
- 涉及表结构的 Issue 由一位负责人同时提交模型配置与迁移。检查生成的 SQL，特别是列重命名、非空列和级联删除；已有数据需要新必填值时，安排回填再收紧约束。
- 在空开发库从头应用全部迁移，再在含测试账号的旧版开发库执行升级。记录迁移编号、原账号仍可读取及新关联写入的结果。说明 Down 的适用条件和可能的数据损失。迁移脚本进 Git，开发库卷、连接密码与个人测试数据留在本机。

## EF Core 迁移基线

### 成长、打卡与副本迁移

升级前备份并停止旧版写入。若同一习惯的有效打卡落在同一北京日期，迁移会报告冲突并回滚。仅在隔离库回退，新增经验、难度和结算记录会丢失。已有副本支出或还原 UTC 日期冲突时，回退会停止。

| Issue | 迁移编号 | PostgreSQL 17 空库与升级验证 |
| --- | --- | --- |
| #159 | `20261214143804_AddExperienceSources` | 旧账号保留 47 经验、6 级和 leaf 头像框。按 `ExperienceEntries.SourceId` 可查账号、增量和规则版本，同一账号重复入账被拒。 |
| #170 | `20261214143832_AddRaidLedgerSources` | 三笔收入、一笔冲销，升级前后余额均为 2。收入和冲销关联打卡，副本支出关联场次和行动。重复行动及无来源支出被拒。 |
| #178 | `20261214143855_AlignBeijingCheckInDates` | 北京时间周日 23:59:59 与周一 00:00 并发打卡，各计入当周并各得 1 点。旧记录保留原始时间和流水。 |
| #183 | `20261214143939_PersistGuardianProfiles` | 重复初始化只有一个模板。发布 v2 后双人困难生命为 30，按 `catalog.FindAsync(templateId, 1, ct)` 读取的旧版与已有场次仍为 24。 |
| #225 | `20261214144026_AddRaidSettlements` | 同场重复结算返回 `23505`。重建上下文后，`store.UnfinishedAsync(ct)` 排除已完成场次，`store.FindAsync(runId, ct)` 读回两人贡献 7 和 0。 |
| #204 | `20261215071637_AddRaidActionHistory` | 旧场次保留生命与贡献，StateVersion 从 0 起。RaidActions 按场次和结果版本唯一，按场次、发起人和请求编号去重。回退会丢失行动历史与版本，须先备份。 |
| #205 | `20261216022729_AddRaidNights` | 新增 RaidNights 和 RaidNightResults。升级保留原有角色和行动，不推算历史夜袭。回退会删除夜袭明细，须先备份。 |
| #208 | `20261218132830_RecordRaidDebitBalance` | 给个人流水 ActionPointLedgerEntries 增加可空 bigint 列 RaidBalanceAfter，仅副本支出允许填写非负值。旧流水保持 NULL。回退会删除历史回执余额，须先备份。 |
| #211 | `20261218145129_PersistRaidNightVersion` | RaidNights.StateVersion 保存结算后的战况版本。旧记录为 NULL，不推算旧版本。回退只删除该列。 |

### 夜袭记录与可见范围

`RaidNights` 以场次和北京业务日为主键。北京时间 12 月 15 日零点处理 12 月 14 日，延迟恢复只改变实际记录时间。每条 `RaidNightResults` 通过复合外键关联同场事件及角色，同一角色每晚最多一条。记录漏打、周豁免、冻结规则版本、封顶后的原始伤害、实际减免及前后生命。实际损血等于前后生命差，最低剩余生命为零。零伤害也写一条记录。

RaidNightService 锁定场次，排除已处理的日期，加载完整参战名单。角色更新、版本、团灭和 RaidNightStore.StageAsync 在同一事务提交。夜袭不生成玩家行动、请求号或行动点支出。个人查询和队伍战报均使用登录账号，队伍只展示场内名称、损血及前后生命。见[调用与数据库验收](../testing/经验扣点与夜袭验收/report.md)。

运行 `python scripts/test-raid-storage.py` 复测。见[升级对账](../../server/HabitRaid.Raids.Tests/CheckInUpgradeTests.cs)、[跨周并发](../../server/HabitRaid.Raids.Tests/BeijingCalendarTests.cs)和[经验、流水与结算样例](../../server/HabitRaid.Raids.Tests/RaidPostingTests.cs)。

### 账号资料与物品

迁移 `20261214014722_AddAccountProfilesAndItems` 在 Accounts 上增加可空 Nickname、Avatar 与默认 UTC 的 TimeZone。该默认值仅描述历史数据库定义。应用注册和更新资料均写入 `Asia/Shanghai`，读取旧账号同样返回 `Asia/Shanghai`，不批量改写旧数据。昵称按 PostgreSQL 字符长度限制为 2–20，写入前去除两端空格，生成列 NormalizedNickname 使用 `lower(trim("Nickname"))` 和全局唯一索引，多个未设置昵称的账号可以共存。Avatar 为最多 64 位的小写字母、数字和下划线组成的资源键，首位是字母。时区接受 UTC，或 pg_timezone_names 中大小写精确匹配的 IANA 区域名，排除 posix 和 right 目录。时区写入由触发器校验，不更新历史打卡日期。

UserProgresses 以账号为主键，没有记录时等级按 1 读取。UserItems 的主键为账号与物品 ID。内置目录由 Rewards 的 ProfileItems 维护，物品键约束限定可持有种类。装备引用为空即使用免费基础框，非空时复合外键要求同一账号持有，检查约束排除勋章。账号彻底注销时清理所属成长和物品记录。回退会丢失新资料及物品，只可在隔离库使用。

### 历史迁移

#92 以主线已有的六份迁移建立模型快照。现有迁移编号及历史表记录继续有效，空库仍按这些迁移顺序建表。

| 迁移编号 | 覆盖范围 |
| --- | --- |
| `20261130000100_CreateAccounts` | 账号 |
| `20261207000100_CreateRegistrationCodes` | 注册验证码 |
| `20261208000200_AddLoginSessions` | 登录会话 |
| `20261208000300_CreateHabitsAndPlans` | 习惯与打卡方案 |
| `20261210000100_AddLoginSessionRefresh` | 会话刷新字段 |
| `20261211000100_AddAgentDrafts` | Agent 任务与草稿 |

`20261212102436_EstablishModelBaseline` 同时补齐模型中已有的 `IX_AgentTasks_HabitId` 索引。升级只新增该索引，回退只删除该索引。迁移不重建表或改写业务数据。

后续修改持久化模型时，同一提交包含模型变更、增量迁移及更新后的模型快照。模型快照检测模型与迁移基线之间的差异，PostgreSQL 集成测试核对迁移实际创建的列、键、索引和关键约束。旧库升级测试验证已有账号、习惯和方案的标识及数据。

在仓库根目录运行以下命令。

```sh
dotnet tool restore
dotnet build server/HabitRaid.Api
dotnet ef migrations has-pending-model-changes --project server/HabitRaid.Api --context HabitRaidDbContext --no-build
python server/HabitRaid.Api/Persistence/test-model-drift.py
python scripts/test-data-model.py
```

模型故障测试在临时副本中只将账号邮箱最大长度从 254 改为 253，保留快照和迁移内容，验证 EF 的漂移命令以非零状态退出并报告模型差异。集成脚本会在一次性测试库中删除 `CheckInPlans.TargetDurationSeconds`，验证检查能定位该列缺失，再清理测试环境。

创建迁移时，将示例名 `AddExampleColumn` 替换为本次变更的名称。用生成的幂等 SQL 检查增量操作，再通过数据库集成测试验证。

```sh
dotnet ef migrations add AddExampleColumn --project server/HabitRaid.Api --context HabitRaidDbContext --output-dir Persistence
dotnet ef migrations script --idempotent --project server/HabitRaid.Api --context HabitRaidDbContext
```

如需用 EF CLI 直接升级指定开发库，可运行 `dotnet ef database update --project server/HabitRaid.Api --context HabitRaidDbContext --connection "<开发库连接字符串>"`。连接字符串留在本机。

## 注册、登录与习惯 API

| 表 | 迁移 | API 使用方式 |
| --- | --- | --- |
| `Accounts` | `20261130000100_CreateAccounts` | 注册与登录共用账号记录。邮箱去除首尾空白并转小写，`IX_Accounts_Email` 保证唯一。 |
| `RegistrationCodes` | `20261207000100_CreateRegistrationCodes` | 邮箱为主键，每个邮箱保留一条挑战记录。保存验证码摘要、签发时间和剩余次数。有效验证码的消费与创建账号同事务。 |
| `LoginSessions` | `20261208000200_AddLoginSessions`、`20261210000100_AddLoginSessionRefresh` | 保存会话、账号、起止时间及当前刷新令牌的 SHA-256 摘要和最近轮换时间。访问检查要求令牌有效、会话未结束且创建未满 30 天。退出按令牌中的会话和账号标识更新结束时间。 |
| `Habits` | `20261208000300_CreateHabitsAndPlans` | `AccountId` 外键连接账号，列表按此列过滤。创建 ID 由账号和请求 UUID 派生，主键约束防止同次请求重复写入。 |
| `CheckInPlans` | `20261208000300_CreateHabitsAndPlans`、`20261212104839_AddCheckInPlanWeeklyTargetDays` | `HabitId` 外键连接习惯，组合唯一索引限制同一习惯的方案版本。创建习惯时同事务插入第 1 版 `ManualConfirmation`，各项目标初始为空。 |
| `AgentTasks`、`AgentDrafts` | `20261211000100_AddAgentDrafts` | 任务按账号与请求编号唯一，记录状态与错误；迁移中的可空模型用量列保留为历史列。草稿按习惯版本唯一，并保存结构化候选方案、归属和正式方案基线版本。草稿不属于 `CheckInPlans`，生成时不会改变正式方案。 |

登录和退出沿用已合入的会话主键、账号外键和结束时间列。退出后保留账号、习惯、打卡方案及会话记录。API 启动时应用缺少的迁移；更新 API 镜像时保留原 PostgreSQL 数据卷，已有账号可以重新登录。

#88 的迁移仅给会话表增加两列可空字段。已有会话原样保留，从下一次登录开始生成新的刷新凭据。回退迁移会移除刷新摘要和轮换时间，回退后重新升级需要重新登录才能续期。

### 打卡方案的每周达标目标

`CheckInPlans.WeeklyTargetDays` 表示一周内需要达标的不同自然日数量。`CK_CheckInPlans_WeeklyTargetDays` 约束将配置值限制在 1 到 7。数据库允许 `NULL`，表示未配置。升级后的既有方案及创建习惯时自动生成的第 1 版方案均从未配置状态开始。正式方案的配置、修改及生效查询由 #97 接续。

曾应用 #59 并保留其迁移产物的开发库可以应用此增量迁移。周目标保存在正式方案中，升级兼容保留的 `HabitSchedules` 和附加字段。回退本迁移会移除周目标列及对应约束，已配置的周目标随之清除。

## 习惯管理与成员范围

迁移 `20261220144545_RetireSharingSettings` 移除 Habits、DailyCheckIns、Squads 中废弃的共享设置列和相关约束，从 CountIncrements 的 JSON 响应快照删除旧设置键。原账号、名称、计数、计时、流水、队伍、成员关系及版本保持不变。旧建队幂等摘要只用于匹配同一账号的原请求，不作为成员权限凭证。头像框复用 UserProgresses 的 EquippedFrameId 和 UserItems 的归属外键，不新增物品。

管理和打卡按 Accounts FOR NO KEY UPDATE → Habits FOR UPDATE 加锁，串行校验活跃数量及同账号跨进度、完成记录的请求编号。确认删除有历史习惯时将状态改为 Deleted，清除提醒、累计进度、未引用计时和 Agent 配置，保留方案与流水外键。没有历史时事务内清理配置并删除习惯，出现异常一并回滚。

### 当日计数与名称快照

`20261220124116_AddCountIncrements` 新建 CountIncrements，以 AccountId 与 RequestId 为主键，关联本人习惯和正式方案，两者物理删除时级联清理进度。按 HabitId、PlanVersion、CheckInDate、ActualValue 建立仅覆盖 Open 的唯一索引。每次增量原响应以 JSON 文本保留供重试，达标后关闭本轮进度，原流水独立保留。`20261220124620_SnapshotCheckInHabitName` 仅为 DailyCheckIns 添加可空 HabitName，旧记录读取时回退到习惯名称。两项迁移均不修改 CheckInTimers。旧版应用可读升级后的结构，回退时应优先保留新表和列，避免丢失逐次点击与名称快照。旧版管理界面无法识别 Deleted，回退时暂停管理写入。

回退前先备份，停止目标 API，再执行该迁移的 Down 脚本后切回上一版。降级时按仅本人及成员可见的默认值恢复三列，不还原以前的对外共享选择。升级前生成的响应快照已移除旧键。

## 邀请签发与密钥（#111）

迁移 `20261214073408_AddSquadInvitationIssuance` 为 SquadInvitations 添加 CreatedAtUtc、CreatedByAccountId、RequestId 和 ProtectedCode，均允许 null 兼容旧行。新增 (SquadId, RequestId) 唯一索引，取代单列 SquadId 索引；创建人账号删除时引用置空，不删除邀请历史。CodeHash 保留唯一约束。

旧行缺少签发元数据和加密副本，不恢复明文，API 返回不可恢复状态。新码具有 256 位随机性，存 SHA-256 和绑定 ID 的 Data Protection 密文，实体不直接作为响应序列化。Down 删除签发元数据与密文，保留旧摘要和失效字段；回退后无法通过本功能恢复已签发的明文。

Compose 使用独立 data-protection-keys 卷，API 通过 DataProtection__KeyPath=/app/keys 读取，目录归非 root 应用用户；非 Compose 启动时将该配置设为应用可读写的持久目录。备份数据库时同时保存密钥卷；丢失密钥会使队长无法恢复已加密的邀请码。密钥文件不提交到仓库，`docker compose down -v` 会同时删除数据库及密钥卷，集成脚本仅对独立测试项目执行此清理。多实例应共享同一密钥环及应用标识范围。

## 入队回执与成员历史（#112、#113）

迁移 `20261214105008_AddSquadJoinRequests` 新增 SquadJoinRequests，主键为账号与请求编号，MembershipId 唯一并引用历史成员关系。CodeHash 仅用于校验重放，不保存邀请码明文。原成员无需回填。永久删除账号时回执级联清除，退出或移除时保留。回退会丢失重放依据，需先停止新接口写入。

入队按账号、队伍顺序加锁，重新检查邀请和有效成员数，关系与回执一起提交。成员操作锁住队伍后校验权限。转让在同一事务先降原队长再提升目标，避免撞上即时唯一索引；提交时延迟约束检查活跃队伍恰有一名队长。

## 习惯提醒（#118）

迁移 `20261214121958_AddHabitReminders` 为 Habits 添加非空 ReminderEnabled（默认 false）及可空 varchar(5) ReminderTime。CK_Habits_Reminder 要求启用时有时间、非空时间符合 HH:mm；旧习惯默认关闭，ID 及历史保留。Down 删除两列及约束，会丢失提醒设置。

20 个活跃习惯的上限由创建、恢复的账号事务锁和计数校验保证，归档与删除共用该锁释放名额；迁移不自动归档或删除已有习惯。

## 场内角色和每日目标（#184、#179）

迁移 `20261215071819_AddRaidCharacters` 从守护者 v1 数值建立只追加的 PlayerGrowthProfiles。RaidCharacters 以场次、账号为主键并引用参战名单。救援上限随成长版本固定。开战事务同时写入显示名、等级、攻防、生命上限、当前生命及存活状态。RaidCharacterStore 的 MineAsync 和 TeamAsync 使用登录账号查询，不提供客户端修改角色的入口。旧场次缺少历史角色数据，按升级时资料和等级初始化满血，缺失时使用“冒险者”和一级。原账号经验保持不变。

迁移 `20261215071929_AddRaidDayTargets` 新增 HabitTargetRevisions 和 RaidDayTargets。正式方案插入触发器写入版本和周目标，归档、恢复、删除随业务事务写入有效期变更。每条记录从生效时间起有效，至下一条记录为止，同一时刻按记录编号取最新。空目标表示停用。退役习惯仅保留计算所需标识、时间与数值。账号删除时级联清除这两表中的个人记录。升级前缺少归档变更时间，仅回填当前活跃习惯已有的正式方案，无法准确重建旧归档区间。

RaidAttendance 按账号、开战时刻、北京业务日期唯一保存清单，包含习惯编号、方案版本及周目标天数。开战事务调用 FreezeFirstDayAsync，后续日期首次读取时按当日零点补建，空清单同样冻结。CountMissedAsync 供夜袭使用，DetailsAsync 的访问者必须来自认证上下文且等于本人。截止时间为次日 00:00，旧版 CheckInWithdrawn 流水仍依发生时间还原有效日期。截止时刻及之后的历史冲销不改变当晚结果，现有 HTTP 接口不支持新增冲销。

升级前停止旧服务写入并备份。四项新增迁移均在 `20261215071637_AddRaidActionHistory` 之后执行。回退到 AddRaidActionHistory 会丢失角色、成长配置、目标历史及后续迁移的数据，恢复应使用备份。见[验收记录](../testing/副本角色与每日漏打验收/report.md)。

## 副本消费与打卡收入分摊（#171）

迁移 `20261215072038_AddRaidIncomeAllocations` 增加 RaidIncomeAllocations。每行用 DebitId、CreditId 引用一条副本支出和一条打卡收入，两道复合外键共用 AccountId。主键为支出与收入编号。Amount 记录本次分摊的点数，CreditOffset 是这笔收入此前已经消费的点数。收入编号和起点唯一。余额仍以 ActionPointAccounts 为准。

**写入方 #172** 在同一事务按账号扣减余额并插入 Reason 为 RaidAction 的支出。PostgreSQL 触发器锁定对应余额行，按收入的 PostedAtUtc、Id 先后顺序逐笔取用剩余额度。仅考虑本账号在支出时已入账、状态有效且未冲销的打卡收入。每笔取所需点数和该笔剩余额度中的较小值。收入不足会抛出 `23514 / CK_RaidIncomeAllocations_Funded`，调用方应回滚整个事务。触发器只负责分摊，调用方无需再次写分摊表。已经分摊的流水和明细受写保护。永久删除账号时，同一条删除语句清理该账号的全部流水并级联删除分摊。

**查询方 #233** 调用 `CheckInService.UsedCheckInIdsAsync(runId, ct)` 获取本场所有成员实际用到的去重打卡编号。查单个行动时使用 `ActionIncomeAsync(accountId, runId, actionId, ct)`。见[两场分摊对照与查询](../testing/副本消费收入追溯验收/report.md)。

**结算锁定 #233** 在 #234 领取已冻结结算的事务内调用 `LockForSettlementAsync(runId, settledAt, ct)`。查询实际分摊、按打卡 ID 稳定排序取得行级写锁、重新检查 Valid 状态，再更新首次锁定的 SettledAtUtc。沿用旧版冲销操作的打卡行锁。共享收入先由其他场次完成结算时保留首次标记时间。提交后只影响该场实际用过的打卡，回滚则恢复调用前状态。参见[结算锁定实测](../testing/奖励计算与打卡结算锁定验收/report.md)。

**旧库** 升级前备份并停止写入。旧流水没有逐笔使用记录，按账号和支出入账时间、流水编号顺序重建，收入采用相同的先入先出规则。重建值是规则推算，无法证明旧系统原来选用了哪笔收入。遇到无法覆盖的历史支出，迁移报出支出编号和缺口并回滚。应核对原始账本后重试，不能补造打卡或挪用其他账号收入。Down 保留原流水与余额，移除分摊及触发器，丢失实际分摊顺序。再次升级会重新推算，需精确保留原分摊时应从备份恢复。

## 逐人奖励与结算通知（#226、#227）

迁移 `20261215072311_AddSettlementRewardsAndNotifications` 沿用 `RaidRunId` 作为唯一结算编号。两表以场次和账号共同引用 `RaidSettlementContributions`，只接收本场结算名单中的成员。退队不影响历史记录。永久删除账号时清理其奖励及通知，保留场次与贡献快照。旧库不补发历史奖励或通知。回退会丢失发放记录和投递进度，既有经验与物品仍在。回退前应停止写入并备份，恢复时不得将丢失的记录当作尚未发奖。

### 奖励来源与入账顺序

迁移 `20261219040154_AddExperienceProgressSnapshots` 在 `ExperienceEntries` 增加 `ExperienceBefore`、`LevelBefore` 和 `LevelAfter`。三字段一起写入，旧经验流水均保留 null。累计结果按入账前经验加本笔金额计算，原等级及升级结果不会被后续奖励覆盖。回退会丢失这三个历史快照字段，现有经验和等级仍保留。

`SettlementRewards` 的主键为场次、账号、奖励键。首版同一人每场合计一笔经验，奖励键为 `experience`，来源编号等于场次编号。外键核对 `ExperienceEntries` 的账号、来源和数量。物品奖励以物品标识为键，每种数量为 1，按账号与物品标识引用 `UserItems`。两种来源互斥。来源外键在 PostgreSQL 提交事务时检查，必须通过 EF 迁移建表。

1. #234 在已有结算事务内使用同一个 DbContext。先保存结算及贡献名单，随后调用 #230 的 `TryReserveExperienceAsync` 或 #231 的 `TryReserveItemAsync`。同一奖励有多个计算分项时先汇总。
2. 返回 true 才处理该笔入账。经验交给 #161，使用场次编号作为 SourceId。物品按账号和物品编号确保库存存在，已有物品保留一份，勿改佩戴选择。保存来源及进度后再提交。缺少对应来源或经验数额不符时提交失败。
3. 返回 false 表示同一发放已登记，直接复用结果。重放的经验数量不同会抛出异常，调用方须回滚。`ForSettlementAsync` 可在服务内核对整场发放。#237 对外只返回登录人的奖励。

### 通知状态与恢复

正常战斗结束由 #228 持久化 Pending 结算，`RaidSettlementWorker` 在服务启动时及每 5 秒扫描未完成结果。每场使用 `FOR UPDATE SKIP LOCKED` 领取结算行，再按账号顺序锁定仍存在的参战账号。在同一事务中锁定实际用过的打卡，登记经验、物品及通知，最后写完成标记。已完成场次不再领取，失败后事务回滚并保存 Failed 阶段，重启后扫描同一份结束快照。被永久删除的账号不会重建私人奖励或通知。

#234 在同一事务内调用 `SettlementNotificationStore.EnqueueAsync`，场次和收件人唯一。重复调用返回 false，原通知编号和状态不变。报告入口由 `Target = raid-report` 和 `RaidRunId` 组成，#237 读取报告时仍需重新鉴权。只有已完成结算的未送达通知会进入查询结果。

| 状态 | 已尝试次数 | 下次尝试时间 | 读取方式 |
| --- | ---: | --- | --- |
| Pending | 0 | 首次可投递时刻 | 到期后可投递 |
| Retry | 至少 1 | 晚于上次尝试 | 到期前仍属于未送达 |
| Delivered | 至少 1 | 空 | 不再返回 |

`PendingForAsync` 按收件人读取未送达记录，`DueAsync` 按时间和通知编号批量取到期记录。#235 投递后调用 `RecordAttemptAsync`，成功时传空的重试时间，失败时传下次时间。更新同时匹配编号、账号、当前尝试次数与到期条件，返回 false 表示未写入。扫描本身不独占任务，多工作进程投递和客户端去重需沿用通知编号。通知恢复不执行发奖。见[双人发放与重启验收](../testing/结算奖励与通知验收/report.md)。

## 20261218155914_FreezeRaidFinalHp（#228）

RaidSettlementContributions.FinalHp 随结束事务记录每名参战者的非负最终生命。历史快照允许 NULL，表示当时未记录，不能当成倒地。升级不改旧贡献、角色或结算状态。降级会移除该列并丢失这部分生命快照。
