package dev.kovrax.modupdater.core

import kotlin.test.Test
import kotlin.test.assertEquals

class AppInfoTest {
    @Test
    fun `user agent follows the convention`() {
        assertEquals("SkyblockModUpdater/0.1.0 (github.com/KovraxDev/ModUpdater)", AppInfo.userAgent)
    }
}
