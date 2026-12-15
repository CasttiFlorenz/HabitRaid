# HabitRaid 双设备退出与账号切换验收记录

关联任务：[Issue #158：F04-08 双设备回归退出与切号](https://github.com/CasttiFlorenz/HabitRaid/issues/158)

## 1. 测试目的与范围

验证甲乙两端登录同一账号后，甲端退出并切换账号，乙端仍保持原账号；核对登录身份、习惯列表、会话撤销、本机清理及故障重试结果。

## 2. 测试环境

| 项目 | 信息 |
| --- | --- |
| 测试人员 | 于恩熙（GitHub：StellarX12） |
| 记录整理日期 | 2026-12-15 |
| 应用名称 | HabitRaid |
| 应用版本 | `0.1.0-dev`，versionCode `1` |
| 生产源码基线 | `f06ad0feff25af8d2f588d2f8e2f265add497ac2` |
| 甲端 | HabitRaid-A，API 37.0，emulator-5556 |
| 乙端 | HabitRaid-B，API 37.0，emulator-5554 |
| 后端环境 | .NET 10、PostgreSQL 17 |
| 手工证据 | 四张截图与测试人员提供的操作说明，截图时间 10:49、10:50、10:53 |
| 自动化实测时间 | 2026-12-15 12:56:50–12:58:27（北京时间） |

两个现有安装包的 SHA-256 均为 `e38dfd94f655483b8dd227ba656b5b75be23ea90bbe75fcf251417a1e1d0b9d2`，与本地构建产物一致。候选及日常后端 `HabitRaid.Api.dll` SHA-256 均为 `fdf07122288c0d62bb898754eb87b9e1eeda87b6b8b63d7b22be31bf84d2c1d9`。

自动化测试使用独立包名 `com.habitraid.app.evidence158`、隔离测试账号及数据库。各安装包、脚本、测试源码和镜像指纹见 [session-evidence.json](session-evidence.json)。

## 3. 测试准备

1. 启动 HabitRaid 后端，在甲乙两台模拟器安装相同版本的应用。
2. 准备账号 A：`2451782@tongji.edu.cn`，习惯为 `Read for 20 minutes every day`。
3. 准备账号 B：`eyu12732@gmail.com`，习惯为 `Drink 8 glasses of water daily`。
4. 甲乙两端登录账号 A；随后甲端退出 A，登录 B，乙端保持 A。

甲乙表示设备，A/B 表示账号。本记录不保存密码或登录令牌。

## 4. 测试过程与实际结果

### TC-01 两台设备登录同一账号

**操作步骤：** 甲乙两端分别登录账号 A，核对首页身份与习惯列表。

**预期结果：** 两端均显示账号 A 及其阅读习惯。

**实际结果：** 甲端 10:49、乙端 10:50 的截图均显示账号 A，习惯名称均为 `Read for 20 minutes every day`。

**判定：通过。**

![甲端显示账号 A 与阅读习惯](images/01-device-a-account-a.png)

![乙端显示同一账号 A 与阅读习惯](images/02-device-b-account-a.png)

### TC-02 甲端退出并切换账号

**操作步骤：** 在甲端退出账号 A，再登录账号 B，核对首页账号与习惯列表。

**预期结果：** 甲端显示账号 B 及其习惯，不显示账号 A 的阅读习惯。

**实际结果：** 测试人员确认完成退出和切号；10:53 截图显示账号 B 与 `Drink 8 glasses of water daily`，当前列表未显示 A 的阅读习惯。

**判定：通过。**

![甲端切换为账号 B，显示喝水习惯](images/03-device-a-account-b.png)

### TC-03 乙端保持原账号

**操作步骤：** 甲端完成切号后，核对乙端账号与习惯。另通过隔离测试执行甲端退出后的乙端资料读取及续期请求。

**预期结果：** 乙端保持账号 A，仍可访问服务。

**实际结果：** 乙端 10:53 截图仍显示账号 A 和阅读习惯；自动化实测中，甲端退出后乙端资料读取及续期均返回 HTTP 200。

**判定：通过。**

![甲端切号后，乙端仍保持账号 A](images/04-device-b-account-a-retained.png)

### TC-04 过期凭据退出及当前设备会话撤销

**操作步骤：** 使用隔离实例密钥将甲端同一会话的访问票据设为已过期，保持续期会话有效；执行实际 `HomeViewModel.signOut`，核对本地凭据与服务端会话，再使用旧续期凭据请求续期。

**预期结果：** 客户端续期后撤销甲端会话，旧会话不能继续续期，乙端会话有效。

**实际结果：** 过期访问票据请求退出返回 401；客户端完成续期及退出后显示“已退出登录”，本机凭据为空，账号及习惯/详情/小队状态清空；旧续期返回 401。数据库仅结束甲会话，乙端读取与续期仍返回 200。

| 会话 | 退出前 EndedAtUtc | 退出后 EndedAtUtc |
| --- | --- | --- |
| 甲 `8cce632c-9d8f-4a8e-832e-06fe76f92bd1` | null | `2026-12-15T04:58:14.251102+00:00` |
| 乙 `389ecb9c-4c59-4f23-bf2a-eaf8d7cd66ae` | null | null |

**判定：通过。**

### TC-05 清理故障、重试与冷启动

**操作步骤：** 分别注入本地删除返回 false 和抛异常，检查失败提示及内存数据；恢复存储并重试，强制停止进程后重新读取凭据。网络失败与续期竞争通过会话单测验证。

**预期结果：** 清理失败时不显示无条件成功，旧账号数据不可见；恢复后可清理，重启不恢复旧账号。网络失败保留重试，不虚报服务端撤销成功。

**实际结果：** 两种存储故障均进入 `cleanupRequired=true` 状态，显示清理失败及重试入口；恢复后 `cleanupRequired=false`，新进程从磁盘读不到旧凭据。67 项单测全部通过，其中 JSON 列出 17 项会话相关用例，覆盖断网、服务错误、续期竞争及清理重试。

**判定：通过。**

## 5. 结果汇总

| 用例 | 检查内容 | 结论 |
| --- | --- | --- |
| TC-01 | 双端登录同一账号 | 通过 |
| TC-02 | 甲端退出并切换账号，身份与习惯同步切换 | 通过 |
| TC-03 | 乙端保持原账号且可访问服务 | 通过 |
| TC-04 | 过期退出、旧续期拒绝及设备会话隔离 | 通过 |
| TC-05 | 清理故障、重试、网络失败与冷启动 | 通过 |

**测试人员确认：本次双设备登录、退出与账号切换验证通过。**

## 6. 自动化复跑与证据

```powershell
cd android
.\gradlew.bat '-PacceptanceApplicationId=com.habitraid.app.evidence158' :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
cd ..
docker build -t habitraid-session158:local -f deploy/Dockerfile .
python scripts/test-session-evidence.py --api-image habitraid-session158:local --device-a emulator-5556 --device-b emulator-5554
```

- 回归脚本：`scripts/test-session-evidence.py`。
- Android 测试入口：`android/app/src/androidTest/java/com/habitraid/app/SignOutStorageInstrumentation.kt`。
- 脱敏结果：[session-evidence.json](session-evidence.json)，包括时间顺序、HTTP 状态、会话前后数据、单测结果、版本指纹与清理结果。
- 手工页面与自动化技术结果分别记录。测试副本、隔离容器及数据卷均已清理，原 App 保留。
- 设计差异：无。取证环境与票据夹具配置修正后，自动化实测通过，未修改退出或存储业务实现。
