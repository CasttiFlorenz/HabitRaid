# HabitRaid Android 客户端

用 Android Studio 打开 `android/`，选择 `app` 模块和一台 API 26 以上的设备。项目使用 Kotlin、Jetpack Compose 和 Material 3，编译环境需要 JDK 17 或 21 与 Android SDK 35。

## 从页面找到代码

源码位于 [com.habitraid.app](app/src/main/java/com/habitraid/app/)。[MainActivity.kt](app/src/main/java/com/habitraid/app/MainActivity.kt) 负责应用入口和页面切换，[HomeViewModel.kt](app/src/main/java/com/habitraid/app/ui/HomeViewModel.kt) 连接页面状态与操作。[ServerRepository.kt](app/src/main/java/com/habitraid/app/data/ServerRepository.kt) 集中定义 Retrofit 接口和请求实现。

下表中的文件位于 [ui/](app/src/main/java/com/habitraid/app/ui/) 或 [data/](app/src/main/java/com/habitraid/app/data/)。

| 要改的功能 | 页面与状态 | 数据与设备能力 |
| --- | --- | --- |
| 登录、退出与会话恢复 | `HomeViewModel.kt`、`RegistrationRules.kt` | `SessionStore.kt` |
| 习惯配置、计时和提醒 | `PlanEditor.kt`、`FocusTimerPage.kt` | `HabitReminderScheduler.kt` |
| 图文提交和队友审核 | `ReviewSubmissionPanel.kt`、`ReadingDialog.kt`、`ReadingController.kt` | `ReviewSubmissionRepository.kt`、`AndroidEvidenceImages.kt` |
| 小队和副本准备 | `SquadSettingsPanel.kt`、`RaidContinuityPanel.kt` | `SquadRepository.kt`、`RaidPreparationRepository.kt` |
| 战斗操作和实时同步 | `RaidActionController.kt`、`RaidBattleMonitor.kt` | `RaidActionRepository.kt`、`RaidLiveTransport.kt` |
| 打卡记录、周报与副本结算 | `RecordsPanel.kt`、`WeeklySection.kt`、`RaidReportPanel.kt` | `RecordsRepository.kt`、`RaidReportRepository.kt` |
| 个人资料、物品与模型配置 | `ProfileEditor.kt`、`ProfileInventoryPanel.kt`、`AgentSettingsEntry.kt` | `ProfileInventoryRepository.kt`、`AgentSettings.kt` |

统一调整配色、控件或页头时，先查看 `HabitRaidTheme.kt`、`AppComponents.kt` 和 `AppPageHeader.kt`。

## 联调与验证

按[环境指南](../docs/setup/DEVELOPMENT.md)准备 SDK 并启动[后端](../server/README.md)。模拟器默认通过 `http://10.0.2.2:8080/` 访问宿主机。切换服务时，在构建命令后加 `'-PapiBaseUrl=http://10.0.2.2:19080/'`，替换为实际地址并保留末尾斜杠。真机需使用设备可访问的服务地址。

在仓库根目录用 PowerShell 运行 JVM 测试并打包调试版。

```powershell
.\android\gradlew.bat -p android :app:testDebugUnitTest :app:assembleDebug
```

APK 位于 `android/app/build/outputs/apk/debug/app-debug.apk`。普通单测见 [src/test](app/src/test/)，设备测试见 [src/androidTest](app/src/androidTest/)。改动相册权限、会话恢复或双端战斗时，还需在设备上验证对应流程，参考[验收记录](../docs/testing/)。
