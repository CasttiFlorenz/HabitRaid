package com.habitraid.app.ui

import org.junit.Assert.*
import org.junit.Test

class Issue267Test {
    @Test fun submittingNeverNavigatesAwayFromForm(){assertEquals(AppBackTarget.Blocked,appBackTarget(true,true,history=true))}
    @Test fun historyBackReturnsToHabitBeforeLeavingHabit(){assertEquals(AppBackTarget.History,appBackTarget(false,true,history=true,plan=true))}
    @Test fun historyOpenedFromRecordsReturnsToRecordList(){assertEquals(AppBackTarget.Habit,appBackTarget(false,true,history=true,fromRecords=true))}
    @Test fun planBackReturnsToCheckIn(){assertEquals(AppBackTarget.Plan,appBackTarget(false,true,plan=true))}
    @Test fun settingsBackClosesSettingsFirst(){assertEquals(AppBackTarget.HabitSettings,appBackTarget(false,true,settings=true))}
    @Test fun habitRootBackLeavesDetail(){assertEquals(AppBackTarget.Habit,appBackTarget(false,true))}
    @Test fun profileAndDeletionEditorsReturnToProfile(){assertEquals(AppBackTarget.Profile,appBackTarget(false,false,profileEditor=true));assertEquals(AppBackTarget.Profile,appBackTarget(false,false,accountSettings=true))}
    @Test fun registrationAndRecoveryBackReturnToLogin(){assertEquals(AppBackTarget.Login,appBackTarget(false,false,authForm=true))}
    @Test fun accountAndRecordRootsReturnHome(){assertEquals(AppBackTarget.Home,appBackTarget(false,false))}
    @Test fun avatarKeysHaveHumanLabelsAndUnknownKeysStayPrivate(){assertEquals("冒险者",appAvatarLabel("adventurer"));assertEquals("守护者",appAvatarLabel("guardian"));assertEquals("默认头像",appAvatarLabel(null));assertEquals("自定义头像",appAvatarLabel("internal_resource_7"))}
    @Test fun timerStatesNeverExposeProtocolValues(){assertEquals("计时中",appTimerLabel("Running",true));assertEquals("已暂停",appTimerLabel("Paused",true));assertEquals("尚未开始",appTimerLabel(null,true));assertEquals("正在查询计时",appTimerLabel(null,false));assertEquals("计时状态待刷新",appTimerLabel("internal_state",true))}
}
