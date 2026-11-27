package dev.kovrax.modupdater.core.source

import dev.kovrax.modupdater.core.instance.ModLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AssetPickerTest {
    private val fabric = AssetPicker.acceptedLoaders(ModLoader.FABRIC)!!

    private fun pick(vararg names: String, release: String = "v1.0.0", mc: String = "1.21.5", loaders: Set<String> = fabric) =
        AssetPicker.pick(names.toList(), release, mc, loaders)?.let { names[it.index] }

    @Test
    fun `single plain jar is picked`() {
        assertEquals("mod.jar", pick("mod.jar"))
    }

    @Test
    fun `sources, dev, javadoc and non-jars are skipped`() {
        assertEquals(
            "mod-1.0.0.jar",
            pick("mod-1.0.0-sources.jar", "mod-1.0.0-dev.jar", "mod-1.0.0-javadoc.jar", "mod-1.0.0.jar", "mod.zip"),
        )
        assertNull(pick("mod-sources.jar", "checksums.txt"))
    }

    @Test
    fun `exact MC version beats others`() {
        assertEquals(
            "mod-2.0+1.21.5.jar",
            pick("mod-2.0+1.21.4.jar", "mod-2.0+1.21.5.jar", "mod-2.0+1.21.x.jar", "mod-2.0+1.21.jar"),
        )
        assertEquals("mod-2.0+1.21.x.jar", pick("mod-2.0+1.21.4.jar", "mod-2.0+1.21.x.jar", "mod-2.0+1.21.jar"))
        assertEquals("mod-2.0+1.21.jar", pick("mod-2.0+1.21.4.jar", "mod-2.0+1.21.jar"))
    }

    @Test
    fun `only other MC versions means no fit`() {
        assertNull(pick("mod-2.0+1.21.4.jar", "mod-2.0+1.20.6.jar"))
    }

    @Test
    fun `new 26 version scheme is understood`() {
        assertEquals("mod-3.1-mc26.2.jar", pick("mod-3.1-mc26.1.jar", "mod-3.1-mc26.2.jar", mc = "26.2"))
    }

    @Test
    fun `mod version digits aren't read as MC versions`() {
        assertEquals(listOf("1.21.5"), AssetPicker.versionsIn("skyblocker-5.2.1+1.21.5"))
        assertEquals(emptyList(), AssetPicker.versionsIn("mod-2.1.21.5"))
    }

    @Test
    fun `release tag decides when file names carry no MC version`() {
        assertEquals("mod.jar", pick("mod.jar", release = "v2.0.0+1.21.5"))
        assertNull(pick("mod.jar", release = "v2.0.0+1.21.4"))
    }

    @Test
    fun `other loaders are skipped, fabric accepted on quilt`() {
        assertEquals("mod-fabric-1.21.5.jar", pick("mod-forge-1.21.5.jar", "mod-fabric-1.21.5.jar", "mod-neoforge-1.21.5.jar"))
        assertNull(pick("mod-neoforge-1.21.5.jar"))
        val quilt = AssetPicker.acceptedLoaders(ModLoader.QUILT)!!
        assertEquals("mod-fabric-1.21.5.jar", pick("mod-forge-1.21.5.jar", "mod-fabric-1.21.5.jar", loaders = quilt))
    }

    @Test
    fun `fit scores`() {
        assertEquals(3, AssetPicker.fit("1.21.5", "1.21.5"))
        assertEquals(2, AssetPicker.fit("1.21.x", "1.21.5"))
        assertEquals(2, AssetPicker.fit("1.21.x", "1.21"))
        assertEquals(1, AssetPicker.fit("1.21", "1.21.5"))
        assertEquals(-1, AssetPicker.fit("1.21.4", "1.21.5"))
        assertEquals(-1, AssetPicker.fit("1.2", "1.21.5"))
    }
}
