package dev.kovrax.modupdater.app.mods

import dev.kovrax.modupdater.app.instances.instance
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.ModCheck
import dev.kovrax.modupdater.core.game.JavaProcess
import dev.kovrax.modupdater.core.game.Relaunch
import dev.kovrax.modupdater.core.game.RunningGame
import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.source.SourceKind
import dev.kovrax.modupdater.core.source.VersionFile
import dev.kovrax.modupdater.core.update.ModUpdateOutcome
import dev.kovrax.modupdater.core.update.ModUpdateResult
import dev.kovrax.modupdater.core.update.UpdateReport
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class GameGateTest {
    private val inst = instance("A")
    private val game = RunningGame(JavaProcess(42, "javaw ..."), Relaunch(listOf("prismlauncher.exe", "-l", "A")))
    private val file = VersionFile("https://x/sky-2.jar", "sky-2.jar", 1, true, null, null)

    private class Fake {
        var gameRunning = true
        var updates = 0
        val closed = mutableListOf<Long>()
        val launched = mutableListOf<Relaunch>()
    }

    private fun model(scope: TestScope, fake: Fake, closes: Boolean = true) = ModListModel(
        scope,
        check = { i, _ ->
            result(i, listOf(ModCheck(modFile("sky", "1"), CheckStatus.UPDATE_AVAILABLE, modVersion(SourceKind.MODRINTH, "2").copy(files = listOf(file))) to Identification.Unknown))
        },
        io = StandardTestDispatcher(scope.testScheduler),
        update = { _, plan, _ ->
            fake.updates++
            UpdateReport(null, plan.map { ModUpdateResult(it, ModUpdateOutcome.Updated(Path("/mods/sky-2.jar"))) })
        },
        findGames = { if (fake.gameRunning) listOf(game) else emptyList() },
        closeGame = { g -> fake.closed += g.process.pid; if (closes) fake.gameRunning = false; closes },
        launch = { fake.launched += it; true },
        pollMillis = 1_000,
    )

    @Test
    fun `running game holds the update until the app closes it, then offers a relaunch`() = runTest {
        val fake = Fake()
        val m = model(this, fake)
        m.show(inst); advanceUntilIdle()

        m.updateAll(); runCurrent(); advanceTimeBy(10); runCurrent()
        val waiting = assertIs<UpdateRun.GameRunning>(m.run)
        assertEquals(PendingConfirm.UPDATE, waiting.action)
        assertEquals(0, fake.updates, "nothing touched while the game runs")
        m.show(instance("B"))
        assertIs<UpdateRun.GameRunning>(m.run, "can't switch instance meanwhile")

        m.closeRunningGame(); advanceUntilIdle()
        assertEquals(listOf(42L), fake.closed)
        assertEquals(1, fake.updates)
        assertIs<UpdateRun.Done>(m.run)
        assertEquals(game.relaunch, m.relaunch)

        m.relaunchGame(); advanceUntilIdle()
        assertEquals(listOf(game.relaunch), fake.launched)
        assertNull(m.relaunch)
    }

    @Test
    fun `closing it yourself also continues`() = runTest {
        val fake = Fake()
        val m = model(this, fake)
        m.show(inst); advanceUntilIdle()
        m.updateAll(); advanceTimeBy(3_000)
        assertIs<UpdateRun.GameRunning>(m.run)

        fake.gameRunning = false
        advanceUntilIdle()
        assertEquals(1, fake.updates)
        assertEquals(emptyList(), fake.closed)
    }

    @Test
    fun `game that won't close keeps waiting with a note, and cancel stops it`() = runTest {
        val fake = Fake()
        val m = model(this, fake, closes = false)
        m.show(inst); advanceUntilIdle()
        m.updateAll(); advanceTimeBy(10)
        m.closeRunningGame(); advanceTimeBy(3_000)

        val waiting = assertIs<UpdateRun.GameRunning>(m.run)
        assertEquals(false, waiting.closing)
        assertEquals(true, waiting.note?.contains("didn't close"))
        m.dismissRun(); advanceUntilIdle()
        assertEquals(UpdateRun.None, m.run)
        assertEquals(0, fake.updates)
    }

    @Test
    fun `no game running goes straight to the update with no relaunch offered`() = runTest {
        val fake = Fake().apply { gameRunning = false }
        val m = model(this, fake)
        m.show(inst); advanceUntilIdle()
        m.updateAll(); advanceUntilIdle()
        assertIs<UpdateRun.Done>(m.run)
        assertNull(m.relaunch)
    }
}
