# #129 Android 读取接口契约与联调验收

源码基线：`73b62bc`；实测代码提交：`03c68b9a045f8a5c75770dd6585d01717c21edff`。本报告之后的提交仅补充验收材料。

实测时间：2026-12-15 15:26–15:27（北京时间）。环境：Android 17 / API 37 模拟器、JDK 21、.NET 10、PostgreSQL 17。API 从候选源码通过 `deploy/Dockerfile` 构建，使用临时 Compose 项目、独立数据库及模拟模型；Android 使用独立包名 `com.habitraid.app.evidence129`。

## 交付与复用

- 复用全部既有读取路由，按 Issue 的五类页面整理[请求、返回字段、错误码和重开顺序](../../standards/ANDROID_READ_CONTRACTS.md)。没有新增后端接口或数据库迁移。
- Android 补齐待确认 Agent 草稿回读、草稿状态查询、打卡详情查询、行动点流水读取与分页；保留习惯当前方案引用及周统计起止、方案版本。历史页面展示服务端流水及空状态。
- 复用既有 Android 单测和 instrumentation 入口；联调脚本复用 `test-checkin-queries.py` 的账号、习惯、方案和打卡夹具，以及 `test-agent-draft.py` 的模拟模型，不重写这些业务测试。

## 操作与结果

先在临时库建立三个账号、计数及计时习惯、归档习惯、待确认草稿、21 条历史与流水、含两名成员的小队和有效邀请。历史先按方案 v2（目标 10 pages）提交，再通过保存接口形成当前方案 v3（目标 20 pages）。仅在临时库调整历史日期和计时起点，以覆盖多页和累计时长。

第一次 Android 进程通过真实 `ServerRepository` 保存昵称、时区、提醒和注销申请，并将会话写入 Keystore。随后结束 instrumentation 进程、重启 API，再启动第二次 instrumentation，以新建 `HomeViewModel` 恢复会话并加载页面状态。所有读取经真实 Retrofit/HTTP，不使用页面数据假实现。

| Issue 验收项 | 实测结果 |
| --- | --- |
| 个人资料与注销冷启动、保存后读回 | 昵称 Read129、Asia/Shanghai、等级及头像框可读；注销状态 pending、截止时间非空且可取消，与另一个账号的 none 隔离。 |
| 活跃/归档习惯、详情、容量与提醒 | 活跃 2、归档 1，容量 2/20；提醒读回 enabled=true、08:30；详情当前计划引用及实际方案版本均为 v3。 |
| 当前方案与待处理 Agent 草稿 | 重新打开习惯读回 v3 及 PendingConfirmation 草稿；按草稿 ID 查询状态一致；无草稿映射为空状态。 |
| 本周与当日达标 | 周起止非空，周统计采用 v3；当日达标为 true，使用服务端统计。 |
| 当前计时会话 | 新页面读回 Paused，累计时长不少于 61 秒，不从页面打开时重新计时。 |
| 历史、详情与历史方案 | 第一页 20 条、hasMore=true；第二页追加至 21 条且无重复；末页后为空。按 ID 详情及所有历史记录均保留 v2 和目标 10 pages，未被当前 v3 覆盖。计时习惯无历史时返回空列表。 |
| 当前余额及流水 | 当前余额 21；流水第一页 20 条、第二页累计 21 条且无重复；末页后为空。另一个账号余额 0、流水为空。 |
| 小队、成员、管理权限与邀请码 | 冷启动读取本人小队；队长具编辑及解散权限，成员列表含两人且仅一条 isMe；当前邀请为 active。成员无编辑权，读取当前邀请码为 403；持码非成员可读预览。小队及成员超出末页为空，另一个账号小队列表为空。 |
| 空状态与账号隔离 | 另一个账号活跃、归档、流水及小队列表为空；其本人资料不会混入原账号数据。 |
| 不存在、跨账号与错误状态 | 习惯详情、提醒、方案、周统计、计时、历史过滤、打卡详情、草稿详情、小队详情/成员/当前邀请，对他人资源及随机不存在 ID 返回 404；pending 草稿的 404 为空。非法流水页码 400，无效会话 401。 |

结果：Android 单元测试 **75 项通过，0 失败**；调试 APK 与测试 APK 构建成功；模拟器 **8 组联调通过**。临时容器和数据卷清理退出码为 0，独立验收包及 adb 临时映射已移除。

## 版本与原始记录

| 产物 | SHA-256 / 镜像 ID |
| --- | --- |
| API 镜像 | `da88c91da99cad4811314adb988f29698f9489e4abe373bbd040f99c03027b25` |
| app-debug.apk | `c4796887a2f78c9755daa17098091c53c0802e547a1107afaaab9ffd1b221cc1` |
| app-debug-androidTest.apk | `fcc34921d6f1dbb4e065f058a7cab7112fb06cb66492c14a67f804d837025acf` |

脱敏记录：[版本、测试对象与清理结果](results.json)、[Android 保存进程](android-save.txt)、[Android 冷启动读取进程](android-cold.txt)、[单测汇总](unit-tests.json)。只记录一次性测试账号和资源编号，不包含密码、访问/续期令牌或邀请码明文。

## 复跑

在 `android` 目录使用 JDK 21 和已安装的 Android SDK 构建独立验收包：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest '-PacceptanceApplicationId=com.habitraid.app.evidence129'
```

启动一台模拟器与 Docker Desktop，回到仓库根目录运行：

```powershell
python scripts/test-android-reads.py --device emulator-5556 --adb '<Android SDK>/platform-tools/adb.exe'
```

将 serial 和 adb 路径替换为本机值。脚本拒绝覆盖已有同名验收包，自动建立临时数据库和模型；API 重启后重新读取动态端口。结果输出至 `artifacts/android-reads/`，结束时只清理本次测试资源。现有 CI 的 Android 任务继续运行单测和调试 APK 构建，模拟器实测记录随本报告提交。

设计差异：无。验收范围为 #129 的五类读取流程。
