package dev.kovrax.modupdater.core.update

import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.backup.BackupManager
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.ModCheck
import dev.kovrax.modupdater.core.mod.Hashing
import dev.kovrax.modupdater.core.mod.ModReadResult
import dev.kovrax.modupdater.core.mod.ModReader
import dev.kovrax.modupdater.core.source.ModVersion
import dev.kovrax.modupdater.core.source.ReleaseType
import dev.kovrax.modupdater.core.source.SourceKind
import dev.kovrax.modupdater.core.source.VersionFile
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdaterTest {
    @TempDir
    lateinit var game: Path

    private val mods: Path by lazy { game.resolve("mods").createDirectories() }

    /** A jar with a `fabric.mod.json` for [id] at [version], optionally with a `depends.minecraft` range. */
    private fun jarBytes(id: String, version: String, minecraft: String? = null): ByteArray {
        val out = ByteArrayOutputStream()
        val depends = minecraft?.let { """, "depends": {"minecraft": "$it"}""" } ?: ""
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("fabric.mod.json"))
            zip.write("""{"schemaVersion": 1, "id": "$id", "version": "$version"$depends}""".toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun installed(id: String, version: String, fileName: String = "$id-$version.jar") =
        mods.resolve(fileName).apply { writeBytes(jarBytes(id, version)) }
            .let { assertIs<ModReadResult.Success>(ModReader.read(it)).mod }

    private val served = mutableMapOf<String, ByteArray>()

    private fun http() = CoreHttp.create(MockEngine { request ->
        val body = served[request.url.toString()]
        if (body == null) respond("missing", HttpStatusCode.NotFound) else respond(body, HttpStatusCode.OK)
    })

    /** Plans an update of [id] to [version]; the server serves [served] bytes (default: a correct jar). */
    private fun plan(
        id: String, from: String, version: String,
        fileName: String = "$id-$version.jar",
        bytes: ByteArray? = jarBytes(id, version),
        publishedSha1: String? = bytes?.let { sha1(it) },
    ): PlannedUpdate {
        val mod = installed(id, from)
        val url = "https://cdn.test/$id/$fileName"
        if (bytes != null) served[url] = bytes
        val file = VersionFile(url, fileName, bytes?.size?.toLong() ?: 0, true, publishedSha1, null)
        val target = ModVersion(
            SourceKind.MODRINTH, "p-$id", "v-$id", version, version, ReleaseType.RELEASE, Instant.EPOCH,
            listOf("26.2"), listOf("fabric"), null, listOf(file), emptyList(),
        )
        return PlannedUpdate(ModCheck(mod, CheckStatus.UPDATE_AVAILABLE, target), target)
    }

    private fun sha1(bytes: ByteArray): String {
        val tmp = Files.createTempFile(game, "h", ".bin").apply { writeBytes(bytes) }
        return Hashing.of(tmp).sha1.also { Files.delete(tmp) }
    }

    private fun updater(backups: BackupManager = BackupManager()) = Updater(backups, http())

    private fun jarsInMods() = mods.listDirectoryEntries().map { it.name }.sorted()

    @Test
    fun `updates swap the jar, keep the old one in a snapshot, and can be rolled back`() = runTest {
        val sky = plan("skyblocker", "1.0", "2.0")
        val fps = plan("dynamicfps", "3.0", "3.1")
        val untouched = installed("fabric-api", "0.140")
        val progress = mutableListOf<UpdateProgress>()

        val report = updater().apply(mods, "26.2", listOf(sky, fps)) { progress += it }

        assertEquals(2, report.updated.size, report.failed.toString())
        assertEquals(listOf("dynamicfps-3.1.jar", "fabric-api-0.140.jar", "skyblocker-2.0.jar"), jarsInMods())
        assertTrue(untouched.path.exists())
        val snap = assertNotNull(report.snapshot)
        assertEquals(setOf("skyblocker-1.0.jar", "dynamicfps-3.0.jar"), snap.manifest.originals.map { it.fileName }.toSet())
        assertEquals(setOf("skyblocker-2.0.jar", "dynamicfps-3.1.jar"), snap.manifest.added.map { it.fileName }.toSet())
        assertFalse(game.resolve("mods-backup/.download").exists(), "temp downloads cleaned up")
        assertEquals(UpdateProgress(UpdateStage.SWAP, 2, 2), progress.last())

        val rollback = BackupManager().rollback(BackupManager().latest(mods)!!)
        assertTrue(assertIs<dev.kovrax.modupdater.core.backup.BackupResult.Ok<*>>(rollback).value.let {
            (it as dev.kovrax.modupdater.core.backup.RollbackReport).complete
        })
        assertEquals(listOf("dynamicfps-3.0.jar", "fabric-api-0.140.jar", "skyblocker-1.0.jar"), jarsInMods())
    }

    @Test
    fun `bad downloads leave the old jar alone and only good ones are swapped`() = runTest {
        val good = plan("good", "1", "2")
        val badHash = plan("badhash", "1", "2", publishedSha1 = "0".repeat(40))
        val wrongMod = plan("wrongmod", "1", "2", bytes = jarBytes("someone-else", "2"))
        val notJar = plan("notjar", "1", "2", bytes = "<html>oops</html>".toByteArray(), publishedSha1 = null)
        val missing = plan("missing", "1", "2", bytes = null)

        val report = updater().apply(mods, "26.2", listOf(good, badHash, wrongMod, notJar, missing))

        assertEquals(listOf("good"), report.updated.map { it.update.check.mod.metadata.id })
        val reasons = report.failed.associate { it.update.check.mod.metadata.id to (it.outcome as ModUpdateOutcome.Failed) }
        assertEquals(UpdateStage.VERIFY, reasons.getValue("badhash").stage)
        assertEquals(UpdateStage.VERIFY, reasons.getValue("wrongmod").stage)
        assertEquals(UpdateStage.VERIFY, reasons.getValue("notjar").stage)
        assertEquals(UpdateStage.DOWNLOAD, reasons.getValue("missing").stage)
        assertEquals(
            listOf("badhash-1.jar", "good-2.jar", "missing-1.jar", "notjar-1.jar", "wrongmod-1.jar"),
            jarsInMods(),
        )
        assertEquals(listOf("good-1.jar"), report.snapshot!!.manifest.originals.map { it.fileName })
    }

    @Test
    fun `a jar built for another Minecraft version is refused and the old jar kept`() = runTest {
        // Odin 0.4.1 from GitHub: no MC version in the name, fabric.mod.json says 26.3 only.
        val odin = plan("odin", "0.3.4", "0.4.1", fileName = "Odin-0.4.1.jar", bytes = jarBytes("odin", "0.4.1", ">=26.3- <26.4-"))
        val fits = plan("fits", "1", "2", bytes = jarBytes("fits", "2", "~26.2"))
        val noRange = plan("norange", "1", "2")

        val report = updater().apply(mods, "26.2", listOf(odin, fits, noRange))

        assertEquals(listOf("fits", "norange"), report.updated.map { it.update.check.mod.metadata.id }.sorted())
        val failed = assertIs<ModUpdateOutcome.Failed>(report.failed.single().outcome)
        assertEquals(UpdateStage.VERIFY, failed.stage)
        assertEquals("built for Minecraft 26.3, not 26.2", failed.reason)
        assertEquals(listOf("fits-2.jar", "norange-2.jar", "odin-0.3.4.jar"), jarsInMods())
        assertEquals(listOf("fits-1.jar", "norange-1.jar"), report.snapshot!!.manifest.originals.map { it.fileName }.sorted())

        // Unknown instance version: nothing to compare against, so the range isn't enforced.
        val again = plan("odin2", "0.3.4", "0.4.1", bytes = jarBytes("odin2", "0.4.1", ">=26.3- <26.4-"))
        assertEquals(1, updater().apply(mods, null, listOf(again)).updated.size)
    }

    @Test
    fun `nothing downloadable means no snapshot and no change`() = runTest {
        val offline = plan("a", "1", "2", bytes = null)
        val report = updater().apply(mods, "26.2", listOf(offline))
        assertNull(report.snapshot)
        assertEquals(listOf("a-1.jar"), jarsInMods())
        assertFalse(game.resolve("mods-backup").listDirectoryEntries().any { it.name != ".download" })
    }

    @Test
    fun `same file name is replaced in place`() = runTest {
        val odin = plan("odin", "0.4.0", "0.4.1", fileName = "odin-0.4.0.jar")
        val report = updater().apply(mods, "26.2", listOf(odin))
        assertEquals(1, report.updated.size, report.failed.toString())
        assertEquals(listOf("odin-0.4.0.jar"), jarsInMods())
        assertEquals("0.4.1", assertIs<ModReadResult.Success>(ModReader.read(mods.resolve("odin-0.4.0.jar"))).mod.metadata.version)
    }

    @Test
    fun `unsafe or clashing file names are refused before downloading`() = runTest {
        val traversal = plan("evil", "1", "2", fileName = "../evil.jar")
        val clash = plan("clash", "1", "2", fileName = "fabric-api-0.140.jar")
        installed("fabric-api", "0.140")
        val report = updater().apply(mods, "26.2", listOf(traversal, clash))
        assertEquals(0, report.updated.size)
        assertFalse(game.resolve("evil.jar").exists())
        assertEquals(jarBytes("fabric-api", "0.140").size, mods.resolve("fabric-api-0.140.jar").readBytes().size)
        assertTrue(Updater.isSafeFileName("Skyblocker-mc26.2-0.25.0.jar"))
        assertFalse(Updater.isSafeFileName("a/b.jar"))
        assertFalse(Updater.isSafeFileName("con.txt"))
    }

    @Test
    fun `planUpdates keeps only updates with a file`() {
        val withFile = plan("a", "1", "2")
        val upToDate = withFile.check.copy(status = CheckStatus.UP_TO_DATE)
        val noFile = withFile.check.copy(latest = withFile.target.copy(files = emptyList()))
        assertEquals(listOf(withFile), planUpdates(listOf(withFile.check, upToDate, noFile)))
    }

    @Test
    fun `a locked old jar (game running) keeps the old jar and takes the new one out`() = runTest {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"), "Windows file locks only")
        val sky = plan("skyblocker", "1.0", "2.0")
        val report = java.io.RandomAccessFile(sky.check.mod.path.toFile(), "r").use { updater().apply(mods, "26.2", listOf(sky)) }
        val failed = assertIs<ModUpdateOutcome.Failed>(report.results.single().outcome)
        assertEquals(UpdateStage.SWAP, failed.stage)
        assertTrue("Minecraft running" in failed.reason, failed.reason)
        assertEquals(listOf("skyblocker-1.0.jar"), jarsInMods())
    }

    @Test
    fun `an update that would add a missing dependency is held back, the rest go through`() = runTest {
        installed("lib", "1.0")
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("fabric.mod.json"))
            zip.write("""{"id": "needy", "version": "2.0", "depends": {"lib": ">=2.0"}}""".toByteArray())
            zip.closeEntry()
        }
        val needy = plan("needy", "1.0", "2.0", bytes = out.toByteArray())
        val fine = plan("fine", "1.0", "1.1")

        val report = updater().apply(mods, "26.2", listOf(needy, fine), fabricLoader = "0.20.1")

        val held = assertIs<ModUpdateOutcome.Failed>(report.results.first { it.update == needy }.outcome)
        assertEquals(UpdateStage.CONFLICT, held.stage)
        assertTrue("lib >=2.0" in held.reason, held.reason)
        assertEquals(listOf("fine-1.1.jar", "lib-1.0.jar", "needy-1.0.jar"), jarsInMods())
    }
}
