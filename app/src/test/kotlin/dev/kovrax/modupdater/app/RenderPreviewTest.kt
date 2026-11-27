package dev.kovrax.modupdater.app

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Renders the screen offscreen to `app/build/preview/` so the look can be checked without opening a window. */
class RenderPreviewTest {
    @Test
    fun `placeholder screen renders`() {
        val scene = ImageComposeScene(width = 1100, height = 720, density = Density(1f)) {
            AppTheme { PlaceholderScreen() }
        }
        val image = try { scene.render() } finally { scene.close() }
        val png = image.encodeToData(EncodedImageFormat.PNG)!!.bytes
        val out = File("build/preview/placeholder.png").apply { parentFile.mkdirs(); writeBytes(png) }
        assertTrue(out.length() > 0)
    }
}
