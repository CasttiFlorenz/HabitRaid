# Issue #194 副本备战联调记录

基线：`main` `5e07c03`；实现分支：`feat/194-raid-preparation`。使用隔离 Compose 测试项目及临时账号，不使用现有用户数据库。

## 需求与验收

- 从当前小队大厅传真实 `squadId`，读取 #188 的选项与 #189 的已保存配置。
- 队长保存参战成员、目标、时长、难度及模板版本；退出重进后读回相同值。
- 旧配置版本写入遭拒后读回当前版本，要求显式核对，不自动覆盖。
- 切换小队清除旧选项和成员范围；普通成员无保存入口。

## 自动化结果

在仓库根目录运行：

```powershell
cd android
$env:ANDROID_HOME='D:\Android\SDK'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --offline --no-daemon
cd ..
python scripts/test-raid-preparation.py
```

Android 测试与 APK 构建通过。`android/app/src/test/java/com/habitraid/app/ui/Issue194RaidPreparationTest.kt` 覆盖队长保存读回重开、版本冲突、切换小队和普通成员权限。

隔离 HTTP 脚本 7 组通过：`authenticated-options-and-minimum-team-size`、`two-players-earn-opening-cost-with-idempotent-check-ins`、`leader-only-save-and-shared-scope`、`self-only-confirm-cancel-concurrent-and-restart`、`compare-and-swap-and-invalidate-prior-confirmations`、`rejoining-does-not-restore-old-choice`、`disabled-template-rechecked-on-write`。脚本使用真实 API、临时 PostgreSQL 与带身份请求，验证保存后 GET 读回及 `409 raid_preparation_stale` 不改变现有配置。

## 模拟器待验收

1. 用两个账号组成小队，队长打开“小队大厅 → 查看成员与邀请 → 副本备战配置”，确认选项可选、两人被列入参战范围。
2. 选择“击败 Boss”、合法时长和难度，保存；返回小队再进入，核对版本及三个值与服务端一致。
3. 第二个账号先查看配置；队长修改并保存后，第二个账号重新进入能看到新版本。若发生旧版本冲突，页面必须提示核对当前配置，不能自动再次保存。
4. 切换到另一小队，确认旧队的选项、成员和备战配置不会显示。
