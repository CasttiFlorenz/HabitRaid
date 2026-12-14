# POC-07：打卡、流水和余额一致性复现记录

关联 #124。候选 API SHA：`77eef6c86e78099807dbb65083c15bc0f62ba5d6`。与 #121 同一轮运行、同一候选构建。

## 1. 执行与数据来源

本机 2026-12-14 16:27:39–16:28:53（Asia/Shanghai），项目 `habitraid-acceptance-9a7a93cb`。Python 集成脚本 17 组通过（#124 为 12 组），结束清理成功。完整元数据和测试脚本 SHA-256 见 [results.json](results.json)。

实际命令：

```sh
docker run --rm --mount type=bind,source=C:/Users/enxi_/.codex/worktrees/121-124-backend-acceptance/HabitRaid,target=/src --mount type=volume,source=habitraid-query-nuget-cache,target=/root/.nuget/packages -w /src mcr.microsoft.com/dotnet/sdk:10.0 dotnet publish server/HabitRaid.Api -c Release -o artifacts/acceptance-publish -p:NuGetAudit=false
docker build --quiet --build-context acceptance-publish=./artifacts/acceptance-publish -f artifacts/acceptance-runtime.Dockerfile -t habitraid-acceptance-verified:local .
python scripts/test-backend-acceptance.py --api-image habitraid-acceptance-verified:local
```

本机临时运行镜像的 Dockerfile：

```dockerfile
FROM habitraid-query-runtime-base:local
WORKDIR /app
COPY --from=acceptance-publish / ./
USER $APP_UID
ENTRYPOINT ["dotnet", "HabitRaid.Api.dll"]
```

`habitraid-query-runtime-base:local` 是本地缓存的 .NET 10 SDK 镜像标签。缓存 SDK/NuGet 用于本机构建，未替换项目依赖。任意支持 Docker 的机器可直接运行下面的标准入口，无需本地临时镜像、路径或缓存卷：

```sh
python scripts/test-backend-acceptance.py
```

独立库首先从旧账号表启动并升级，再创建第二账号。次数与计时均由正式 API 保存方案和提交。计时器时间戳及历史周日期使用 SQL 夹具，详见 [验收记录](report.md#2-数据与时间安排)。测试没有克隆入账或通过 SQL 直接完成撤回。

## 2. 实际响应样本

次数样本：目标 10 pages，每周 3 天，实际 12。首次 201，原请求重放 200，同日新请求 409，原 requestId 改数值 409。

```json
{
  "id": "5d89c9fe-3914-41f4-85d2-f8b2784db2f1",
  "habitId": "78c66066-dc96-e246-3538-3fda41c6aad1",
  "planVersion": 2,
  "checkInDate": "2026-12-14",
  "submittedAtUtc": "2026-12-14T08:28:02.860561Z",
  "status": "Valid",
  "method": "Count",
  "actualValue": 12,
  "targetValue": 10,
  "unit": "pages",
  "timerId": null,
  "completionRatio": 1.2,
  "week": {
    "start": "2026-12-14",
    "endExclusive": "2026-12-21",
    "targetDays": 3,
    "achievedDays": 1,
    "targetMet": false
  },
  "pointsAwarded": 1,
  "actionPointBalance": 1,
  "ruleVersion": 1,
  "visibility": "private"
}
```

计时样本：目标 60 秒，每周 2 天，实测实际值 61 秒；同 requestId 并发返回 201/200，同一条记录和 Credit。

```json
{
  "id": "eaec8b33-84a9-449a-a049-4658537f8e74",
  "habitId": "1d3fbc8c-690a-2e1b-0e55-0bc6232535de",
  "planVersion": 2,
  "checkInDate": "2026-12-14",
  "submittedAtUtc": "2026-12-14T08:28:05.900005Z",
  "status": "Valid",
  "method": "Timer",
  "actualValue": 61,
  "targetValue": 60,
  "unit": null,
  "timerId": "0382fa25-71f5-4763-aaf6-c03a0e41f704",
  "completionRatio": 1.0166666666666666,
  "week": {
    "start": "2026-12-14",
    "endExclusive": "2026-12-21",
    "targetDays": 2,
    "achievedDays": 1,
    "targetMet": false
  },
  "pointsAwarded": 1,
  "actionPointBalance": 1,
  "ruleVersion": 1,
  "visibility": "private"
}
```

## 3. 数据库前后统计

下表按账号统计所有测试习惯，包含用于旧版本、历史周与失败重试的独立样本，不能将账号余额误认为某个习惯的单独余额。有效条数不包括 Withdrawn。

| 检查点 | 账号 | 总记录 | 有效记录 | Credit 笔数 | Debit 笔数 | 余额 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 初始 | A | 0 | 0 | 0 | 0 | 0 |
| 初始 | B | 0 | 0 | 0 | 0 | 0 |
| 次数串行重试后 | A | 1 | 1 | 1 | 0 | 1 |
| 计时并发重放后 | B | 1 | 1 | 1 | 0 | 1 |
| 次数不同请求并发后 | A | 2 | 2 | 2 | 0 | 2 |
| 次数故障恢复后（含历史周样本） | A | 4 | 4 | 4 | 0 | 4 |
| 计时故障恢复后 | B | 2 | 2 | 2 | 0 | 2 |
| 撤回前 | A | 4 | 4 | 4 | 0 | 4 |
| 重复撤回后 | A | 4 | 3 | 4 | 1 | 3 |
| 最终 | B | 2 | 2 | 2 | 0 | 2 |

计时同请求并发仅一条有效打卡和一笔 Credit；次数不同请求并发亦如此。测试在 `DailyCheckIns` 插入触发器中用非事务回滚的 sequence 标记已进入临界区并 `pg_sleep(3)`；确认第一事务持有习惯锁后再启动第二请求，结果分别为 201/200 与 201/409。三个并发场景均记录 `gateReached=true`。

## 4. 故障注入与真实观测

脚本 `fail_ledger` 对指定测试账号和 Credit 或 Debit，临时在 `ActionPointLedgerEntries` 的 BEFORE INSERT 触发器抛出异常。核心 SQL 如下（`<account-id>` 和对象名由脚本为本轮生成）：

```sql
CREATE FUNCTION acceptance_fail() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW."AccountId" = '<account-id>'::uuid AND NEW."Direction" = 'Credit' THEN
    RAISE EXCEPTION 'Intentional acceptance ledger failure';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER acceptance_fail BEFORE INSERT ON "ActionPointLedgerEntries"
FOR EACH ROW EXECUTE FUNCTION acceptance_fail();
```

撤回场景将条件改为 `Debit`。脚本用 `try/finally` 删除触发器和函数，再提交完全相同请求，最后删除整个测试数据库卷。复跑上面的标准命令即可重新执行全部注入步骤；实际对象使用随机后缀，避免并行运行冲突。

| 注入位置 | HTTP | 比较范围 | 故障后观测 | 移除故障后的复测 |
| --- | --- | --- | --- | --- |
| 次数 Credit 插入 | 500 | 该账号全部打卡、流水、余额、计时器 | 前后完整数据相等；该习惯周进度 0 | 同 requestId，201，一条打卡及一笔 Credit |
| 计时 Credit 插入 | 500 | 同上，含计时器状态/版本/时间戳 | 前后完整数据相等；未留下 Completed 计时器或增加周进度 | 同 requestId，201，计时器 Completed、一条打卡及一笔 Credit |
| 撤回 Debit 插入 | 500 | 同上 | 原记录仍 Valid，余额未减，无 Debit，周进度仍 1 | 并发两次及串行一次均 200，仅一笔 Debit |

每次注入前后完整行快照在 [database-comparison.json](database-comparison.json) 的 `count-credit-rollback`、`timer-credit-rollback`、`withdrawal-debit-rollback`；对应 `*-retest` 与 `*-recovery` 包含恢复结果。

## 5. 撤回与最终对账

撤回该次数记录前，A 在所有习惯上有 4 条有效记录、4 笔 Credit、余额 4。并发及串行撤回后，仍有 4 条历史记录，其中有效 3 条、4 笔 Credit 和 1 笔 Debit，余额 3；该习惯实时周进度 1→0、todayAchieved 为 false。

```json
{
  "checkInId": "5d89c9fe-3914-41f4-85d2-f8b2784db2f1",
  "status": "Withdrawn",
  "pointsReversed": 1,
  "actionPointBalance": 3
}
```

旧次数记录详情仍用原方案 2、10 pages、每周 3 天；详情状态变为 Withdrawn。当前方案已是版本 3、计时、每周 4 天，当前周查询按 0/4 返回。原提交的历史周快照与余额快照不会被撤回改写，原 requestId 重放也不会重新入账。

两账号最终按 SQL 遍历全部记录、分页历史和流水，核对每个响应字段，余额等于 Credit 总额减 Debit 总额；每条记录恰有一笔原 Credit，且仅 Withdrawn 记录有一笔等额、同规则版本 Debit。A 最终余额 3，B 最终余额 2。账号间详情/习惯筛选/周进度均返回 404，传入 accountId 不能覆盖当前身份；只读前后所有相关行一致。

## 6. 首次异常、复测与 CI

前两轮停在 #121 刷新响应比较，尚未执行 POC-07；断言修正及原始失败摘要见 [#121 记录](../本人资料与会话验收/report.md#5-首次异常与复测)。本轮 POC-07 首次完整执行通过。三次故障注入的 500 是预期失败，去故障后的重试全部通过。没有观察到需修复的产品缺陷。

CI `backend-acceptance` 运行标准入口，始终上传结果 JSON、分 Issue 证据和容器日志。尚未推送，本地结果不能代替远端 CI 结果；推送后从该 job 的 `backend-acceptance-results` artifact 复核候选 SHA 和新一轮结果。
