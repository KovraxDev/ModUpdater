package dev.kovrax.modupdater.core.conflict

import dev.kovrax.modupdater.core.mod.FabricModMetadata
import dev.kovrax.modupdater.core.mod.NestedMod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ConflictCheckerTest {
    private fun mod(
        id: String,
        version: String = "1.0.0",
        file: String = "$id.jar",
        depends: Map<String, List<String>> = emptyMap(),
        breaks: Map<String, List<String>> = emptyMap(),
        conflicts: Map<String, List<String>> = emptyMap(),
        provides: List<String> = emptyList(),
        nested: List<NestedMod> = emptyList(),
    ) = CheckedMod(
        file,
        FabricModMetadata(
            id = id, version = version, name = id.replaceFirstChar(Char::uppercase), description = null,
            authors = emptyList(), homepage = null, sources = null, issues = null,
            depends = depends, breaks = breaks, provides = provides, conflicts = conflicts, nested = nested,
        ),
    )

    private fun check(vararg mods: CheckedMod, mc: String? = "26.2", loader: String? = "0.20.1") =
        ConflictChecker.check(mods.toList(), mc, loader)

    @Test
    fun `clean folder has no conflicts`() {
        val api = mod("fabric-api", "0.130.0+26.2", provides = listOf("fabric"))
        val sb = mod(
            "skyblocker",
            depends = mapOf(
                "fabric-api" to listOf(">=0.120.0"),
                "minecraft" to listOf("~26.2"),
                "fabricloader" to listOf(">=0.18"),
                "java" to listOf(">=21"),
            ),
        )
        assertEquals(emptyList(), check(api, sb))
    }

    @Test
    fun `two jars with the same id are a duplicate, reported once`() {
        val a = mod("skyhanni", "9.0.0", file = "SkyHanni-9.0.0.jar")
        val b = mod("skyhanni", "9.5.0", file = "SkyHanni-9.5.0.jar")
        val d = assertIs<Conflict.Duplicate>(check(a, b).single())
        assertEquals(listOf("SkyHanni-9.0.0.jar", "SkyHanni-9.5.0.jar"), d.files)
        assertEquals(Severity.BLOCKING, d.severity)
    }

    @Test
    fun `provided id clashing with another jar is a duplicate`() {
        val a = mod("modmenu")
        val b = mod("modmenu-fork", provides = listOf("modmenu"))
        assertIs<Conflict.Duplicate>(check(a, b).single())
    }

    @Test
    fun `nested copy of a top-level mod is not a duplicate`() {
        val lib = mod("cloth-config", "17.0.0")
        val sb = mod("skyblocker", nested = listOf(NestedMod("cloth-config", "16.0.0")))
        assertEquals(emptyList(), check(lib, sb))
    }

    @Test
    fun `wrong minecraft range is reported with the needed version`() {
        val odin = mod("odin", "0.4.1", depends = mapOf("minecraft" to listOf(">=26.3- <26.4-")))
        val c = assertIs<Conflict.WrongMinecraft>(check(odin).single())
        assertEquals("Odin needs Minecraft 26.3, not 26.2", c.message)
    }

    @Test
    fun `missing dependency`() {
        val sb = mod("skyblocker", depends = mapOf("fabric-api" to listOf(">=0.120.0")))
        val c = assertIs<Conflict.MissingDependency>(check(sb).single())
        assertEquals("Skyblocker needs fabric-api >=0.120.0 — not installed", c.message)
    }

    @Test
    fun `dependency met by a nested jar or a provided id`() {
        val api = mod("fabric-api", "0.130.0", nested = listOf(NestedMod("fabric-key-binding-api-v1", "1.0.5")))
        val sb = mod("skyblocker", depends = mapOf("fabric-key-binding-api-v1" to listOf("*"), "fabric" to listOf("*")))
        val provider = mod("legacy", provides = listOf("fabric"))
        assertEquals(emptyList(), check(api, sb, provider))
    }

    @Test
    fun `dependency with the wrong version lists what was found`() {
        val api = mod("fabric-api", "0.110.0")
        val sb = mod("skyblocker", depends = mapOf("fabric-api" to listOf(">=0.120.0")))
        val c = assertIs<Conflict.WrongDependencyVersion>(check(api, sb).single())
        assertEquals(listOf("0.110.0"), c.found)
    }

    @Test
    fun `old fabric loader is a wrong dependency version`() {
        val sb = mod("skyblocker", depends = mapOf("fabricloader" to listOf(">=0.21.0")))
        val c = assertIs<Conflict.WrongDependencyVersion>(check(sb).single())
        assertEquals("fabricloader", c.dependency)
    }

    @Test
    fun `unknown loader and MC versions skip those checks`() {
        val sb = mod("skyblocker", depends = mapOf("fabricloader" to listOf(">=0.99"), "minecraft" to listOf("1.8.9")))
        assertEquals(emptyList(), check(sb, mc = null, loader = null))
    }

    @Test
    fun `unparseable range or version is never reported`() {
        val lib = mod("weird", version = "build-abc")
        val sb = mod("skyblocker", depends = mapOf("weird" to listOf(">=1.0"), "fabric-api" to listOf()), breaks = mapOf("weird" to listOf("*")))
        val api = mod("fabric-api", "0.1.0")
        val conflicts = check(lib, sb, api)
        // `breaks weird *` can't be matched against "build-abc"; empty depends range = any version.
        assertEquals(emptyList(), conflicts)
    }

    @Test
    fun `breaks is blocking, conflicts is a warning, blocking sorted first`() {
        val optifabric = mod("optifabric", "1.14.0")
        val sodium = mod("sodium", "0.7.0", conflicts = mapOf("optifabric" to listOf("*")))
        val sb = mod("skyblocker", breaks = mapOf("optifabric" to listOf("<1.15")))
        val out = check(optifabric, sodium, sb)
        assertEquals(listOf(Severity.BLOCKING, Severity.WARNING), out.map { it.severity })
        val b = assertIs<Conflict.Incompatible>(out[0])
        assertEquals(listOf("skyblocker.jar", "optifabric.jar"), b.files)
        assertEquals("Skyblocker doesn't work with optifabric 1.14.0", b.message)
    }

    @Test
    fun `breaks outside the range or on its own nested jar is fine`() {
        val optifabric = mod("optifabric", "1.16.0")
        val sb = mod("skyblocker", breaks = mapOf("optifabric" to listOf("<1.15"), "inner" to listOf("*")), nested = listOf(NestedMod("inner", "1.0")))
        assertTrue(check(optifabric, sb).isEmpty())
    }

    @Test
    fun `mixinextras is built into the loader, never reported`() {
        val lithium = mod("lithium", depends = mapOf("mixinextras" to listOf(">=0.5.5")), nested = listOf(NestedMod("mixinextras", "0.5.4")))
        val dfps = mod("dynamic_fps", depends = mapOf("mixinextras" to listOf(">=0.3.2")))
        assertEquals(emptyList(), check(lithium, dfps))
    }
}
