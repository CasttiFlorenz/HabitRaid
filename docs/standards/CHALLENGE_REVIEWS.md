# 挑战与图文互审联调

接口前缀为 /api/v1，均需登录。对应 [设计变更](../../CHANGELOG.md) F12、F13、F11，分别补充副本行动时序图的难度快照和打卡方式与证据用例图的审核分支。

## #332 队长选择难度

GET /squads/{id}/raid-options 返回 challenges。队长 PUT /squads/{id}/raid-preparation 时保留 templateId、templateVersion、participantMembershipIds、durationMinutes，选择 objective=timed-contribution 和 difficulty=normal 或 hard。新建、编辑和启动仅允许限时贡献挑战。旧场次处理见[部署与兼容性](RAID_PREPARATION.md#部署与兼容性)。普通夜伤 3、经验 100%，困难夜伤 8、经验 200%。客户端不能指定倍率。准备页 GET 读取 challenge，开战按准备版本冻结，不随模板变更重算。

## #345 每周按次

POST /habits 可传 name、requestId 和正整数 weeklyReviewTarget，直接建立第一版互审方案。已有习惯用 PUT /habits/{id}/check-in-plan，例如

~~~json
{"method":"review","weeklyTargetCount":10,"expectedVersion":1,"requestId":"00000000-0000-4000-8000-000000000001"}
~~~

首次配置立即生效，涉及互审的后续修改从上海时间下周一零点生效。GET 同一路径查当前版本，指定 atUtc 查对应时刻版本。次数无七天上限，普通计数和计时仍按天。互审不能通过普通打卡或计时器直接入账。

## #347、#349 提交与审核

1. POST /evidence-images，multipart 字段 file，保存每次返回的 imageId。
2. POST `/habits/{habitId}/review-submissions` 提交一条图文打卡。传入 `requestId`、本人未绑定的 1 至 5 张图片的 `imageIds`、`reviewerMembershipIds` 和可选的 `note`（最多 200 个文本元素）。首次成功返回 201，保存返回的提交 ID。相同请求重试复用记录，待审不奖励。

   - 跨小队添加审核人时，省略 `squadId`。从本人各小队的成员列表选取 `membershipId`。同一队友出现在多个小队时，使用仅对当前访问者稳定的 `reviewerRef` 去重，提交其中一个成员身份。不同队伍共用一次打卡和一份奖励。
   - 每个邀请单独核对提交人和审核人在所选小队的原始成员身份。本人、无共同小队、已离队或已注销的成员不可选。离队后重新加入不能恢复旧邀请权限。
   - 兼容旧版单队请求。传入 `squadId` 时所有人均须来自该队。使用旧字段 `reviewerIds`（账号 UUID 数组）必须传入 `squadId`，不可同时传入 `reviewerMembershipIds`。

3. 指定队友 POST /review-submissions/{id}/decisions，传 {"decision":"approve"} 或 {"decision":"reject"}。一票通过，全拒才拒绝。核对原成员身份，跨周待审归档。通过时写打卡和行动点，同一事务失败全部回滚。重试不会重复奖励。

## #352 读取与存储

周进度读取 targetCount、achievedCount 和 unit。例，同一习惯一天两次审核通过，每周目标 10 次时进度为 2/10，奖励 1 行动点，当日鼓舞增加 10%。鼓舞按通过时刻落入时间窗的不同习惯计算。待审、拒绝和过期不计。

部署 API 前应用 20261223082934_RecordReviewCheckIns。DailyCheckIns 普通模式保留每日唯一，互审按提交 ID 区分，正奖励每天每习惯唯一。互审历史快照的 WeeklyTargetDays 和 AchievedDaysAfterSubmit 表示次数。备注改用 text，应用层按文本元素校验。已有同日多条记录时不能直接回退到旧唯一索引。

## #350 待审与归档

- GET /reviews/inbox 返回当前上海自然周仍需本人投票的提交。作者和审核人须保留提交时的小队成员身份。个人拒绝立即移出本人的待审列表，其他受邀队友仍可处理。
- GET /review-submissions/mine?weekStart=YYYY-MM-DD 返回本人指定周的提交，省略时读取本周。weekStart 必须为周一。跨周未决项在读取时显示 Expired，已通过与已拒绝结果可继续查阅。
- GET /review-submissions/{id} 返回作者本人的提交、本人待审项或本人通过且仍在授权期内的只读提交。其余访问和未知 ID 均返回 404。记录带有 status、canDecide 和按上传顺序排列的 imageIds。

## #331 个人贡献与结算依据

攻击与支援使用行动行的贡献差值，攻击另保存鼓舞层数。实际抵挡通过 RaidNightShieldCredits 关联原防御行动和受保护者的夜袭结果。以行动 ID 为主键，按购买顺序分配本次实际用掉的护盾。救援在限时挑战中只恢复队友，贡献来自攻击、抵挡和有效治疗。

迁移 20261224061318_RecordChallengeContribution 保存此明细及结算的经验百分比。结算仍使用结束时冻结的各人贡献与结束原因。迁移前的场次和战报保留已有快照，新增的可空数据不回填。

## #351 私有图片读取

GET /evidence-images/{id} 每次请求随登录令牌校验权限。未绑定且未到期的图仅上传者可读。绑定后，作者可继续回看，待审的指定队友可在当前周读取。实际投通过票的审核人可在本周内只读回看。个人拒绝、其他人通过、双方任一原成员身份结束或到达下周一零点后，原链接对该审核人失效。未知或无权读取的 ID 均返回 404。图片以原存储媒体类型返回，响应包含 `Cache-Control: private, no-store`。图片存储在 PostgreSQL，沿用 API 入口。

## #336 个人挑战奖励

到期或全员倒下时按本人冻结贡献乘结算经验百分比发放。普通档 40 和 15 贡献分别得 40 和 15 XP，困难档分别得 80 和 30 XP。倒下者保留已获得的贡献。物品以到期且本人贡献大于零为资格，和经验分别入账。场次及账号的唯一键、事务和完成标记共同保证重试不会重复改变经验、等级或库存。旧击杀制沿用原奖励规则。

## #334、#335 行动与贡献

沿用 F12 行动接口。响应 damage 是本次攻击实际伤害，contribution 是行动者在该版本的累计贡献。挑战场次 bossHp 为 0 仍可行动，以场次状态和截止时间判断是否结束。旧版仍按剩余血量截断。余额不足或角色倒下不会扣点。

支援按 healed 实际增量计分，例如缺 2 点时治疗 5 点只加 2。救起保留被救者原贡献，挑战救援不给施救者增加治疗分。防御响应 shield 是购买量，夜袭按购买顺序把实际吸收量记给各自提供者。两人各提供 4 点盾、吸收 6 点时依次加 4 和 2。重放相同请求返回当时的回执，后续夜袭入账不会改写旧回执。

## #337、#338 夜袭、重连和历史

GET /squads/{squadId}/raid-runs/current 和 /squads/{squadId}/raid-runs/{runId} 共用战斗快照。以下为旧版字段节选，仍按漏打计算夜袭，以剩余生命限制攻击。

~~~json
{"phase":"active","boss":{"currentHp":12,"maxHp":24},"effects":{"attack":5},"myRisk":{"missedHabits":2,"baseDamage":4,"shield":0,"expectedDamage":4}}
~~~

挑战按 challenge.version 识别。客户端用 actions 判断是否可行动，忽略兼容字段 boss.currentHp 和 finalBossHp。以下为困难模式节选。

~~~json
{"phase":"active","challenge":{"version":2,"remainingSeconds":86400,"myContribution":40,"inspirationStacks":1,"bonusPercent":10,"expectedAttack":6,"nightDamage":8,"experiencePercent":200},"nextMidnight":"2026-12-25T16:00:00Z","myRisk":{"missedHabits":0,"baseDamage":8,"shield":4,"expectedDamage":4}}
~~~

按上海时间逐个补算严格早于截止点的午夜。打卡增加攻击鼓舞，护盾抵扣固定夜伤。expectedDamage 为抵挡后的伤害，实际生命最低为零。没有下一次有效夜袭时 nextMidnight 与 myRisk 为空或省略。重连读取大厅或战斗时，参与者可触发已到期夜袭补算，与后台使用同一场次锁。全员倒下立即停止，离线期间先团灭再到期仍按团灭结算。

结算完成后 GET /squads/{squadId}/raid-lobby 返回 none，队长 canCreate 为 true。已结束的旧击杀制场次仍可返回 completed。历史沿用场次 ID，GET /raid-runs/{runId}/report 的挑战战报节选如下。settling 时等待结算完成再展示实际入账。

~~~json
{"phase":"completed","reason":"Wipe","myContribution":40,"experiencePercent":200,"ranking":[{"name":"甲","contribution":40,"isMe":true},{"name":"乙","contribution":15,"isMe":false}],"reward":{"experience":{"amount":80},"items":[]}}
~~~

## 验证

构建 API 镜像后运行 python scripts/test-challenge-reviews.py --api-image <镜像名>，使用隔离数据库，覆盖授权、真实上传、失败回滚与并发审批。scripts/test-weekly-progress.py 同参数回归旧模式。HabitRaid.Raids.Tests 的 ReadyIssuePostgresTests 对同一批记录比较周统计与鼓舞。
