package dev.kovrax.modupdater.core.instance

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VanillaScannerTest {
    @TempDir
    lateinit var tmp: Path

    private val root get() = tmp.resolve(".minecraft")

    private fun profiles(json: String) {
        root.createDirectories()
        root.resolve("launcher_profiles.json").writeText(json)
    }

    private fun fabricVersion(id: String, mc: String, loader: String) {
        val dir = root.resolve("versions").resolve(id).createDirectories()
        dir.resolve("$id.json").writeText(
            """
            { "id": "$id", "inheritsFrom": "$mc", "libraries": [
              { "name": "net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7" },
              { "name": "net.fabricmc:fabric-loader:$loader" }
            ] }
            """,
        )
    }

    @Test
    fun `fabric profile in default folder becomes one instance`() {
        profiles(
            """
            { "profiles": {
              "a": { "type": "latest-release", "lastVersionId": "latest-release", "name": "" },
              "b": { "type": "custom", "lastVersionId": "fabric-loader-0.20.1-26.2", "name": "fabric-loader-26.2" }
            } }
            """,
        )
        fabricVersion("fabric-loader-0.20.1-26.2", "26.2", "0.20.1")

        val result = VanillaScanner(root).scan()

        val i = result.instances.single()
        assertEquals("fabric-loader-26.2", i.name)
        assertEquals("26.2", i.minecraftVersion)
        assertEquals(ModLoader.FABRIC, i.loader)
        assertEquals("0.20.1", i.loaderVersion)
        assertEquals(root.normalize().resolve("mods"), i.modsDir)
        assertTrue(result.problems.isEmpty())
    }

    @Test
    fun `missing version json falls back to parsing the id`() {
        profiles("""{ "profiles": { "x": { "lastVersionId": "fabric-loader-0.19.5-26.4-snapshot-7", "name": "Snap" } } }""")
        val i = VanillaScanner(root).scan().instances.single()
        assertEquals("26.4-snapshot-7", i.minecraftVersion)
        assertEquals("0.19.5", i.loaderVersion)
    }

    @Test
    fun `profiles sharing a folder use the most recently used one`() {
        profiles(
            """
            { "profiles": {
              "old": { "lastVersionId": "fabric-loader-0.18.0-1.21.11", "name": "Old", "lastUsed": "2026-01-01T00:00:00.000Z" },
              "new": { "lastVersionId": "fabric-loader-0.20.1-26.2", "name": "New", "lastUsed": "2026-11-01T00:00:00.000Z" }
            } }
            """,
        )
        val i = VanillaScanner(root).scan().instances.single()
        assertEquals("New", i.name)
        assertEquals("26.2", i.minecraftVersion)
    }

    @Test
    fun `profile with its own game dir is a separate instance`() {
        val custom = tmp.resolve("skyblock")
        profiles(
            """
            { "profiles": {
              "a": { "lastVersionId": "fabric-loader-0.20.1-26.2", "name": "Main" },
              "b": { "lastVersionId": "fabric-loader-0.20.1-26.2", "name": "SB", "gameDir": "${custom.toString().replace("\\", "\\\\")}" }
            } }
            """,
        )
        val names = VanillaScanner(root).scan().instances.associate { it.name to it.gameDir }
        assertEquals(setOf("Main", "SB (skyblock)"), names.keys)
        assertEquals(custom.normalize(), names["SB (skyblock)"])
    }

    @Test
    fun `mods folder without a fabric profile is still listed`() {
        profiles("""{ "profiles": { "a": { "lastVersionId": "latest-release" } } }""")
        root.resolve("mods").createDirectories()
        val i = VanillaScanner(root).scan().instances.single()
        assertEquals(".minecraft", i.name)
        assertEquals(ModLoader.UNKNOWN, i.loader)
        assertEquals(null, i.minecraftVersion)
    }

    @Test
    fun `broken profiles file is a problem, not a crash`() {
        profiles("{ not json")
        root.resolve("mods").createDirectories()
        val result = VanillaScanner(root).scan()
        assertEquals(1, result.instances.size)
        assertEquals(1, result.problems.size)
    }

    @Test
    fun `no minecraft folder means no instances`() {
        assertEquals(ScanResult.EMPTY, VanillaScanner(root).scan())
    }
}
