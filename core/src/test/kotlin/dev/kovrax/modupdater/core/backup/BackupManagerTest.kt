package dev.kovrax.modupdater.core.backup

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupManagerTest {
    @TempDir
    lateinit var game: Path

    private val mods: Path by lazy { game.resolve("mods").createDirectories() }

    /** A clock that moves one minute forward per call, so snapshots sort predictably. */
    private class StepClock(var now: Instant = Instant.parse("2026-11-27T12:00:00Z")) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant(): Instant = now.also { now = now.plus(Duration.ofMinutes(1)) }
    }

    private fun jar(name: String, content: String = name): Path = mods.resolve(name).apply { writeText(content) }

    private fun <T> BackupResult<T>.ok(): T = assertIs<BackupResult.Ok<T>>(this).value

    @Test
    fun `snapshot copies only the given jars next to mods, with a manifest`() {
        val a = jar("a-1.0.jar")
        jar("untouched.jar")
        val bm = BackupManager(clock = StepClock())

        val snap = bm.create(mods, listOf(a)).ok()

        assertEquals(game.resolve("mods-backup"), snap.dir.parent)
        assertEquals(listOf("a-1.0.jar", "snapshot.json"), snap.dir.listDirectoryEntries().map { it.name }.sorted())
        assertEquals("a-1.0.jar", snap.dir.resolve("a-1.0.jar").readText())
        assertEquals(listOf("a-1.0.jar"), snap.manifest.originals.map { it.fileName })
        assertTrue(a.exists(), "the original stays in mods")
        assertEquals(listOf(snap), bm.list(mods))
    }

    @Test
    fun `rollback removes added jars and restores originals, then is marked done`() {
        val old = jar("sky-1.0.jar", "old")
        val bm = BackupManager(clock = StepClock())
        var snap = bm.create(mods, listOf(old)).ok()
        // The update: swap in the new jar.
        Files.delete(old)
        val new = jar("sky-2.0.jar", "new")
        snap = bm.recordAdded(snap, new).ok()

        val report = bm.rollback(snap).ok()

        assertEquals(listOf("sky-1.0.jar"), report.restored)
        assertEquals(listOf("sky-2.0.jar"), report.removed)
        assertTrue(report.complete)
        assertEquals("old", mods.resolve("sky-1.0.jar").readText())
        assertFalse(new.exists())
        assertTrue(bm.list(mods).single().rolledBack)
        assertNull(bm.latest(mods))
        assertIs<BackupResult.Failed>(bm.rollback(bm.list(mods).single()))
    }

    @Test
    fun `rollback works when the new jar has the same file name`() {
        val odin = jar("Odin.jar", "0.4.0")
        val bm = BackupManager(clock = StepClock())
        var snap = bm.create(mods, listOf(odin)).ok()
        odin.writeText("0.4.1")
        snap = bm.recordAdded(snap, odin).ok()

        bm.rollback(snap).ok()

        assertEquals("0.4.0", odin.readText())
    }

    @Test
    fun `rollback never deletes or overwrites a jar it can't prove is its own`() {
        val old = jar("a-1.jar", "old")
        val bm = BackupManager(clock = StepClock())
        var snap = bm.create(mods, listOf(old)).ok()
        Files.delete(old)
        val new = jar("a-2.jar", "new")
        snap = bm.recordAdded(snap, new).ok()
        new.writeText("user replaced it")
        jar("a-1.jar", "user put another a-1 here")

        val report = bm.rollback(snap).ok()

        assertEquals(2, report.problems.size)
        assertEquals("user replaced it", new.readText())
        assertEquals("user put another a-1 here", mods.resolve("a-1.jar").readText())
        assertFalse(bm.list(mods).single().rolledBack, "incomplete rollback isn't marked done")
    }

    @Test
    fun `damaged backup stops the rollback before anything changes`() {
        val old = jar("a-1.jar", "old")
        val bm = BackupManager(clock = StepClock())
        var snap = bm.create(mods, listOf(old)).ok()
        Files.delete(old)
        val new = jar("a-2.jar", "new")
        snap = bm.recordAdded(snap, new).ok()
        snap.dir.resolve("a-1.jar").writeText("corrupted")

        assertIs<BackupResult.Failed>(bm.rollback(snap))
        assertTrue(new.exists())
    }

    @Test
    fun `prune keeps the newest N and ignores foreign folders`() {
        val a = jar("a.jar")
        val bm = BackupManager(keep = 3, clock = StepClock())
        val snaps = List(5) { bm.create(mods, listOf(a)).ok() }
        val foreign = bm.backupRoot(mods).resolve("my-own-stuff").createDirectories()

        val removed = bm.prune(mods).ok()

        assertEquals(snaps.take(2).map { it.dir }.toSet(), removed.toSet())
        assertEquals(snaps.drop(2).reversed().map { it.dir }, bm.list(mods).map { it.dir })
        assertTrue(foreign.exists())
        assertEquals(snaps.last().dir, bm.latest(mods)?.dir)
    }

    @Test
    fun `snapshots made in the same second get distinct folders`() {
        val a = jar("a.jar")
        val fixed = Clock.fixed(Instant.parse("2026-11-27T12:00:00Z"), ZoneOffset.UTC)
        val bm = BackupManager(clock = fixed)
        val one = bm.create(mods, listOf(a)).ok()
        val two = bm.create(mods, listOf(a)).ok()
        assertTrue(one.dir != two.dir)
        assertTrue(two.dir.name.endsWith("-2"))
        assertEquals(2, bm.list(mods).size)
    }

    @Test
    fun `bad input fails without leaving a snapshot`() {
        val bm = BackupManager(clock = StepClock())
        val outside = game.resolve("elsewhere.jar").apply { writeText("x") }
        assertIs<BackupResult.Failed>(bm.create(mods, listOf(outside)))
        assertIs<BackupResult.Failed>(bm.create(mods, listOf(mods.resolve("missing.jar"))))
        assertEquals(emptyList(), bm.list(mods))
    }
}
