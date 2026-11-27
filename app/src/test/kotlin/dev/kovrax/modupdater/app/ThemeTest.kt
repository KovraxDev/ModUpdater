package dev.kovrax.modupdater.app

import androidx.compose.ui.text.font.FontFamily
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ThemeTest {
    @Test
    fun `Inter is bundled and loads`() {
        assertNotEquals(FontFamily.Default, loadInter())
    }

    @Test
    fun `colour scheme uses the design palette`() {
        assertEquals(Palette.Background, colorScheme.background)
        assertEquals(Palette.Accent, colorScheme.primary)
        assertEquals(Palette.Bad, colorScheme.error)
    }
}
