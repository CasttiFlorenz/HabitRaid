# 小队与副本回归 #321

在独立工作树中执行，未连接录制数据库。以下为本次实测。

| 范围 | 操作与结果 |
| --- | --- |
| Android | 在 android 运行 gradlew.bat testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin，330 项中 323 通过、7 条件跳过，APK 与设备测试代码编译通过。离线缺少 AndroidX 依赖，联网补齐后成功。 |
| 规则 | dotnet run --project server/HabitRaid.Raids.Tests -- --balance 通过。RaidRewardRulesTests 覆盖零贡献、失败、非整除及重放。 |
| 持久化 | 使用独立 postgres:17-alpine，在仓库根目录运行 dotnet run --project server/HabitRaid.Raids.Tests --no-build -- <临时端口>。恢复、回滚、并发扣点、夜袭和升级回归通过。 |

## 接口与人工验收

邀请预览新增可空 leaderNickname。有效邀请码应显示队名、队长、人数与加入按钮，返回保留输入。满员与过期应拒绝加入。仅参战者可读报告，新增 ranking 数组，包含 name、contribution、isMe。按贡献降序，同分同名次。个人奖励读取实际流水。

前序双机观察：预览为 1/5，战报贡献 10 和 6，实际经验 6 和 3。此次未重新操作模拟器。合并检查以 PR 的 CI 记录为准。人工补验应包含头像框预览、佩戴与卸下，队长取消备战二次确认，战斗结束返回选关和历史战报回看。
