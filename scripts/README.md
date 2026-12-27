# 脚本导航

从仓库根目录运行下列命令。示例使用 PowerShell 7 和 Python 3.12。Linux 环境可将 `python` 换成 `python3`。工具安装与数据库配置见[开发环境与构建](../docs/setup/DEVELOPMENT.md)，CI 实际执行范围见[工作流](../.github/workflows/ci.yml)。

| 现在要做什么 | 推荐入口 | 运行范围 |
| --- | --- | --- |
| 启动开发环境 | [本机启动](#本机启动) | 本地开发数据库 |
| 快速验证现有验收记录 | [离线检查](#离线检查) | 无需 Docker 或模拟器 |
| 验证数据库、业务接口和模型调用 | [隔离集成测试](#隔离集成测试) | 各脚本自行启动临时服务 |
| 复现 CI 的基础 API 测试 | [共用测试服务](#共用测试服务) | 先准备独立的测试数据库 |
| 验证客户端与后端联动 | [Android 联调](#android-联调) | 区分 JVM 测试与设备操作 |
| 准备账号、复现场景或录制验收过程 | [保留现场的脚本](#保留现场的脚本) | 可能写入数据库、安装应用或推进测试时钟 |

## 本机启动

```powershell
.\scripts\start-dev.ps1
Invoke-RestMethod http://127.0.0.1:8080/health/ready
```

[start-dev.ps1](start-dev.ps1) 首次运行会从 `.env.example` 创建缺失的 `.env`，随后启动 Compose。增加 `-Android` 可构建并安装应用到 `emulator-5554`，需要项目本地 SDK 和 `HabitRaid_API_35`。增加 `-Offline` 只会让 Gradle 使用缓存。停止本地服务并保留数据可执行 `docker compose down`。

下面两个入口会调用真实外部服务，请单独按需运行。

- [call-agent.ps1](call-agent.ps1) 登录指定账号，使用该账号的模型配置生成习惯方案草稿。可能产生模型费用或创建习惯。
- [test-resend.ps1](test-resend.ps1) 读取本地发信配置并向 `-To` 指定地址发送真实邮件。

## 离线检查

```powershell
python scripts/test-android-ui-input.py
python scripts/test-review-privacy-clock.py
python scripts/test-dual-device-acceptance.py
python scripts/test-review-report-acceptance.py
```

[输入操作](test-android-ui-input.py)验证自动化输入逻辑，[测试时钟](test-review-privacy-clock.py)检查临时目录权限和时钟文件更新。[双设备副本](test-dual-device-acceptance.py)和[图文互审与跨周周报](test-review-report-acceptance.py)核对已归档的验收材料，两者不会启动设备或重新执行业务流程。

## 隔离集成测试

启动 Docker Desktop 后，按改动范围选跑。脚本创建独立项目或临时容器，结束时清理。首次运行可能下载镜像。以下四条可以分别执行。

```powershell
python scripts/test-data-model.py
python scripts/test-challenge-reviews.py
python scripts/test-challenge-balance.py
python scripts/test-weekly-report-acceptance.py
```

| 模块 | 脚本与覆盖内容 |
| --- | --- |
| 数据与账号 | [迁移及约束](test-data-model.py)、[账号找回与注销](test-account-recovery.py)、[私有数据完整性](test-private-data-integrity.py)、[会话与打卡综合验收](test-backend-acceptance.py) |
| 习惯与打卡 | [习惯管理](test-habit-management.py)、[容量及提醒](test-habit-limits-reminders.py)、[周进度](test-weekly-progress.py)、[记录查询](test-checkin-queries.py)、[行动点消费与撤回](test-spend-withdrawal.py) |
| 图文互审 | [跨队审核人和奖励](test-challenge-reviews.py)、[并发审核](test-review-concurrency.py)、[访问权限与跨周归档](test-review-privacy.py) |
| AI | [习惯草案与周报](test-agent-draft.py)、[周报统计、复用与重试](test-weekly-report-acceptance.py)。默认使用本地模拟网关。周报脚本的 `--real` 会调用真实模型 |
| 小队 | [邀请](test-squad-invitations.py)、[成员变更](test-squad-memberships.py)、[多账号验收](test-squad-acceptance.py) |
| 备战与启动 | [备战接口](test-raid-preparation.py)、[启动条件](test-raid-start-acceptance.py)、[启动回执丢失与恢复](test-issue196-start.py)、[开局快照](test-opening-acceptance.py)、[大厅与恢复](test-raid-continuity.py) |
| 战斗 | [难度与鼓舞数值](test-challenge-balance.py)、[行动并发](test-action-concurrency.py)、[多人夜袭](test-night-acceptance.py)、[离线跨日](test-offline-midnight.py) |
| 结束与结算 | [结局矩阵](test-raid-endings.py)、[离线跨场恢复](test-offline-raid-continuity.py)、[奖励结算](test-raid-settlement.py)、[发奖中断恢复](test-settlement-faults.py)、[历史记录](test-raid-history.py) |

补充检查可运行 `python scripts/test-raid-storage.py`。[副本存储预检](test-raid-storage.py) 还需本机 .NET 10 SDK，完成后会继续运行备战接口测试。结局矩阵与离线跨场恢复脚本默认使用 `auto`，手动模式会保留现场。

## 共用测试服务

以下用例使用已有服务并写入测试数据。先按[开发环境中的自动化验收](../docs/setup/DEVELOPMENT.md#自动化验收)设置临时 Compose 项目和 `HABITRAID_TEST_URL`，在示例的 `try` 内、服务就绪后运行。确保 API 和数据库指向同一测试项目，避免写入日常开发或演示库。

```powershell
foreach ($suite in 'account','habits','plans','checkins','profile','squads') {
    python "scripts/test-$suite.py"
    if ($LASTEXITCODE -ne 0) { throw "测试失败 $suite" }
}
python scripts/test-account.py --rate-limits
```

CI 顺序为[账号](test-account.py)、[习惯](test-habits.py)、[方案](test-plans.py)、[打卡](test-checkins.py)、[个人资料](test-profile.py)、[小队](test-squads.py)，最后测试限流。[profile_squad_checks.py](profile_squad_checks.py) 提供共用注册、请求和 SQL 辅助函数。

## Android 联调

### JVM 与真实 API

这些脚本使用隔离 Compose 服务和 Android 工程中的 JVM 测试，无需启动模拟器。先配置 JDK 21、Android SDK 和 Gradle 依赖缓存。部分脚本显式使用 `--offline`，可先执行一次 `.\android\gradlew.bat -p android :app:testDebugUnitTest`。

```powershell
python scripts/test-raid-battle-actions.py
python scripts/test-raid-night-return.py
```

- 实时战斗覆盖[断线恢复](test-raid-recovery.py)、[攻击、防御与支援](test-raid-battle-actions.py)、[打卡返回原场次](test-raid-night-return.py)、[救援与观战](test-raid-rescue-ui.py)。[协作综合验收](test-raid-collaboration.py)会复用断线恢复和打卡返回两个场景。
- 结算链路覆盖[消息与报告](test-raid-report-navigation.py)、[个人成长及物品](test-settlement-profile-inventory.py)、[结算后返回大厅](test-settlement-page-navigation.py)。

### 模拟器

使用专用测试设备。下列脚本可能安装、清除或卸载测试包，或修改模拟器状态。先执行 `adb devices` 核对目标，单设备脚本只连接一台测试模拟器。CI 使用 API 35、Google APIs、x86_64。

```powershell
python scripts/test-android-ui.py --records-only
python scripts/test-android-raid-history.py
```

[原生 UI 验收](test-android-ui.py)还支持 `--account-switch-only`、`--rotation-only` 和 `--timer-raid-only`。[副本历史](test-android-raid-history.py)独立执行。专项验收请先核对脚本开头指定的应用包、设备和参数，包括[重启后数据读取](test-android-reads.py)、[成长与账本](test-android-growth-ledger-readiness.py)、[资料成长](test-profile-growth.py)及[双设备会话](test-session-evidence.py)。

## 保留现场的脚本

这些工具服务于特定验收流程。先核对端口、镜像、项目名和目标设备。测试账号、邀请码、截图及日志应留在本地，提交验收材料前先脱敏。

| 场景 | 入口与注意事项 |
| --- | --- |
| 账号与打卡 | [页面验收账号](seed-android-page-acceptance.py)、[计数与计时入账](test-issue169.py)、[丢失回执恢复](test-checkin-recovery.py)会使用指定或当前的本地服务 |
| 小队与副本 | [准备环境](prepare-raid-acceptance.py)、[准备协作队伍](prepare-raid-collaboration.py)、[核对小队](test-squad-preparation-readback.py)、[核对副本](verify-raid-acceptance.py)。`--start-retained` 会正式启动保留场次 |
| 双端挑战 | [场景与时钟](prepare-dual-device-acceptance.py)、[设备安装和截图](capture-dual-device-acceptance.py)。普通与困难使用不同环境 |
| 跨日与跨周 | [离线跨日](manual-offline-midnight.py)、[互审与周报](prepare-review-report-acceptance.py)。推进测试时钟会改变后续场景 |

## 维护约定

脚本通过同级导入、`Path(__file__)` 或仓库根目录定位依赖。新增脚本时将入口补到对应分类。更名或移动前检查其他脚本、文档和 CI 的调用，例如 `git grep -n -F 'test-raid-preparation.py'`。
