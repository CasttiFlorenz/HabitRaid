# 挑战与图文互审联调

接口前缀为 /api/v1，均需登录。对应 [设计变更](../../CHANGELOG.md) F12、F13、F11，分别补充副本行动时序图的难度快照和打卡方式与证据用例图的审核分支。

## #332 队长选择难度

GET /squads/{id}/raid-options 返回 challenges。队长 PUT /squads/{id}/raid-preparation 时保留 templateId、templateVersion、participantMembershipIds、durationMinutes，选择 objective=timed-contribution 和 difficulty=normal 或 hard。旧 defeat-boss 仍可用。普通夜伤 3、经验 100%，困难夜伤 8、经验 200%。客户端不能指定倍率。准备页 GET 读取 challenge，开战按准备版本冻结，不随模板变更重算。

## #345 每周按次

POST /habits 可传 name、requestId 和正整数 weeklyReviewTarget，直接建立第一版互审方案。已有习惯用 PUT /habits/{id}/check-in-plan，例如

~~~json
{"method":"review","weeklyTargetCount":10,"expectedVersion":1,"requestId":"00000000-0000-4000-8000-000000000001"}
~~~

首次配置立即生效，涉及互审的后续修改从上海时间下周一零点生效。GET 同一路径查当前版本，指定 atUtc 查对应时刻版本。次数无七天上限，普通计数和计时仍按天。互审不能通过普通打卡或计时器直接入账。

## #347、#349 提交与审核

1. POST /evidence-images，multipart 字段 file，保存每次返回的 imageId。
2. POST /habits/{habitId}/review-submissions，传 requestId、squadId、reviewerIds（同队其他成员的账号 UUID 数组）、imageIds（本人未绑定的 1 至 5 张图片）和可选 note（最多 200 个文本元素）。成功 201，保存 id。相同请求重试复用记录，待审不奖励。非法内容返回 400，跨队指定返回 403。
   #354 原生客户端可改传 `reviewerMembershipIds`（当前小队成员列表的 `membershipId` 数组），无需读取队友账号 UUID。它与 `reviewerIds` 必须二选一。服务端在授权且加锁的当前名单中转换，拒绝本人、跨队、已离队及账号已删除的成员；旧 `reviewerIds` 请求保持兼容。同一请求编号重放按已保存的成员引用核对，不将新成员重新映射到旧申请。成员列表原隐私字段不变。

3. 指定队友 POST /review-submissions/{id}/decisions，传 {"decision":"approve"} 或 {"decision":"reject"}。一票通过，全拒才拒绝。核对原成员身份，跨周待审归档。通过时写打卡和行动点，同一事务失败全部回滚。重试不会重复奖励。

## #352 读取与存储

周进度读取 targetCount、achievedCount 和 unit。例，同一习惯一天两次审核通过，每周目标 10 次时进度为 2/10，奖励 1 行动点，当日鼓舞增加 10%。鼓舞按通过时刻落入时间窗的不同习惯计算。待审、拒绝和过期不计。

部署 API 前应用 20261223082934_RecordReviewCheckIns。DailyCheckIns 普通模式保留每日唯一，互审按提交 ID 区分，正奖励每天每习惯唯一。互审历史快照的 WeeklyTargetDays 和 AchievedDaysAfterSubmit 表示次数。备注改用 text，应用层按文本元素校验。已有同日多条记录时不能直接回退到旧唯一索引。

## 验证

构建 API 镜像后运行 python scripts/test-challenge-reviews.py --api-image <镜像名>，使用隔离数据库，覆盖授权、真实上传、失败回滚与并发审批。scripts/test-weekly-progress.py 同参数回归旧模式。HabitRaid.Raids.Tests 的 ReadyIssuePostgresTests 对同一批记录比较周统计与鼓舞。
