package dev.kovrax.modupdater.core.mod

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VersionRangeTest {
    private fun m(range: String, v: String) = VersionRange.matches(range, v)

    @Test
    fun `Odin's exact range - 26_3 only`() {
        val odin = ">=26.3- <26.4-"
        assertEquals(false, m(odin, "26.2"))
        assertEquals(false, m(odin, "26.1.2"))
        assertEquals(true, m(odin, "26.3"))
        assertEquals(true, m(odin, "26.3.1"))
        assertEquals(true, m(odin, "26.3-rc.1"), "26.3 pre-releases are >= 26.3-")
        assertEquals(false, m(odin, "26.4"))
        assertEquals(false, m(odin, "26.4-pre.1"), "26.4 pre-releases are >= 26.4-")
        assertEquals("26.3", VersionRange.describe(listOf(odin)))
    }

    @Test
    fun `comparison operators`() {
        assertEquals(true, m(">=1.21", "1.21.11"))
        assertEquals(false, m(">1.21.11", "1.21.11"))
        assertEquals(true, m("<=1.21.11", "1.21.11"))
        assertEquals(false, m("<1.21.11", "1.21.11"))
        assertEquals(true, m("<1.21.11", "1.21.2"), "numeric, not string compare")
        assertEquals(true, m("=26.2", "26.2"))
        assertEquals(true, m("26.2", "26.2.0"), "missing components count as 0")
        assertEquals(false, m("26.2", "26.2.1"))
        assertEquals(true, m(">=26.1 <26.3", "26.2"))
        assertEquals(false, m(">=26.1 <26.2", "26.2"))
    }

    @Test
    fun `tilde and caret`() {
        assertEquals(true, m("~26.2", "26.2.5"))
        assertEquals(false, m("~26.2", "26.3"))
        assertEquals(true, m("~1.21.1", "1.21.11"))
        assertEquals(false, m("~1.21.1", "1.21"))
        assertEquals(true, m("^26.1", "26.3"))
        assertEquals(false, m("^26.1", "27.0"))
        assertEquals(false, m("^1.21", "1.20.6"))
    }

    @Test
    fun `wildcards`() {
        assertEquals(true, m("*", "26.2"))
        assertEquals(true, m("", "26.2"))
        assertEquals(true, m("1.21.x", "1.21.11"))
        assertEquals(true, m("1.21.X", "1.21"))
        assertEquals(false, m("1.21.x", "1.22"))
        assertEquals(true, m("26.*", "26.2"))
        assertEquals(false, m("26.x", "27.0"))
        assertEquals(true, m(">=1.21.x", "1.22"))
        assertEquals(false, m("<1.21.x", "1.21.4"))
    }

    @Test
    fun `pre-releases and build metadata`() {
        assertEquals(true, m(">=26.2-", "26.2-pre.1"))
        assertEquals(false, m(">=26.2", "26.2-pre.1"), "a pre-release is below its release")
        assertEquals(true, m(">=26.2-alpha.2", "26.2-alpha.10"), "numeric pre-release parts compare as numbers")
        assertEquals(true, m(">=26.2-alpha", "26.2-beta"))
        assertEquals(true, m("26.2+build.5", "26.2"), "build metadata ignored")
    }

    @Test
    fun `arrays are OR`() {
        assertEquals(true, VersionRange.matches(listOf("26.1.x", "~26.2"), "26.2.1"))
        assertEquals(false, VersionRange.matches(listOf("26.1.x", "26.3"), "26.2"))
        assertEquals(true, VersionRange.matches(emptyList(), "26.2"))
    }

    @Test
    fun `unparseable gives null unless another predicate matched`() {
        assertNull(m(">=26w14a", "26.2"))
        assertNull(m(">=26.1", "26w14a"), "snapshot MC version")
        assertEquals(true, VersionRange.matches(listOf("garbage!", ">=26.1"), "26.2"))
        assertNull(VersionRange.matches(listOf("garbage!", ">=26.3"), "26.2"))
    }

    @Test
    fun `supportsMinecraft reads depends minecraft`() {
        fun meta(depends: Map<String, List<String>>) =
            FabricModMetadata("odin", "0.4.1", "Odin", null, emptyList(), null, null, null, depends, emptyMap())
        val odin = meta(mapOf("minecraft" to listOf(">=26.3- <26.4-"), "fabricloader" to listOf(">=0.18")))
        assertEquals(false, odin.supportsMinecraft("26.2"))
        assertEquals(true, odin.supportsMinecraft("26.3"))
        assertEquals("26.3", odin.minecraftRequirement)
        assertNull(meta(emptyMap()).supportsMinecraft("26.2"), "no minecraft dependency")
        assertNull(meta(emptyMap()).minecraftRequirement)
        assertTrue(meta(mapOf("minecraft" to listOf("1.21.x", "26.x"))).supportsMinecraft("26.2")!!)
        assertEquals("1.21", meta(mapOf("minecraft" to listOf("1.21.x", "26.x"))).minecraftRequirement)
    }
}
