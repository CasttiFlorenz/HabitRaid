# #339、#353 Android 验收

基线：远程 main `50eae8f`，2026-12-23 工作区修改。应用版本 `0.1.0-dev`；Java 21、Gradle 8.11.1、Android Emulator 37.3.10 / API 37。测试使用独立包 `com.habitraid.acceptance339353`，不修改日常应用数据。

## 设计与接口

依据 [CHANGELOG F12/F13](../../../CHANGELOG.md) 和 [接口约定](../../standards/CHALLENGE_REVIEWS.md)。

- #339：新备战默认 `timed-contribution`，选关和配置显示服务端两档 `nightDamage`、`experiencePercent` 与时长。成员准备显示服务端保存的 `challenge`，不根据当前目录重算旧快照。原有版本比较、重新确认和刷新机制继续使用；开场后禁止配置。
- #353：图文互审使用 `weeklyTargetCount`，每天可以多次通过，不限制为 7 次。普通计数、计时保留每周达标天数和每日目标。非当前方式的提交字段置空。首页按服务端单位展示周进度，次数进度使用连续进度条，避免创建任意多的分段控件。
- 互审已有方案的修改从下周生效，由后端处理；表单提示此规则。组队入口在未有队友时仍可用，无须先保存方案。
- 本次不包含证据上传、指定审核人和审批列表，这些属于后续互审任务。本次没有数据库迁移。

## 自动化

本地最终结果：339 项单测全部通过（新增 9 项），debug APK 构建通过。[机器可读结果](unit-results.json) 记录基线、应用版本及 APK 校验值。

`android` 目录运行：

```powershell
$env:ANDROID_HOME='D:\Android\SDK'
.\gradlew.bat --offline :app:testDebugUnitTest :app:assembleDebug
```

新增测试由现有 `.github/workflows/ci.yml` 的 Android 全量任务自动发现：

| 测试 | 覆盖 |
| --- | --- |
| ChallengeReviewContractsTest | 普通 3/100、困难 8/200 的服务端解析，保存快照优先于目录、10 次保存回读、模式切换请求无残留、周进度单位兼容 |
| Issue339RaidSelectionTest | 新配置采用贡献目标、成员刷新与确认、开场后设置器及保存被阻止 |
| Issue353PlanFieldsTest | 10 次、0/负数/小数/空值/溢出、切换后隐藏字段不参与提交、旧计数/计时目标保持、首页加载每周次数进度 |

按用户要求，不交付录屏与截图，撤去相应脚本及 CI 执行配置。现有 Android 全量单测 CI 会自动执行新增 9 项测试。[构建日志](final-build.log) 保留最终通过结果。

## 环境限制

本机 Docker Linux 服务未运行，默认 .NET SDK 为 9.0.201，而后端要求 .NET 10。本次未运行 `scripts/test-challenge-reviews.py` 的真实 PostgreSQL/API 回归；合并前应在项目 CI 或具备环境的机器补跑。原生 HTTP 夹具检查未完成，不作为通过依据。

## 缺陷与复测

原生验收发现：首页加载仍仅检查 `weeklyTargetDays`，导致互审方案保存成功后没有读取周进度。改为使用兼容天数和次数的 `configured` 判断，并增加 `homeLoadsWeeklyCountsWhenNoDailyTargetExists` 回归用例，覆盖周目标 10、实际完成 2、单位为次。

## 原生 UI CI 旧断言修复

[失败任务](https://github.com/CasttiFlorenz/HabitRaid/actions/runs/51331707468/job/158580317053) 在查找旧版“总经验”文案时中断，日志已显示新难度收益。已将断言更新为服务端两档夜袭与经验倍率，并核对保存后的限时贡献目标、挑战快照与准备页收益。

`python scripts/test-android-ui-input.py`：15 项全部通过（含新增 2 项挑战文案回归）。`python -m py_compile scripts/test-android-ui.py scripts/test-android-ui-input.py` 与 `git diff --check` 通过。完整模拟器/API 任务尚待推送后由 CI 复跑；本次修复不改变 Android 业务代码。
