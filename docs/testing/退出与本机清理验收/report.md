# #156、#157 验收记录

实现范围仅为当前设备退出、本机凭据清理失败提示与重试，以及对应测试。
不修改 CI、服务端业务或数据库，也不包含 #158 的换号整体验收。

| 验收项 | 验证方式 | 结果 |
| --- | --- | --- |
| 退出 401 后可续期 | Android 单测；真实 API 过期票据对照 | 续期后撤销当前会话 |
| 续期也失效 | Android 单测 | 安全退出 |
| 网络或服务失败 | Android 单测 | 保留重试，不宣称撤销成功 |
| 退出与在途续期竞争 | Android 单测 | 等待轮换后撤销，不恢复登录 |
| 同账号两台设备 | 两台独立 API 37 模拟器，经 ServerRepository 调用真实 API | 甲端过期票据退出成功，原会话续期 401；乙端读取和续期仍 200，数据库仅结束甲会话 |
| 删除返回 false、抛异常 | 故障注入单测及真实 Keystore 模拟器测试 | 隐藏账号数据，显示清理失败与重试 |
| 第一次清理失败、第二次成功 | 单测及模拟器测试 | 首次仅显示清理重试；成功后允许重新登录 |
| 清理后重启 | 强制停止应用后启动新测试进程 | 从磁盘读取不到旧凭据 |

复跑：在 `android` 目录执行：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <serial> shell am instrument -w com.habitraid.app.test/com.habitraid.app.SignOutStorageInstrumentation
adb -s <serial> shell am force-stop com.habitraid.app
adb -s <serial> shell am instrument -w -e coldReadOnly true com.habitraid.app.test/com.habitraid.app.SignOutStorageInstrumentation
```

存储测试应使用专用模拟器，会清理该测试安装的 `device_session`。
单测路径：`android/app/src/test/java/com/habitraid/app/ui/SignOutSafetyTest.kt`。
冷启动测试路径：`android/app/src/androidTest/java/com/habitraid/app/SignOutStorageInstrumentation.kt`。

服务端会话前后对照见 [server-evidence.json](server-evidence.json)，不含凭据或令牌摘要。

## 本次实测

- 基线 `52c79a5`；Android 单测 67/67 通过，应用和测试 APK 构建通过。
- 甲端 `emulator-5580`、乙端 `emulator-5582`，同账号分别登录并将各自凭据保存在 Keystore 中。测试入口 `deviceAction=login`；甲退出入口 `deviceAction=logout`，执行真实 `HomeViewModel.signOut`；乙端 `deviceAction=verify` 检查资料读取与续期。
- 甲端使用同一会话的过期访问票据；隔离 API 首次退出返回 401，续期后退出成功，原续期凭据再次使用为 401。甲端页面状态变为未登录，本地存储为空。乙端仍可读取和续期。
- 本机清理首次失败时，`email` 和 `showcase` 为空，习惯、小队和详情已清空，状态为 `cleanupRequired=true`，提示“本机登录状态清理失败，请重试清理”。存储恢复后第二次清理成功，状态为 `cleanupRequired=false`；强制停止应用后，新进程磁盘读取为空。
- API 使用隔离 PostgreSQL 和 `habitraid-limits-verified:local` 镜像。过期票据仅使用该测试实例的密钥准备，不改变生产令牌期限；复跑也可等待甲端访问票据到期后使用原票据（续期会话仍有效）。测试容器、卷与两台模拟器均已清理。

双设备测试在安装 APK 后运行以下入口。`<email>` 为隔离库中已注册的测试账号，测试密码固定为 `SignoutPassword123`；`<expired-access>` 为甲端同一会话的过期票据，勿将票据记录到日志或提交到仓库。

```powershell
adb -s <甲> shell am instrument -w -e deviceAction login -e testEmail <email> com.habitraid.app.test/com.habitraid.app.SignOutStorageInstrumentation
adb -s <乙> shell am instrument -w -e deviceAction login -e testEmail <email> com.habitraid.app.test/com.habitraid.app.SignOutStorageInstrumentation
adb -s <甲> shell am instrument -w -e deviceAction logout -e testEmail <email> -e expiredAccess <expired-access> com.habitraid.app.test/com.habitraid.app.SignOutStorageInstrumentation
adb -s <乙> shell am instrument -w -e deviceAction verify -e testEmail <email> com.habitraid.app.test/com.habitraid.app.SignOutStorageInstrumentation
```

登录测试仅为隔离票据准备在应用缓存写入 `test-access`，取出后即删除；不输出到测试日志。上述检查验证 Android 状态和真实网络行为，不包含 #158 的完整界面录屏。
