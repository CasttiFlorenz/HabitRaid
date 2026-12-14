# 退出与本机清理验收（#156、#157）

基线：`4b90559e97ae10a06f48e550c1323c80910dcaa1`。分支：`codex/156-157-signout-safety`。
本地验证时间：2026-12-14（北京时间）。最终修改以本报告所在提交为准。

## 行为与设计

- `/auth/logout` 返回 401 后继续校验续期会话；能够续期则用新访问令牌撤销当前设备，续期也返回 401 才清理已失效会话。服务错误或断网保留重试机会，不宣称已撤销。
- 退出等待同一刷新互斥锁，接收在途续期得到的新凭据用于撤销，但不恢复登录状态。旧业务请求因会话版本变化被取消，不允许晚到结果清空后续账号。
- 响应丢失时保留续期请求 UUID；已收到新凭据而撤销失败时保留新凭据用于重试。
- `SessionStore.clear(): Boolean` 传递落盘结果。返回 false 或抛异常均清除内存中的账号、资料、习惯、详情和小队，显示清理失败及重试按钮，完成清理前禁止恢复或登录其他账号。重试只执行本地清理。
- 沿用 SRS 7-1 当前设备退出边界，没有变更服务端协议、数据库或其他设备会话。存储失败重试是原流程的异常分支补充。

## 自动化结果

| 检查 | 实测结果 |
| --- | --- |
| Android 全部单测 | 68/68 通过；新增 `SignOutSafetyTest` 13 项 |
| Android 调试 APK、测试 APK | 构建通过，JBR 21 / API 35 |
| 在途续期与退出、响应丢失、撤销失败后重试、重复点击 | 单测通过 |
| 删除返回 false、删除抛异常 | 真实 API 37 模拟器及 Android Keystore：均通过 |
| 清理后强制停止应用再启动测试进程 | 新进程从 SharedPreferences / Keystore 读取为空 |
| PostgreSQL 与真实 API | 过期访问令牌退出 401，续期 200，再退出 204；原与轮换后续期、同 UUID 重放均 401 |
| 同账号第二会话 | 第一会话撤销后读取及续期仍为 200；数据库恰好一条会话结束 |
| 资源清理 | 本次隔离 PostgreSQL 容器、卷删除成功 |

服务端实测复用了本机 `habitraid-limits-verified:local` 镜像，镜像 ID 为
`sha256:0c1a4d01cb7987d2c8d9b3bb636098c347ede21ee2631a70b642fba5b03fa790`。
本次没有修改服务端生产代码。CI 默认从候选分支 Dockerfile 重新构建。

原始脱敏会话前后证据见 [server-evidence.json](server-evidence.json)。随机 ID 仅来自测试库，不包含邮箱、令牌或令牌摘要。

## 两次界面状态

| 阶段 | 账号与旧数据 | 提示与允许操作 |
| --- | --- | --- |
| 服务端撤销成功，本机第一次删除失败 | email / showcase 为空；习惯、小队和详情已清空 | “本机登录状态清理失败，请重试清理”，只显示“重试清理登录状态”按钮 |
| 存储恢复，第二次清理成功 | 保持未登录；新进程读不到旧凭据 | “本机登录状态已清理”，可以重新登录 |

以上由状态断言与真实存储测试验证。尚未执行两台完整客户端的录屏及换号端到端验收；该部分继续归入 #158。本报告的“第二会话”指真实 API 会话隔离测试，不冒充双设备界面实测。

## 复跑

单测和构建（需 JDK 21 与 Android SDK）：

```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

在专用模拟器安装两个 APK，以下将 `<serial>` 替换为其设备序号：

```powershell
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <serial> shell am instrument -w com.habitraid.app.test/com.habitraid.app.SignOutStorageInstrumentation
adb -s <serial> shell am force-stop com.habitraid.app
adb -s <serial> shell am instrument -w -e coldReadOnly true com.habitraid.app.test/com.habitraid.app.SignOutStorageInstrumentation
```

该存储测试会清空专用模拟器中的 `device_session`，请使用测试安装。两条首次检查应输出 `PASS commit false`、`PASS commit exception`；第二进程输出 `PASS new process: disk credential absent`。

仓库根目录运行真实 API 验证（需 Docker）：

```powershell
python scripts/test-signout-safety.py
```

脚本初始化隔离 PostgreSQL、构造无邮件测试账号及两条会话。仅在隔离 API 的密钥卷中用测试工具重新签发已过期的访问票据，不修改生产有效期；验证 HTTP 与数据库前后状态，并在 finally 中删除本次容器和卷。CI 上传 `artifacts/signout-safety/results.json`。

## 首轮异常与复测

首次单测有一项失败：旧测试替身没有实现续期，原测试预期所有退出 401 都直接成功。为该替身补充“续期也返回 401”，同时新增“退出 401、续期 200、再退出 204”的独立测试。最终增加“旧账号请求续期后再次返回迟到 401，不清空新账号”的回归，完整 68 项复测通过。
