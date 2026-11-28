package dev.kovrax.modupdater.app.mods

import dev.kovrax.modupdater.app.instances.instance
import dev.kovrax.modupdater.core.check.ChannelChoice
import dev.kovrax.modupdater.core.check.CheckReport
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.InstanceCheckResult
import dev.kovrax.modupdater.core.check.ModCheck
import dev.kovrax.modupdater.core.identify.IdentifiedBy
import dev.kovrax.modupdater.core.identify.IdentifiedMod
import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.identify.ModSources
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.ModLoader
import dev.kovrax.modupdater.core.mod.FabricModMetadata
import dev.kovrax.modupdater.core.mod.FileHashes
import dev.kovrax.modupdater.core.mod.ModFile
import dev.kovrax.modupdater.core.mod.ModReadResult
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.ModVersion
import dev.kovrax.modupdater.core.source.ReleaseType
import dev.kovrax.modupdater.core.source.SourceKind
import dev.kovrax.modupdater.core.source.VersionFile
import dev.kovrax.modupdater.core.update.ModUpdateOutcome
import dev.kovrax.modupdater.core.update.ModUpdateResult
import dev.kovrax.modupdater.core.update.UpdateProgress
import dev.kovrax.modupdater.core.update.UpdateReport
import dev.kovrax.modupdater.core.update.UpdateStage
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.kovrax.modupdater.core.identify.SourceLink
import dev.kovrax.modupdater.core.identify.UserChoices

internal fun modFile(id: String, version: String = "1.0.0", name: String? = null, icon: String? = null) = ModFile(
    Path("/mods/$id.jar"),
    FabricModMetadata(id, version, name, null, emptyList(), null, null, null, emptyMap(), emptyMap(), icon),
    FileHashes("a", "b"),
    1,
)

internal fun modVersion(source: SourceKind, number: String) = ModVersion(
    source, "p", "v", number, number, ReleaseType.RELEASE, Instant.EPOCH, listOf("26.2"), listOf("fabric"), null,
    emptyList(), emptyList(),
)

internal fun result(
    instance: Instance,
    checks: List<Pair<ModCheck, Identification>>,
    readFailures: Int = 0,
    skipped: String? = null,
) = InstanceCheckResult(
    report = CheckReport(instance, Channel.STABLE, checks.map { it.first }, skipped),
    identified = checks.map { IdentifiedMod(it.first.mod, it.second) },
    readFailures = List(readFailures) { ModReadResult.Failed(Path("/mods/bad$it.jar"), "bad") },
    identifyProblems = emptyList(),
    knownListProblems = emptyList(),
)

private fun found(sources: ModSources) = Identification.Identified(sources, IdentifiedBy.KNOWN_LIST)

class ModRowsTest {
    @Test
    fun `rows sort by status then name and pick the badge source`() {
        val inst = instance("A")
        val rows = result(
            inst,
            listOf(
                ModCheck(modFile("zeta", name = "Zeta"), CheckStatus.UP_TO_DATE, modVersion(SourceKind.MODRINTH, "1.0.0")) to
                    found(ModSources(modrinth = "x")),
                ModCheck(modFile("odin", name = "Odin"), CheckStatus.NO_COMPATIBLE_VERSION) to found(ModSources(github = "o/odin")),
                ModCheck(modFile("sky", "1.0", "Skyblocker"), CheckStatus.UPDATE_AVAILABLE, modVersion(SourceKind.GITHUB, "2.0")) to
                    found(ModSources(github = "s/s", modrinth = "y")),
                ModCheck(modFile("mystery"), CheckStatus.UNKNOWN) to Identification.Unknown,
                ModCheck(modFile("alpha", name = "Alpha"), CheckStatus.UP_TO_DATE) to found(ModSources(curseforge = 1)),
            ),
        ).toRows()

        assertEquals(listOf("Skyblocker", "Odin", "mystery", "Alpha", "Zeta"), rows.map { it.name })
        assertEquals(
            listOf(SourceKind.GITHUB, SourceKind.GITHUB, null, SourceKind.CURSEFORGE, SourceKind.MODRINTH),
            rows.map { it.source },
        )
        assertEquals("1.0 → 2.0", versionsText(rows[0]))
        assertEquals("1.0.0", versionsText(rows[1]))
    }

    @Test
    fun `counts line lists present statuses, most urgent first`() {
        fun row(s: CheckStatus) = ModRow("n", "id", Path("/x"), null, "1", null, null, s, emptyList())
        val state = ModListState.Loaded(
            listOf(row(CheckStatus.UP_TO_DATE), row(CheckStatus.UPDATE_AVAILABLE), row(CheckStatus.UP_TO_DATE)),
            unreadable = 0,
        )
        assertEquals("1 update · 2 up to date", state.countsLine())
    }

    @Test
    fun `minecraft note - moved on, not yet, nothing, newer elsewhere`() {
        fun check(s: CheckStatus, newest: String?, latest: ModVersion? = null) =
            ModCheck(modFile("odin"), s, latest, newestMinecraft = newest)
        assertEquals(RowNote("Moved on to MC 26.3 — no 26.2 build", true), minecraftNote(check(CheckStatus.NO_COMPATIBLE_VERSION, "26.3"), "26.2"))
        assertEquals(RowNote("No 26.2 build yet — newest is for 26.1.2", true), minecraftNote(check(CheckStatus.NO_COMPATIBLE_VERSION, "26.1.2"), "26.2"))
        assertEquals(RowNote("No 26.2 build on Modrinth or GitHub", true), minecraftNote(check(CheckStatus.INCOMPATIBLE, null), "26.2"))
        assertEquals(null, minecraftNote(check(CheckStatus.INCOMPATIBLE, null, modVersion(SourceKind.MODRINTH, "1")), "26.2"), "has a fix")
        assertEquals(RowNote("Newer builds are for MC 26.3 only", false), minecraftNote(check(CheckStatus.UP_TO_DATE, "26.3"), "26.2"))
        assertEquals(null, minecraftNote(check(CheckStatus.UP_TO_DATE, null), "26.2"))
        assertEquals(null, minecraftNote(check(CheckStatus.UPDATE_AVAILABLE, "26.3"), "26.2"))
    }
}

class ModListModelTest {
    private fun model(
        scope: TestScope,
        choices: UserChoices = UserChoices(null),
        check: suspend (Instance, ChannelChoice) -> InstanceCheckResult,
    ) = ModListModel(scope, check, io = StandardTestDispatcher(scope.testScheduler), choices = choices)

    @Test
    fun `keep a no-fit mod - calm row, sorted with up to date, undo brings the warning back`() = runTest {
        val inst = instance("A", mc = "26.2")
        val choices = UserChoices(null)
        var calls = 0
        val m = model(this, choices) { i, _ ->
            calls++
            result(
                i,
                listOf(
                    ModCheck(modFile("odin", "0.3.6", "Odin"), CheckStatus.NO_COMPATIBLE_VERSION, newestMinecraft = "26.3") to
                        found(ModSources(modrinth = "ODIN")),
                    ModCheck(modFile("fapi", name = "Fabric API"), CheckStatus.UP_TO_DATE) to found(ModSources(modrinth = "P")),
                ),
            )
        }
        m.show(inst); advanceUntilIdle()
        val odin = assertIs<ModListState.Loaded>(m.state).rows.first()
        assertEquals(listOf(RowAction.KEEP, RowAction.LINK), rowActions(odin))

        m.keep(odin)
        val kept = assertIs<ModListState.Loaded>(m.state)
        assertEquals(listOf("Fabric API", "Odin"), kept.rows.map { it.name }, "kept sorts with up to date")
        val keptOdin = kept.rows.last()
        assertEquals(RowNote("Kept — no 26.2 build", false), keptOdin.shownNote)
        assertEquals(listOf(RowAction.UNDO_KEEP), rowActions(keptOdin))
        assertEquals("1 up to date · 1 kept", kept.countsLine())
        assertTrue(choices.isKept("odin", "0.3.6", "26.2"))
        assertEquals(1, calls, "keep needs no new check")

        m.show(null); m.show(inst); advanceUntilIdle()
        assertTrue(assertIs<ModListState.Loaded>(m.state).rows.last().kept, "cached rows re-marked")

        m.undoKeep(keptOdin)
        val back = assertIs<ModListState.Loaded>(m.state).rows.first()
        assertEquals("Odin", back.name)
        assertEquals(RowNote("Moved on to MC 26.3 — no 26.2 build", true), back.shownNote)
    }

    @Test
    fun `link a source - bad links explain, a good one is saved and every instance is checked again`() = runTest {
        val a = instance("A", mc = "26.2")
        val b = instance("B", mc = "26.2")
        val choices = UserChoices(null)
        val checked = mutableListOf<String>()
        val m = model(this, choices) { i, _ ->
            checked += i.name
            result(i, listOf(ModCheck(modFile("odin"), CheckStatus.NO_COMPATIBLE_VERSION) to found(ModSources(modrinth = "ODIN"))))
        }
        m.show(b); advanceUntilIdle()
        m.show(a); advanceUntilIdle()
        val row = assertIs<ModListState.Loaded>(m.state).rows.single()

        assertEquals(SourceLink.HINT, m.linkSource(row, "https://curseforge.com/x"))
        assertEquals(null, choices.find("odin"))

        assertNull(m.linkSource(row, "https://github.com/fork/odin-262"))
        advanceUntilIdle()
        assertEquals(ModSources(github = "fork/odin-262"), choices.find("odin"))
        val linked = assertIs<ModListState.Loaded>(m.state).rows.single()
        assertTrue(linked.linked)
        assertEquals(listOf(RowAction.KEEP, RowAction.UNLINK), rowActions(linked))

        m.show(b); advanceUntilIdle()
        assertEquals(listOf("B", "A", "A", "B"), checked, "cache dropped: B is checked again too")

        m.unlink(linked); advanceUntilIdle()
        assertNull(choices.find("odin"))
        assertEquals(false, assertIs<ModListState.Loaded>(m.state).rows.single().linked)
    }

    @Test
    fun `checks a supported instance and caches the result`() = runTest {
        val inst = instance("A")
        var calls = 0
        val m = model(this) { i, _ ->
            calls++
            result(i, listOf(ModCheck(modFile("a"), CheckStatus.UP_TO_DATE) to Identification.Unknown), readFailures = 2)
        }
        m.show(inst)
        assertIs<ModListState.Loading>(m.state)
        advanceUntilIdle()
        val loaded = assertIs<ModListState.Loaded>(m.state)
        assertEquals(1, loaded.rows.size)
        assertEquals(2, loaded.unreadable)

        m.show(null)
        m.show(inst); advanceUntilIdle()
        assertEquals(1, calls)

        m.refresh(); advanceUntilIdle()
        assertEquals(2, calls)
    }

    @Test
    fun `unsupported instances are not checked`() = runTest {
        val forge = instance("F", loader = ModLoader.FORGE)
        val m = model(this) { _, _ -> error("must not be called") }
        m.show(forge)
        assertEquals(ModListState.NotSupported(forge), m.state)
    }

    @Test
    fun `skipped report and exceptions become states, failures are not cached`() = runTest {
        val inst = instance("A")
        var fail = true
        val m = model(this) { i, _ -> if (fail) error("offline") else result(i, emptyList(), skipped = "Minecraft version unknown") }
        m.show(inst); advanceUntilIdle()
        assertEquals(ModListState.Failed("offline"), m.state)
        fail = false
        m.show(inst); advanceUntilIdle()
        assertEquals(ModListState.Skipped("Minecraft version unknown"), m.state)
    }

    @Test
    fun `switching instances cancels the running check`() = runTest {
        val a = instance("A")
        val b = instance("B")
        val m = model(this) { i, _ ->
            result(i, listOf(ModCheck(modFile(i.name), CheckStatus.UP_TO_DATE) to Identification.Unknown))
        }
        m.show(a)
        m.show(b); advanceUntilIdle()
        assertEquals("B", assertIs<ModListState.Loaded>(m.state).rows.single().modId)
    }

    @Test
    fun `channel changes recheck with the new choice, keep rows visible, and reuse the cache`() = runTest {
        val inst = instance("A")
        val seen = mutableListOf<ChannelChoice>()
        val m = model(this) { i, choice ->
            seen += choice
            result(i, listOf(ModCheck(modFile("sky"), CheckStatus.UP_TO_DATE, channel = choice.forMod("sky")) to Identification.Unknown))
        }
        m.show(inst); advanceUntilIdle()

        m.setDefaultChannel(Channel.BETA)
        assertEquals(true, assertIs<ModListState.Loaded>(m.state).refreshing, "old rows stay while rechecking")
        advanceUntilIdle()
        val beta = assertIs<ModListState.Loaded>(m.state)
        assertEquals(false, beta.refreshing)
        assertEquals(Channel.BETA, beta.rows.single().channel)
        assertEquals(null, beta.rows.single().pinned)

        m.setModChannel("sky", Channel.STABLE); advanceUntilIdle()
        val pinned = assertIs<ModListState.Loaded>(m.state).rows.single()
        assertEquals(Channel.STABLE, pinned.channel)
        assertEquals(Channel.STABLE, pinned.pinned)

        m.setModChannel("sky", null)
        assertEquals(Channel.BETA, assertIs<ModListState.Loaded>(m.state).rows.single().channel, "cached, no new check")
        m.setDefaultChannel(Channel.BETA)
        assertEquals(
            listOf(ChannelChoice.STABLE, ChannelChoice(Channel.BETA), ChannelChoice(Channel.BETA, mapOf("sky" to Channel.STABLE))),
            seen,
        )
    }

    @Test
    fun `update all applies the plan, reports progress, then rechecks`() = runTest {
        val inst = instance("A")
        var updated = false
        var checks = 0
        val file = VersionFile("https://x/sky-2.jar", "sky-2.jar", 1, true, null, null)
        val m = ModListModel(
            this,
            check = { i, _ ->
                checks++
                val c = if (updated) ModCheck(modFile("sky", "2"), CheckStatus.UP_TO_DATE)
                else ModCheck(modFile("sky", "1"), CheckStatus.UPDATE_AVAILABLE, modVersion(SourceKind.MODRINTH, "2").copy(files = listOf(file)))
                result(i, listOf(c to Identification.Unknown))
            },
            io = StandardTestDispatcher(testScheduler),
            update = { _, plan, progress ->
                assertEquals(listOf("sky"), plan.map { it.check.mod.metadata.id })
                progress(UpdateProgress(UpdateStage.SWAP, 1, 1))
                updated = true
                UpdateReport(null, plan.map { ModUpdateResult(it, ModUpdateOutcome.Updated(Path("/mods/sky-2.jar"))) })
            },
        )
        m.show(inst); advanceUntilIdle()
        assertEquals(1, assertIs<ModListState.Loaded>(m.state).updates.size)

        m.updateAll()
        assertEquals(true, m.run.busy)
        m.setDefaultChannel(Channel.BETA)
        assertEquals(ChannelChoice.STABLE, m.channels, "no channel change mid-update")
        advanceUntilIdle()

        assertEquals(1, assertIs<UpdateRun.Done>(m.run).report.updated.size)
        assertEquals(2, checks, "instance checked again after the update")
        assertEquals(CheckStatus.UP_TO_DATE, assertIs<ModListState.Loaded>(m.state).rows.single().status)
        m.dismissRun()
        assertEquals(UpdateRun.None, m.run)
    }

    @Test
    fun `roll back undoes the last snapshot, then rechecks and looks up the next backup`() = runTest {
        val inst = instance("A")
        var backups = listOf(
            dev.kovrax.modupdater.core.backup.Snapshot(
                Path("/b/1"),
                dev.kovrax.modupdater.core.backup.SnapshotManifest(createdAt = "2026-11-27T12:00:00Z", modsDir = "/mods", originals = emptyList()),
            ),
        )
        var checks = 0
        val m = ModListModel(
            this,
            check = { i, _ -> checks++; result(i, emptyList()) },
            io = StandardTestDispatcher(testScheduler),
            latestBackup = { backups.firstOrNull() },
            rollback = { snap ->
                assertEquals(Path("/b/1"), snap.dir)
                backups = emptyList()
                dev.kovrax.modupdater.core.backup.BackupResult.Ok(
                    dev.kovrax.modupdater.core.backup.RollbackReport(listOf("a.jar"), listOf("a2.jar"), emptyList()),
                )
            },
        )
        m.show(inst); advanceUntilIdle()
        assertEquals(Path("/b/1"), m.lastBackup?.dir)

        m.rollBack()
        assertEquals(true, m.run.busy)
        m.show(instance("B"))
        assertIs<ModListState.Loaded>(m.state, "no switching mid-rollback")
        assertEquals(true, m.run.busy)
        advanceUntilIdle()

        assertEquals(listOf("a.jar"), assertIs<UpdateRun.RolledBack>(m.run).report.restored)
        assertEquals(null, m.lastBackup)
        assertEquals(2, checks)
    }
}
