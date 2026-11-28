package dev.kovrax.modupdater.core.identify

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserChoicesTest {
    @TempDir
    lateinit var dir: Path

    private val file: Path get() = dir.resolve("user-choices.json")

    @Test
    fun `links and kept mods survive a restart`() {
        val a = UserChoices(file)
        a.link("odin", ModSources(github = "fork/odin"))
        a.keep("sbo", "1.4.0", "26.2")
        assertTrue(file.exists())

        val b = UserChoices(file)
        assertEquals(ModSources(github = "fork/odin"), b.find("odin"))
        assertTrue(b.isLinked("odin"))
        assertTrue(b.isKept("sbo", "1.4.0", "26.2"))
        assertFalse(b.isKept("sbo", "1.5.0", "26.2"), "another installed version isn't kept")
        assertFalse(b.isKept("sbo", "1.4.0", "26.3"), "keep is per MC version")
        assertNull(b.loadProblem)

        b.unlink("odin")
        b.unkeep("sbo", "26.2")
        val c = UserChoices(file)
        assertNull(c.find("odin"))
        assertFalse(c.isKept("sbo", "1.4.0", "26.2"))
    }

    @Test
    fun `keeping a newer jar replaces the old choice for that MC version`() {
        val c = UserChoices(null)
        c.keep("sbo", "1.4.0", "26.2")
        c.keep("sbo", "1.4.1", "26.2")
        c.keep("sbo", "1.4.0", "26.1")
        assertFalse(c.isKept("sbo", "1.4.0", "26.2"))
        assertTrue(c.isKept("sbo", "1.4.1", "26.2"))
        assertTrue(c.isKept("sbo", "1.4.0", "26.1"))
    }

    @Test
    fun `a broken or newer file is reported, not fatal, and replaced on the next change`() {
        file.writeText("{ not json")
        val broken = UserChoices(file)
        assertNotNull(broken.loadProblem)
        broken.link("x", ModSources(modrinth = "x"))
        assertEquals(ModSources(modrinth = "x"), UserChoices(file).find("x"))

        file.writeText("""{"schema": 99, "links": {"y": {"modrinth": "y"}}}""")
        val newer = UserChoices(file)
        assertNotNull(newer.loadProblem)
        assertNull(newer.find("y"))
    }

    @Test
    fun `source links - Modrinth and GitHub, with or without scheme`() {
        fun ok(text: String) = (SourceLink.parse(text) as SourceLinkParse.Ok).sources
        assertEquals(ModSources(modrinth = "odin"), ok("https://modrinth.com/mod/odin"))
        assertEquals(ModSources(modrinth = "odin"), ok("modrinth.com/mod/odin/versions?g=26.2"))
        assertEquals(ModSources(modrinth = "AANobbMI"), ok("https://www.modrinth.com/project/AANobbMI"))
        assertEquals(ModSources(github = "odtheking/Odin"), ok("https://github.com/odtheking/Odin"))
        assertEquals(ModSources(github = "odtheking/Odin"), ok(" github.com/odtheking/Odin.git "))
        assertEquals(ModSources(github = "a/b"), ok("https://github.com/a/b/releases/tag/v1"))

        fun bad(text: String) = (SourceLink.parse(text) as SourceLinkParse.Invalid).reason
        assertEquals(SourceLink.HINT, bad(""))
        assertEquals(SourceLink.HINT, bad("https://curseforge.com/minecraft/mc-mods/odin"))
        assertEquals(SourceLink.HINT, bad("https://github.com/odtheking"))
        assertEquals(SourceLink.HINT, bad("ftp://github.com/a/b"))
        assertEquals(SourceLink.HINT, bad("not a link at all"))
        assertEquals("That Modrinth link is a resourcepack, not a mod", bad("https://modrinth.com/resourcepack/faithful"))
    }
}
