package dev.kovrax.modupdater.core.identify

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class KnownModsListTest {
    @TempDir
    lateinit var dir: Path

    private fun ok(text: String) = assertIs<KnownModsLoad.Ok>(KnownModsList.parse(text))

    @Test
    fun `parses entries with comments and trailing commas`() {
        val r = ok(
            """
            { // list
              "schema": 1,
              "mods": [
                { "modId": "skyblocker", "name": "Skyblocker", "github": "SkyblockerMod/Skyblocker", "modrinth": "y6DuFGwJ", "curseforge": 12345, },
                { "modId": "odin", "modrinth": "jJJLywXp", "extra": true },
              ],
            }
            """,
        )
        assertEquals(emptyList(), r.problems)
        assertEquals(
            KnownMod("skyblocker", "Skyblocker", ModSources("SkyblockerMod/Skyblocker", "y6DuFGwJ", 12345)),
            r.knownMods.find("skyblocker"),
        )
        assertEquals(ModSources(modrinth = "jJJLywXp"), r.knownMods.find("odin")?.sources)
        assertNull(r.knownMods.find("nope"))
    }

    @Test
    fun `bad entries are skipped with a problem, good ones still load`() {
        val r = ok(
            """
            { "mods": [
                "not an object",
                { "name": "no id", "modrinth": "x" },
                { "modId": "badgh", "github": "https://github.com/a/b" },
                { "modId": "badcf", "modrinth": "x", "curseforge": "abc" },
                { "modId": "empty" },
                { "modId": "good", "modrinth": "g1" },
                { "modId": "good", "modrinth": "g2" },
                { "modId": "cfstring", "curseforge": "42" }
            ] }
            """,
        )
        assertEquals(listOf("good", "cfstring"), r.mods.map { it.modId })
        assertEquals("g1", r.knownMods.find("good")?.sources?.modrinth)
        assertEquals(42L, r.knownMods.find("cfstring")?.sources?.curseforge)
        assertEquals(6, r.problems.size)
        assertTrue(r.problems.any { "duplicate" in it })
    }

    @Test
    fun `whole file fails on broken JSON, missing mods or newer schema`() {
        assertIs<KnownModsLoad.Failed>(KnownModsList.parse("{ nope"))
        assertIs<KnownModsLoad.Failed>(KnownModsList.parse("[]"))
        assertIs<KnownModsLoad.Failed>(KnownModsList.parse("""{ "schema": 1 }"""))
        val newer = assertIs<KnownModsLoad.Failed>(KnownModsList.parse("""{ "schema": 99, "mods": [] }"""))
        assertTrue("99" in newer.reason)
    }

    @Test
    fun `loads from a file, BOM ok, missing file is a failure`() {
        val file = dir.resolve("known-mods.json")
        file.writeText("﻿{ \"mods\": [ { \"modId\": \"a\", \"modrinth\": \"b\" } ] }")
        assertEquals(listOf("a"), assertIs<KnownModsLoad.Ok>(KnownModsList.load(file)).mods.map { it.modId })
        assertIs<KnownModsLoad.Failed>(KnownModsList.load(dir.resolve("missing.json")))
    }

    @Test
    fun `bundled copy matches the repo file and is clean`() {
        val bundled = assertIs<KnownModsLoad.Ok>(KnownModsList.bundled())
        assertEquals(emptyList(), bundled.problems)
        assertTrue(bundled.mods.size >= 10)
        assertEquals("SkyblockerMod/Skyblocker", bundled.knownMods.find("skyblocker")?.sources?.github)

        val repoFile = generateSequence(Path.of("").toAbsolutePath()) { it.parent }
            .map { it.resolve("known-mods.json") }.firstOrNull { Files.exists(it) }
        if (repoFile != null) assertEquals(KnownModsList.load(repoFile), bundled)
    }
}
