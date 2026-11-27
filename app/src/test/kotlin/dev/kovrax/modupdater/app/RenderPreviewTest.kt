package dev.kovrax.modupdater.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import dev.kovrax.modupdater.app.instances.InstancesState
import dev.kovrax.modupdater.app.instances.groupByLauncher
import dev.kovrax.modupdater.app.instances.instance
import dev.kovrax.modupdater.core.instance.Launcher
import dev.kovrax.modupdater.core.instance.ModLoader
import dev.kovrax.modupdater.core.instance.ScanProblem
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Renders screens offscreen to `app/build/preview/` so the look can be checked without opening a
 * window (BRAIN.md → Decision log).
 */
class RenderPreviewTest {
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

    private val sample = listOf(
        instance(".minecraft", Launcher.VANILLA, mc = "26.1.2"),
        instance("Skyblock 26.2", Launcher.PRISM, mc = "26.2", loaderVersion = "0.20.1"),
        instance("Dungeons", Launcher.PRISM),
        instance("Old Forge pack", Launcher.PRISM, loader = ModLoader.FORGE, mc = "1.20.1", loaderVersion = "47.3.0"),
        instance("skyblock fiyr", Launcher.MODRINTH),
    )

    @Test
    fun `main screen with instances`() {
        val state = InstancesState.Loaded(groupByLauncher(sample), listOf(ScanProblem(Path("/x"), "bad")))
        render("main") { MainScreen(state, sample[1], {}, {}) }
    }

    @Test
    fun `sidebar states`() {
        render("loading") { MainScreen(InstancesState.Loading, null, {}, {}) }
        render("empty") { MainScreen(InstancesState.Loaded(emptyList(), emptyList()), null, {}, {}) }
        render("failed") { MainScreen(InstancesState.Failed("Access denied"), null, {}, {}) }
    }
}
