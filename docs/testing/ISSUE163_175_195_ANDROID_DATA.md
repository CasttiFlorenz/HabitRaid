# Android 成长、行动点流水与个人备战接入（#163、#175、#195）

## 交付与页面接入

- #163：`ServerRepository.profileShowcase` 严格解析服务端成长字段，`AccountState.showcase` 提供等级、累计经验、本级经验、升级所需经验、剩余经验与满级标记。经验使用 `Long`，满级分母/剩余值保留 `null`。刷新失败保留旧内容并显示错误；退出清空。使用会话代次阻止旧账号的延迟响应覆盖新账号。F05-12 可直接读取这些字段。
- #175：`actionPointLedger` 提供独立于习惯详情的本人流水状态。`ActionPointListItem` 含显示名称、方向、数额、时间及 `ActionPointSource` 中的来源标识。副本消费来源仅含场次/行动标识，不会作为可撤回打卡。`loadActionPointLedger()` 刷新，`loadActionPointLedger(true)` 翻页，按流水 ID 去重。记录页提供刷新、更多和重试入口；F06-26 可使用相同状态扩展来源导航。
- #195：确认/取消只发送备战 ID、版本和本人的选择，服务端取会话身份。完成后调用 readiness 重新读取名单；请求中不发布新的已确认标记。返回前台重查配置，旧版本返回 409 时读回并提示重新确认。失败后 readiness 为未知并提供刷新，不保留虚假的已准备标记。`RaidReadiness` 为 F08-18 提供双方角色属性、本人风险、各项可支付状态、阻塞和权限。

### 三组资料映射

| 响应 | 页面 `showcase` |
| --- | --- |
| level=1, experience=0, experienceInLevel=0, required=100, remaining=100, isMaxLevel=false | 1 级，累计 0，本级 0/100，剩余 100 |
| level=2, experience=140, experienceInLevel=40, required=150, remaining=110, isMaxLevel=false | 2 级，累计 140，本级 40/150，剩余 110 |
| level=3, experience=3000000000, experienceInLevel=2999999750, required=null, remaining=null, isMaxLevel=true | 满级，累计值不溢出，两个可空字段保留 null |

`required`、`remaining` 分别对应接口的 `experienceRequiredForLevelUp`、`experienceRemainingForLevelUp`。单测使用独立验收曲线；真实接口使用数据库当前发布的曲线，不能在 UI 硬编码门槛。

### 三类流水映射

| reason | 名称 | direction | 来源 |
| --- | --- | --- | --- |
| CheckInCompleted | 打卡收入 | Credit | checkInId |
| CheckInWithdrawn | 打卡撤回冲销 | Debit | checkInId |
| RaidAction | 副本行动消费 | Debit | raidRunId / raidActionId，checkInId 可空 |

### 提供给 F06-26 的状态样例

| 场景 | ActionPointLedgerState |
| --- | --- |
| 初次加载 | loading=true, loaded=false, message=null |
| 真正空列表 | loaded=true, items=[], message=null, isEmpty=true |
| 成功 | loaded=true, items=[三类映射项], page=1, hasMore=true |
| 首次加载失败 | loaded=false, items=[], message=错误, isEmpty=false |
| 翻页失败 | 保留旧 items/page/hasMore，loading=false，retryLoadMore=true |
| 刷新失败 | 保留旧内容，retryLoadMore=false；重试仍读第一页 |
| 重试成功 | 更新内容/页码，message=null |
| 退出或切号 | 恢复默认状态；旧请求返回不再写入 |

## 自动化复测

单测：`android/app/src/test/java/com/habitraid/app/ui/Issue163175195Test.kt`。

```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --offline
```

覆盖三组资料响应到状态映射（含 Long 与满级 null）、刷新升级、失败保留、退出清空、会话失效后旧资料响应隔离、三类流水解析、初始失败/重试/空列表/翻页去重、失败请求页重试、切号迟到响应隔离、确认/取消读回、写入及读回失败、409 重新确认、返回前台核对版本、双方属性/风险/支付解析与备战切号隔离。

## 真实 API 与 Android 联调（未完成验收）

使用隔离 Compose 数据库、两个新注册账号、独立验收包和已运行的模拟器：

```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest '-PacceptanceApplicationId=com.habitraid.app.evidence163175195' --offline
cd ..
python scripts/test-android-growth-ledger-readiness.py --device emulator-5554 --adb D:/Android/SDK/platform-tools/adb.exe
```

脚本创建后端测试服务，计划由模拟器运行真实 Retrofit → HomeViewModel 状态验证。已通过真实注册/登录、打卡、撤回、保存小队配置及查询 readiness 构造数据，并读到 23 条流水（第一页 20 条、第二页 3 条）。模拟器首次读到 1 级/0 经验/0÷10 的资料状态，随后流水断言返回 `IllegalStateException`，尚未确认该失败来自客户端状态还是验收程序。后续尝试受模拟器 shell 无响应及 offline 阻断，未取得新的流水断言结果。测试容器与卷已清理。按任务方要求，停止扩展模拟器验收，提交当前代码与成功的自动化结果；不得将本节当作 Android 联调已通过。

### 待手动验收与复测

- **优先排查流水断言**：恢复模拟器后运行上述脚本。检查 `STATE ledger` 的 loaded、rows、page、error 及失败源码行。人工核对三类名称、收入/冲销方向、消费无 checkInId 时正常读取，23 条流水翻页后不重复；首次失败、翻页失败、刷新失败均能重试，失败不显示为空列表。
- **成长资料**：用真实账号先读取当前等级/经验，再改变账号进度并重新进入/刷新资料；确认字段更新。断网刷新保留旧等级；退出清空；切号后迟到响应不能覆盖新账号。满级时两个进度可空字段不误显示为 0 分母。
- **两端备战**：甲乙使用不同会话。乙确认 v1 后甲刷新看到 1 人；双方确认后能读取双方属性、本人风险及各项支付状态。甲保存 v2 后乙返回前台须显示新版本、旧确认失效；乙重新确认/取消后甲依次看到 1/0 人。
- **备战异常与切号**：请求中不显示新的已准备标记；确认写入失败或后续查询失败时显示“状态未确认”，刷新恢复；旧版本 409 后必须核对并重新确认。退出、切号、切队后旧响应不能覆盖当前页面。

以上状态逻辑已有 JVM 单测，但尚缺完成的真实 Android 联调证据；合并/关闭 issue 前应补齐。

当前 main 尚未提供战斗行动和结算奖励的公开写入路由，联调的副本消费沿用 `test-checkin-queries.py::raid_spend` 数据库夹具及真实 FIFO 分配触发器；升级通过隔离库的 `UserProgresses` 夹具从 1 级/0 经验改为 2 级/14 经验。分页通过移动测试打卡日期实现。这些夹具只验证真实读取及 Android 状态映射，不作为结算发奖或战斗扣费业务的端到端验收。不会修改现有开发账号、应用数据或开发数据库。

结果和脱敏响应见同目录的 `issue163-175-195/`；运行时原始结果写入被忽略的 `artifacts/android-growth-ledger-readiness/`，不提交凭据。

## 设计依据

沿用 SRS 图 7-8《副本结算与奖励》、图 7-3《打卡与行动点》、图 7-6《创建与启动副本》及小队大厅原型的数据职责。没有改变经验门槛、收支入账、确认规则、夜袭时间或战斗数值；本次只补齐 Android 数据契约、状态与接入入口。
