package dev.kovrax.modupdater.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import dev.kovrax.modupdater.app.instances.InstancesState
import dev.kovrax.modupdater.app.instances.groupByLauncher
import dev.kovrax.modupdater.app.instances.instance
import dev.kovrax.modupdater.app.mods.IconCache
import dev.kovrax.modupdater.app.mods.ModListState
import dev.kovrax.modupdater.app.mods.ModRow
import dev.kovrax.modupdater.app.mods.RowNote
import dev.kovrax.modupdater.app.mods.RowActions
import dev.kovrax.modupdater.core.identify.SourceLink
import dev.kovrax.modupdater.app.mods.UpdateRun
import dev.kovrax.modupdater.app.mods.PendingConfirm
import dev.kovrax.modupdater.core.backup.BackedUpFile
import dev.kovrax.modupdater.core.game.JavaProcess
import dev.kovrax.modupdater.core.game.Relaunch
import dev.kovrax.modupdater.core.game.RunningGame
import dev.kovrax.modupdater.core.backup.RollbackReport
import dev.kovrax.modupdater.core.backup.Snapshot
import dev.kovrax.modupdater.core.backup.SnapshotManifest
import dev.kovrax.modupdater.core.check.ModCheck
import dev.kovrax.modupdater.core.update.ModUpdateOutcome
import dev.kovrax.modupdater.core.update.ModUpdateResult
import dev.kovrax.modupdater.core.update.PlannedUpdate
import dev.kovrax.modupdater.core.update.UpdateProgress
import dev.kovrax.modupdater.core.update.UpdateReport
import dev.kovrax.modupdater.core.update.UpdateStage
import dev.kovrax.modupdater.app.mods.modFile
import dev.kovrax.modupdater.app.mods.modVersion
import dev.kovrax.modupdater.core.check.ChannelChoice
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.conflict.Conflict
import dev.kovrax.modupdater.core.conflict.Severity
import dev.kovrax.modupdater.core.instance.Launcher
import dev.kovrax.modupdater.core.instance.ModLoader
import dev.kovrax.modupdater.core.instance.ScanProblem
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.SourceKind
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.Path
import kotlin.io.path.outputStream
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Renders screens offscreen to `app/build/preview/` so the look can be checked without opening a
 * window (BRAIN.md → Decision log).
 */
class RenderPreviewTest {
    @TempDir
    lateinit var dir: Path

    private fun render(name: String, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(width = 1100, height = 720, density = Density(1f)) { AppTheme(content) }
        val image = try {
            scene.render(0)
            scene.render(1_000_000_000L) // let 200 ms animations settle
        } finally {
            scene.close()
        }
        val png = image.encodeToData(EncodedImageFormat.PNG)!!.bytes
        val out = File("build/preview/$name.png").apply { parentFile.mkdirs(); writeBytes(png) }
        assertTrue(out.length() > 0)
    }

    /** A jar holding a 64×64 PNG icon, like a real mod. */
    private fun jarWithIcon(name: String, color: Int): Path {
        val surface = Surface.makeRasterN32Premul(64, 64)
        surface.canvas.clear(color)
        surface.canvas.drawRect(Rect.makeXYWH(16f, 16f, 32f, 32f), Paint().apply { this.color = Color.WHITE })
        val png = surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
        val jar = dir.resolve("$name.jar")
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("assets/$name/icon.png")); zip.write(png); zip.closeEntry()
        }
        return jar
    }

    private val sample = listOf(
        instance(".minecraft", Launcher.VANILLA, mc = "26.1.2"),
        instance("Skyblock 26.2", Launcher.PRISM, mc = "26.2", loaderVersion = "0.20.1"),
        instance("Dungeons", Launcher.PRISM),
        instance("Old Forge pack", Launcher.PRISM, loader = ModLoader.FORGE, mc = "1.20.1", loaderVersion = "47.3.0"),
        instance("skyblock fiyr", Launcher.MODRINTH),
    )
    private val instances = InstancesState.Loaded(groupByLauncher(sample), listOf(ScanProblem(Path("/x"), "bad")))

    private fun row(name: String, installed: String, latest: String?, source: SourceKind?, status: CheckStatus, jar: Path? = null) =
        ModRow(name, name.lowercase(), jar ?: Path("/mods/$name.jar"), jar?.let { "assets/${it.fileName.toString().removeSuffix(".jar")}/icon.png" },
            installed, latest, source, status, emptyList())

    @Test
    fun `main screen with mods`() {
        val sky = jarWithIcon("skyblocker", 0xFF2E7D32.toInt())
        val firm = jarWithIcon("firmament", 0xFF8E24AA.toInt())
        listOf(sky, firm).forEach { assertNotNull(IconCache.load(it, "assets/${it.fileName.toString().removeSuffix(".jar")}/icon.png")) }
        val mods = ModListState.Loaded(
            listOf(
                row("Odin", "0.4.1", null, SourceKind.MODRINTH, CheckStatus.INCOMPATIBLE)
                    .copy(needsMinecraft = "26.3", note = RowNote("No 26.2 build on Modrinth or GitHub", true)),
                row("Skytils", "2.1.0", "2.0.4", SourceKind.MODRINTH, CheckStatus.INCOMPATIBLE).copy(needsMinecraft = "26.3"),
                row("Skyblocker", "mc26.1.2-0.24.7", "mc26.2-0.25.0", SourceKind.GITHUB, CheckStatus.UPDATE_AVAILABLE, sky),
                row("Dynamic FPS", "3.102.5+26.1.2-fabric", "3.103.0+26.2-fabric", SourceKind.MODRINTH, CheckStatus.UPDATE_AVAILABLE),
                row("SkyHanni", "9.5.0", null, SourceKind.GITHUB, CheckStatus.FAILED),
                row("SkyblockAddons", "1.4.0", null, SourceKind.MODRINTH, CheckStatus.NO_COMPATIBLE_VERSION)
                    .copy(note = RowNote("Moved on to MC 26.3 — no 26.2 build", true)),
                row("some-private-mod", "1.0", null, null, CheckStatus.UNKNOWN),
                row("Firmament", "41.2.0", "41.2.0", SourceKind.MODRINTH, CheckStatus.UP_TO_DATE, firm)
                    .copy(note = RowNote("Newer builds are for MC 26.3 only", false)),
                row("Fabric API", "0.140.0+26.2", "0.140.0+26.2", SourceKind.MODRINTH, CheckStatus.UP_TO_DATE),
            ),
            unreadable = 1,
            conflicts = listOf(
                Conflict.Duplicate("dynamic_fps", listOf("cyemer-1.21.11.jar", "dynamic-fps-3.11.6+minecraft-1.21.11-fabric.jar")),
                Conflict.MissingDependency("skyblocker-5.1.0.jar", "Skyblocker", "fabric-api", listOf(">=0.130.0")),
                Conflict.Incompatible("sodium.jar", "Sodium", "optifabric", "1.14.0", "optifabric.jar", Severity.WARNING),
            ),
        )
        render("main") { MainScreen(instances, sample[1], mods, {}, {}, {}) }
    }

    @Test
    fun `no-fit rows - keep, link a source box open, kept and linked rows`() {
        val mods = ModListState.Loaded(
            listOf(
                row("SkyblockAddons", "1.4.0", null, SourceKind.MODRINTH, CheckStatus.NO_COMPATIBLE_VERSION)
                    .copy(note = RowNote("Moved on to MC 26.3 — no 26.2 build", true)),
                row("Odin", "0.4.1", null, SourceKind.MODRINTH, CheckStatus.INCOMPATIBLE)
                    .copy(needsMinecraft = "26.3", note = RowNote("No 26.2 build on Modrinth or GitHub", true)),
                row("some-private-mod", "1.0", null, null, CheckStatus.UNKNOWN),
                row("Fabric API", "0.140.0+26.2", "0.140.0+26.2", SourceKind.MODRINTH, CheckStatus.UP_TO_DATE),
                row("SkyBlock PV", "2.0.1", null, SourceKind.GITHUB, CheckStatus.NO_COMPATIBLE_VERSION)
                    .copy(keptFor = "26.2", linked = true),
            ),
            unreadable = 0,
        )
        render("mods-no-fit") {
            MainScreen(
                instances, sample[1], mods, {}, {}, {},
                rowActions = RowActions(startEditing = Triple("odin", "curseforge.com/minecraft/mc-mods/odin", SourceLink.HINT)),
            )
        }
    }

    @Test
    fun `beta channel with a pinned mod, rechecking`() {
        val mods = ModListState.Loaded(
            listOf(
                row("Skyblocker", "mc26.1.2-0.24.7", "mc26.2-0.25.0-beta.2", SourceKind.MODRINTH, CheckStatus.UPDATE_AVAILABLE)
                    .copy(channel = Channel.BETA),
                row("SkyHanni", "9.5.0", "9.5.0", SourceKind.GITHUB, CheckStatus.UP_TO_DATE)
                    .copy(channel = Channel.STABLE, pinned = Channel.STABLE),
                row("Firmament", "41.2.0", "41.2.0", SourceKind.MODRINTH, CheckStatus.UP_TO_DATE).copy(channel = Channel.BETA),
            ),
            unreadable = 0,
            refreshing = true,
        )
        render("main-beta") {
            MainScreen(
                instances, sample[1], mods, {}, {}, {},
                channels = ChannelChoice(Channel.BETA, mapOf("skyhanni" to Channel.STABLE)),
            )
        }
    }

    @Test
    fun `detail states`() {
        render("mods-loading") { MainScreen(instances, sample[1], ModListState.Loading, {}, {}, {}) }
        render("mods-unsupported") { MainScreen(instances, sample[3], ModListState.NotSupported(sample[3]), {}, {}, {}) }
        render("mods-failed") { MainScreen(instances, sample[1], ModListState.Failed("Network unreachable"), {}, {}, {}) }
    }

    @Test
    fun `sidebar states`() {
        render("loading") { MainScreen(InstancesState.Loading, null, ModListState.Idle, {}, {}, {}) }
        render("empty") { MainScreen(InstancesState.Loaded(emptyList(), emptyList()), null, ModListState.Idle, {}, {}, {}) }
        render("failed") { MainScreen(InstancesState.Failed("Access denied"), null, ModListState.Idle, {}, {}, {}) }
    }

    @Test
    fun `update all states`() {
        fun planned(id: String, name: String) =
            PlannedUpdate(ModCheck(modFile(id, name = name), CheckStatus.UPDATE_AVAILABLE), modVersion(SourceKind.MODRINTH, "2"))
        val plan = listOf(planned("skyblocker", "Skyblocker"), planned("dynamicfps", "Dynamic FPS"), planned("skyhanni", "SkyHanni"))
        val mods = ModListState.Loaded(
            listOf(
                row("Skyblocker", "mc26.1.2-0.24.7", "mc26.2-0.25.0", SourceKind.GITHUB, CheckStatus.UPDATE_AVAILABLE),
                row("Dynamic FPS", "3.102.5", "3.103.0", SourceKind.MODRINTH, CheckStatus.UPDATE_AVAILABLE),
                row("SkyHanni", "9.5.0", "9.6.0", SourceKind.GITHUB, CheckStatus.UPDATE_AVAILABLE),
                row("Fabric API", "0.140.0+26.2", "0.140.0+26.2", SourceKind.MODRINTH, CheckStatus.UP_TO_DATE),
            ),
            unreadable = 0,
            updates = plan,
        )
        render("update-confirm") { MainScreen(instances, sample[1], mods, {}, {}, {}, update = UpdateUi(startConfirm = PendingConfirm.UPDATE)) }
        render("update-running") {
            MainScreen(instances, sample[1], mods, {}, {}, {}, update = UpdateUi(UpdateRun.Running(UpdateProgress(UpdateStage.DOWNLOAD, 2, 3), 3)))
        }
        val report = UpdateReport(
            null,
            listOf(
                ModUpdateResult(plan[0], ModUpdateOutcome.Updated(Path("/mods/a.jar"))),
                ModUpdateResult(plan[1], ModUpdateOutcome.Updated(Path("/mods/b.jar"))),
                ModUpdateResult(plan[2], ModUpdateOutcome.Failed(UpdateStage.VERIFY, "SHA-256 doesn't match")),
            ),
        )
        val snap = Snapshot(
            Path("/game/mods-backup/2026-11-27_14-03-05"),
            SnapshotManifest(createdAt = "2026-11-27T14:03:05Z", modsDir = "/game/mods", originals = List(2) { BackedUpFile("old$it.jar", "x", 1) }),
        )
        render("update-done") { MainScreen(instances, sample[1], mods, {}, {}, {}, update = UpdateUi(UpdateRun.Done(report), snap)) }
        render("rollback-confirm") {
            MainScreen(instances, sample[1], mods, {}, {}, {}, update = UpdateUi(lastBackup = snap, startConfirm = PendingConfirm.ROLLBACK))
        }
        render("rollback-done") {
            MainScreen(
                instances, sample[1], mods, {}, {}, {},
                update = UpdateUi(UpdateRun.RolledBack(RollbackReport(listOf("a.jar", "b.jar"), listOf("a2.jar"), listOf("b2.jar changed since the update; left in place")))),
            )
        }
    }

    @Test
    fun `game running states`() {
        val mods = ModListState.Loaded(
            listOf(row("Skyblocker", "mc26.1.2-0.24.7", "mc26.2-0.25.0", SourceKind.GITHUB, CheckStatus.UPDATE_AVAILABLE)),
            unreadable = 0,
            updates = listOf(PlannedUpdate(ModCheck(modFile("skyblocker", name = "Skyblocker"), CheckStatus.UPDATE_AVAILABLE), modVersion(SourceKind.MODRINTH, "2"))),
        )
        val game = RunningGame(JavaProcess(9080, "javaw"), Relaunch(listOf("prismlauncher.exe", "-l", "26.2")))
        render("game-running") {
            MainScreen(instances, sample[1], mods, {}, {}, {}, update = UpdateUi(UpdateRun.GameRunning(PendingConfirm.UPDATE, listOf(game))))
        }
        val report = UpdateReport(null, listOf(ModUpdateResult(mods.updates[0], ModUpdateOutcome.Updated(Path("/mods/a.jar")))))
        render("update-done-relaunch") {
            MainScreen(instances, sample[1], mods, {}, {}, {}, update = UpdateUi(UpdateRun.Done(report), canRelaunch = true))
        }
    }
}
