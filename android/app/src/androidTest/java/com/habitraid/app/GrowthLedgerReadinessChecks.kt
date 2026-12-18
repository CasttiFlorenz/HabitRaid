package com.habitraid.app

import com.habitraid.app.data.*
import com.habitraid.app.ui.HomeViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/** Real Retrofit -> page state checks against a disposable database, using two real sessions. */
internal class GrowthLedgerReadinessChecks(private val server: ServerRepository,
    private val fixture: JSONObject, private val output: StringBuilder) {
    suspend fun run() = withTimeout(120_000) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        fun model() = HomeViewModel(server, scope, habits = server, planRepository = server,
            squadRepository = server, raidRepository = server)
        suspend fun signedIn(email: String): HomeViewModel = model().also {
            it.login(email, "ValidPass123")
            check(it.state.first { state -> !state.busy }.email == email)
        }
        suspend fun settled(model: HomeViewModel) = model.squadPanel.first { !it.busy && !it.raid.busy }.raid
        try {
            val a = signedIn(fixture.getString("leaderEmail"))
            a.refreshProfile()
            val profile = checkNotNull(a.state.first { !it.busy }.showcase)
            check(profile.level == fixture.getInt("level"))
            check(profile.experience == fixture.getLong("experience"))
            check(profile.experienceInLevel == fixture.getLong("experienceInLevel"))
            check(profile.experienceRequiredForLevelUp == fixture.getLong("experienceRequiredForLevelUp"))
            output.append("PASS profile state level=${profile.level} experience=${profile.experience} progress=${profile.experienceInLevel}/${profile.experienceRequiredForLevelUp}\n")
            a.loadActionPointLedger()
            var ledger = a.actionPointLedger.first { !it.loading }
            while (ledger.hasMore) {
                a.loadActionPointLedger(true)
                ledger = a.actionPointLedger.first { !it.loading }
            }
            output.append("STATE ledger loaded=${ledger.loaded} rows=${ledger.items.size} page=${ledger.page} error=${ledger.message}\n")
            check(ledger.loaded && ledger.message == null && ledger.items.size == fixture.getInt("ledgerCount"))
            check(ledger.items.map { it.id }.distinct().size == ledger.items.size)
            check(ledger.items.map { it.kind }.toSet() == setOf(ActionPointKind.CheckInIncome,
                ActionPointKind.CheckInReversal, ActionPointKind.RaidExpense))
            val expense = ledger.items.single { it.kind == ActionPointKind.RaidExpense }
            check(expense.direction == "Debit" && expense.source?.checkInId == null && expense.source?.raidRunId != null)
            output.append("PASS three ledger kinds, nullable check-in source, ${ledger.items.size} distinct rows across pages\n")
            if (fixture.getString("phase") == "before") {
                val b = signedIn(fixture.getString("peerEmail"))
                val squadId = fixture.getString("squadId")
                for (m in listOf(a, b)) {
                    m.openSquadRaid(squadId); settled(m)
                    m.refreshRaidReadiness(); check(settled(m).readiness != null)
                }
                b.chooseRaidParticipation(true); check(settled(b).saved?.readyCount == 1)
                a.refreshRaidReadiness(); check(settled(a).saved?.readyCount == 1)
                output.append("PASS B confirms v1; A refresh sees readyCount=1\n")
                a.chooseRaidParticipation(true)
                val ready = checkNotNull(settled(a).readiness)
                check(ready.preview?.characters?.size == 2 && ready.preview?.myRisk != null && ready.canAfford != null)
                output.append("PASS two character stats, private night risk and affordability parsed\n")
                a.setRaidDifficulty("hard"); a.saveRaidPreparation()
                check(settled(a).saved?.version == 2)
                b.onForeground()
                val changed = settled(b)
                check(changed.saved?.version == 2 && changed.saved?.readyCount == 0)
                check(changed.readiness?.preparation?.members?.all { it.participating == null } == true)
                output.append("PASS A changes difficulty; B foreground reads v2 and needs reconfirmation\n")
                b.chooseRaidParticipation(true); settled(b)
                a.refreshRaidReadiness(); check(settled(a).saved?.readyCount == 1)
                b.chooseRaidParticipation(false); settled(b)
                a.refreshRaidReadiness(); check(settled(a).saved?.readyCount == 0)
                output.append("PASS B reconfirms then cancels v2; A reads readyCount=1 then 0\n")
                b.loadActionPointLedger()
                check(b.actionPointLedger.first { !it.loading }.isEmpty)
                output.append("PASS B ledger is independently empty\n")
            }
            a.signOut(); check(a.state.first { !it.busy }.email == null)
            check(a.state.value.showcase == null && a.actionPointLedger.value.items.isEmpty())
            output.append("PASS logout clears growth and ledger state\n")
        } finally { scope.cancel() }
    }
}
