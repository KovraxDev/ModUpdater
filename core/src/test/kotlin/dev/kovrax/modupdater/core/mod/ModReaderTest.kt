package dev.kovrax.modupdater.core.mod

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.outputStream
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModReaderTest {
    @TempDir
    lateinit var dir: Path

    private fun zipBytes(entries: Map<String, ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (n, c) ->
                zip.putNextEntry(ZipEntry(n))
                zip.write(c)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `reads provides, conflicts and nested jars two levels deep`() {
        val inner = zipBytes(mapOf("fabric.mod.json" to """{"id":"fabric-api-base","version":"0.4.1"}""".toByteArray()))
        val middle = zipBytes(
            mapOf(
                "fabric.mod.json" to """{"id":"fabric-key-binding-api-v1","version":"1.0.5","provides":["keybinds"],"jars":[{"file":"META-INF/jars/base.jar"}]}""".toByteArray(),
                "META-INF/jars/base.jar" to inner,
            ),
        )
        val broken = "not a zip".toByteArray()
        val path = dir.resolve("fabric-api.jar")
        Files.write(
            path,
            zipBytes(
                mapOf(
                    "fabric.mod.json" to """
                        {"id":"fabric-api","version":"0.130.0","provides":["fabric"],
                         "conflicts":{"oldmod":"<2"},
                         "jars":[{"file":"META-INF/jars/keys.jar"},{"file":"META-INF/jars/broken.jar"},{"file":"META-INF/jars/missing.jar"}]}
                    """.toByteArray(),
                    "META-INF/jars/keys.jar" to middle,
                    "META-INF/jars/broken.jar" to broken,
                ),
            ),
        )

        val m = assertIs<ModReadResult.Success>(ModReader.read(path)).mod.metadata
        assertEquals(listOf("fabric"), m.provides)
        assertEquals(mapOf("oldmod" to listOf("<2")), m.conflicts)
        assertEquals(
            listOf(
                NestedMod("fabric-key-binding-api-v1", "1.0.5", listOf("keybinds")),
                NestedMod("fabric-api-base", "0.4.1"),
            ),
            m.nested,
        )
    }

    private fun jar(name: String, entries: Map<String, String>): Path {
        val path = dir.resolve(name)
        ZipOutputStream(path.outputStream()).use { zip ->
            entries.forEach { (entryName, content) ->
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return path
    }

    private fun fabricJar(name: String, json: String) = jar(name, mapOf("fabric.mod.json" to json))

    @Test
    fun `reads full metadata`() {
        val path = fabricJar(
            "skyblocker.jar",
            """
            {
              "schemaVersion": 1,
              "id": "skyblocker",
              "version": "5.2.0+1.21.5",
              "name": "Skyblocker",
              "description": "Hypixel Skyblock mod",
              "authors": ["Alice", { "name": "Bob", "contact": {} }],
              "contact": {
                "homepage": "https://example.com",
                "sources": "https://github.com/SkyblockerMod/Skyblocker",
                "issues": "https://github.com/SkyblockerMod/Skyblocker/issues"
              },
              "depends": { "fabricloader": ">=0.16.0", "minecraft": ["~1.21.5", "1.21.6"] },
              "breaks": { "optifabric": "*" },
              "entrypoints": { "client": ["x.Y"] }
            }
            """,
        )

        val mod = assertIs<ModReadResult.Success>(ModReader.read(path)).mod
        val m = mod.metadata
        assertEquals("skyblocker", m.id)
        assertEquals("5.2.0+1.21.5", m.version)
        assertEquals("Skyblocker", m.displayName)
        assertEquals(listOf("Alice", "Bob"), m.authors)
        assertEquals("https://github.com/SkyblockerMod/Skyblocker", m.sources)
        assertEquals(listOf(">=0.16.0"), m.depends["fabricloader"])
        assertEquals(listOf("~1.21.5", "1.21.6"), m.depends["minecraft"])
        assertEquals(listOf("*"), m.breaks["optifabric"])
        assertEquals(Files.size(path), mod.sizeBytes)
        assertEquals(Hashing.of(path), mod.hashes)
    }

    @Test
    fun `minimal metadata falls back to id for name`() {
        val path = fabricJar("min.jar", """{ "id": "minmod", "version": "1.0" }""")
        val m = assertIs<ModReadResult.Success>(ModReader.read(path)).mod.metadata
        assertEquals("minmod", m.displayName)
        assertNull(m.sources)
        assertTrue(m.depends.isEmpty())
        assertTrue(m.authors.isEmpty())
    }

    @Test
    fun `tolerates comments, trailing commas and BOM`() {
        val path = fabricJar("lenient.jar", "﻿{ // comment\n \"id\": \"x\", \"version\": \"1\", }")
        assertIs<ModReadResult.Success>(ModReader.read(path))
    }

    @Test
    fun `jar without fabric mod json is not a fabric mod`() {
        val path = jar("forge.jar", mapOf("META-INF/mods.toml" to "modLoader=\"javafml\""))
        assertIs<ModReadResult.NotFabricMod>(ModReader.read(path))
    }

    @Test
    fun `corrupt file fails without throwing`() {
        val path = dir.resolve("broken.jar").also { it.writeText("not a zip") }
        val result = assertIs<ModReadResult.Failed>(ModReader.read(path))
        assertEquals(path, result.path)
    }

    @Test
    fun `missing id or invalid json fails`() {
        assertIs<ModReadResult.Failed>(ModReader.read(fabricJar("noid.jar", """{ "version": "1" }""")))
        assertIs<ModReadResult.Failed>(ModReader.read(fabricJar("bad.jar", """{ "id": """)))
        assertIs<ModReadResult.Failed>(ModReader.read(fabricJar("arr.jar", """[]""")))
    }

    @Test
    fun `readFolder reads only jars, sorted, and leaves files untouched`() {
        val b = fabricJar("B.jar", """{ "id": "b", "version": "1" }""")
        fabricJar("a.jar", """{ "id": "a", "version": "1" }""")
        dir.resolve("c.jar.disabled").writeText("x")
        dir.resolve("notes.txt").writeText("x")
        Files.createDirectory(dir.resolve("sub.jar"))
        val before = Files.readAllBytes(b)

        val ids = ModReader.readFolder(dir).map { assertIs<ModReadResult.Success>(it).mod.metadata.id }

        assertEquals(listOf("a", "b"), ids)
        assertTrue(before.contentEquals(Files.readAllBytes(b)))
    }

    @Test
    fun `readFolder on missing folder is empty`() {
        assertTrue(ModReader.readFolder(dir.resolve("nope")).isEmpty())
    }

    @Test
    fun `icon as a single path`() {
        val path = fabricJar("a.jar", """{"id":"a","version":"1","icon":"assets/a/icon.png"}""")
        val mod = assertIs<ModReadResult.Success>(ModReader.read(path)).mod
        assertEquals("assets/a/icon.png", mod.metadata.icon)
    }

    @Test
    fun `icon map picks smallest size at least 64, else largest`() {
        val json = """{"id":"a","version":"1","icon":{"16":"s.png","128":"l.png","64":"m.png"}}"""
        assertEquals("m.png", assertIs<ModReadResult.Success>(ModReader.read(fabricJar("a.jar", json))).mod.metadata.icon)
        val small = """{"id":"b","version":"1","icon":{"16":"s.png","32":"t.png"}}"""
        assertEquals("t.png", assertIs<ModReadResult.Success>(ModReader.read(fabricJar("b.jar", small))).mod.metadata.icon)
    }

    @Test
    fun `no icon is null`() {
        val mod = assertIs<ModReadResult.Success>(ModReader.read(fabricJar("a.jar", """{"id":"a","version":"1"}"""))).mod
        assertNull(mod.metadata.icon)
    }

    @Test
    fun `readIcon returns bytes, null for missing entry, too big or broken jar`() {
        val path = jar("a.jar", mapOf("fabric.mod.json" to "{}", "assets/a/icon.png" to "PNGDATA"))
        assertEquals("PNGDATA", ModReader.readIcon(path, "assets/a/icon.png")?.decodeToString())
        assertEquals("PNGDATA", ModReader.readIcon(path, "/assets/a/icon.png")?.decodeToString())
        assertNull(ModReader.readIcon(path, "missing.png"))
        assertNull(ModReader.readIcon(path, "assets/a/icon.png", maxBytes = 3))
        val broken = dir.resolve("broken.jar").apply { writeText("not a zip") }
        assertNull(ModReader.readIcon(broken, "icon.png"))
    }
}
