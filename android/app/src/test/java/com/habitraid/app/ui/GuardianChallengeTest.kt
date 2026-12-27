package com.habitraid.app.ui

import com.habitraid.app.data.*
import org.junit.Assert.*
import org.junit.Test

class GuardianChallengeTest {
    private val snapshot = RaidBattleSnapshot("r", 1, "active", "2026-12-27T00:00:00Z", null,
        RaidBattleBoss("守护者", 0, 0, 1),
        listOf(RaidBattleMember("me", "本人", true, 8, 16, false, false, 40, 8, 1, null)),
        40, 9, RaidCosts(1,1,1,1), RaidBattleActions(true,true,false,false), null,
        RaidBattleRisk(0,8,8,0), emptyList(), challenge = BattleChallenge(2,60,40,1,10,6,8,200))

    @Test fun shieldAndInspirationFollowSnapshot() {
        assertEquals("预计造成 8 点伤害", snapshot.nightBreakdown())
        val partial = snapshot.copy(myRisk = RaidBattleRisk(0, 8, 3, 5))
        assertEquals("预计造成 8 点伤害", partial.nightBreakdown())
        assertEquals("预计造成 8 点伤害", partial.copy(challenge = null).nightBreakdown())
        assertTrue(snapshot.challenge!!.attackSummary().contains("预计攻击 6"))
        val changed = snapshot.challenge!!.copy(myContribution = 46, inspirationStacks = 2, bonusPercent = 20)
        assertEquals(46L, changed.myContribution)
        assertTrue(changed.attackSummary().contains("+20%"))
        assertFalse(raidIsSpectating(snapshot))
        assertTrue(raidIsSpectating(snapshot.copy(members = snapshot.members.map { it.copy(down = true) })))
    }

    @Test fun hardExperienceIndependentOfTeamAndFinalHp() {
        for (reason in listOf("Wipe", "Timeout")) {
            val result = parseRaidReport("""{"runId":"r","phase":"completed","reason":"$reason","endedAtUtc":"2026-12-25T00:00:00Z",
                "finalBossHp":0,"teamContribution":60,"myContribution":40,"myFinalHp":0,"experiencePercent":200,
                "reward":{"experience":{"amount":80},"items":[]},"ranking":[{"name":"我","contribution":40,"isMe":true}]}""")
            assertEquals("40 贡献 × 200% = 80 经验", result.experienceLine())
            assertEquals(result.experienceLine(), result.copy(teamContribution = 900).experienceLine())
            assertEquals("+80 经验", result.copy(experiencePercent = null).experienceLine())
            assertTrue(result.reward!!.items.isEmpty())
        }
    }
}
