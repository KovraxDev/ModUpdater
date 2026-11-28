package dev.kovrax.modupdater.core.identify

import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.mod.FabricModMetadata
import dev.kovrax.modupdater.core.mod.FileHashes
import dev.kovrax.modupdater.core.mod.ModFile
import dev.kovrax.modupdater.core.source.ModrinthSource
import dev.kovrax.modupdater.core.source.SourceError
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModIdentifierTest {
    private fun mod(id: String, sha1: String = "sha-$id", sources: String? = null, homepage: String? = null, issues: String? = null) =
        ModFile(
            path = Path.of("mods", "$id.jar"),
            metadata = FabricModMetadata(
                id = id, version = "1.0.0", name = null, description = null, authors = emptyList(),
                homepage = homepage, sources = sources, issues = issues, depends = emptyMap(), breaks = emptyMap(),
            ),
            hashes = FileHashes(sha1, "x"),
            sizeBytes = 1,
        )

    private val bodies = mutableListOf<String>()

    /** Modrinth that knows the hashes in [known] (hash → project id). */
    private fun modrinth(known: Map<String, String>) = ModrinthSource(
        CoreHttp.create(MockEngine { request ->
            bodies += request.body.toByteArray().decodeToString()
            val json = known.entries.joinToString(",", "{", "}") { (hash, project) ->
                """"$hash": {"id": "ver-$project", "project_id": "$project", "version_number": "1.0.0",
                   "version_type": "release", "date_published": "2026-01-01T00:00:00Z", "files": []}"""
            }
            respond(json, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }),
        baseUrl = "https://api.test/v2",
    )

    private fun IdentifyReport.of(id: String) = mods.single { it.mod.metadata.id == id }.identification

    @Test
    fun `each step in order, with one batched Modrinth call`() = runTest {
        val known = KnownMods.of(listOf(KnownMod("skyblocker", sources = ModSources(github = "SkyblockerMod/Skyblocker"))))
        val links = UserLinks { if (it == "linked") ModSources(github = "me/linked") else null }
        val identifier = ModIdentifier(
            known,
            modrinth(mapOf("sha-skyblocker" to "y6DuFGwJ", "sha-sodium" to "AANobbMI")),
            links,
        )

        val report = identifier.identify(
            listOf(
                mod("skyblocker"),
                mod("sodium", sources = "https://github.com/CaffeineMC/sodium"),
                mod("firmament", sources = "https://github.com/nea89o/Firmament.git"),
                mod("linked"),
                mod("mystery"),
            ),
        )

        val skyblocker = assertIs<Identification.Identified>(report.of("skyblocker"))
        assertEquals(IdentifiedBy.KNOWN_LIST, skyblocker.by)
        assertEquals(ModSources(github = "SkyblockerMod/Skyblocker", modrinth = "y6DuFGwJ"), skyblocker.sources)
        assertEquals("ver-y6DuFGwJ", skyblocker.modrinthVersion?.versionId)

        val sodium = assertIs<Identification.Identified>(report.of("sodium"))
        assertEquals(IdentifiedBy.MODRINTH_HASH, sodium.by)
        assertEquals(ModSources(github = "CaffeineMC/sodium", modrinth = "AANobbMI"), sodium.sources)

        val firmament = assertIs<Identification.Identified>(report.of("firmament"))
        assertEquals(IdentifiedBy.GITHUB_LINK, firmament.by)
        assertEquals(ModSources(github = "nea89o/Firmament"), firmament.sources)
        assertNull(firmament.modrinthVersion)

        assertEquals(Identification.Identified(ModSources(github = "me/linked"), IdentifiedBy.USER_LINK), report.of("linked"))
        assertEquals(Identification.Unknown, report.of("mystery"))
        assertTrue(report.problems.isEmpty())

        assertEquals(1, bodies.size)
        assertTrue(listOf("sha-skyblocker", "sha-sodium", "sha-firmament", "sha-linked", "sha-mystery").all { it in bodies.single() })
    }

    @Test
    fun `a user link wins over the other steps and fills gaps from them`() = runTest {
        val known = KnownMods.of(listOf(KnownMod("odin", sources = ModSources(github = "odtheking/Odin", modrinth = "ODIN"))))
        val links = UserLinks {
            when (it) {
                "odin" -> ModSources(github = "fork/odin-262")
                "sodium" -> ModSources(modrinth = "other-project")
                else -> null
            }
        }
        val identifier = ModIdentifier(known, modrinth(mapOf("sha-odin" to "ODIN", "sha-sodium" to "AANobbMI")), links)

        val report = identifier.identify(listOf(mod("odin"), mod("sodium")))

        val odin = assertIs<Identification.Identified>(report.of("odin"))
        assertEquals(IdentifiedBy.USER_LINK, odin.by)
        assertEquals(ModSources(github = "fork/odin-262", modrinth = "ODIN"), odin.sources)
        assertEquals("ver-ODIN", odin.modrinthVersion?.versionId, "same Modrinth project: hash match kept")

        val sodium = assertIs<Identification.Identified>(report.of("sodium"))
        assertEquals(ModSources(modrinth = "other-project"), sodium.sources)
        assertNull(sodium.modrinthVersion, "different Modrinth project: asked by project, not by hash")
    }

    @Test
    fun `modrinth failure is reported and the other steps still run`() = runTest {
        val down = ModrinthSource(
            CoreHttp.create(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) }),
            baseUrl = "https://api.test/v2",
        )
        val report = ModIdentifier(modrinth = down).identify(
            listOf(mod("a", sources = "https://github.com/o/a"), mod("b")),
        )
        assertEquals(IdentifiedBy.GITHUB_LINK, assertIs<Identification.Identified>(report.of("a")).by)
        assertEquals(Identification.Unknown, report.of("b"))
        assertIs<SourceError.Http>(report.problems.single())
    }

    @Test
    fun `no modrinth and no mods makes no calls`() = runTest {
        val report = ModIdentifier(modrinth = modrinth(emptyMap())).identify(emptyList())
        assertTrue(report.mods.isEmpty())
        assertTrue(bodies.isEmpty())
        assertEquals(Identification.Unknown, ModIdentifier().identify(listOf(mod("x"))).of("x"))
    }

    @Test
    fun `known entry with no sources falls through`() = runTest {
        val known = KnownMods.of(listOf(KnownMod("x", sources = ModSources())))
        val report = ModIdentifier(known).identify(listOf(mod("x", homepage = "https://github.com/o/x")))
        assertEquals(IdentifiedBy.GITHUB_LINK, assertIs<Identification.Identified>(report.of("x")).by)
    }

    @Test
    fun `github link parsing`() {
        assertEquals("o/r", GitHubLinks.repoOf("https://github.com/o/r"))
        assertEquals("o/r", GitHubLinks.repoOf("http://www.github.com/o/r.git"))
        assertEquals("o/r.kt", GitHubLinks.repoOf("https://github.com/o/r.kt/tree/main/src"))
        assertEquals("o/r", GitHubLinks.repoOf("github.com/o/r/issues?q=1"))
        assertEquals("o/r", GitHubLinks.repoOf("  https://GitHub.com/o/r/  "))
        assertNull(GitHubLinks.repoOf("https://github.com/o"))
        assertNull(GitHubLinks.repoOf("https://github.com/sponsors/someone"))
        assertNull(GitHubLinks.repoOf("https://gitlab.com/o/r"))
        assertNull(GitHubLinks.repoOf("https://notgithub.com/o/r"))
        assertNull(GitHubLinks.repoOf(null))
    }

    @Test
    fun `issues link is the last fallback`() = runTest {
        val report = ModIdentifier().identify(
            listOf(mod("x", sources = "https://gitlab.com/o/x", homepage = "https://x.dev", issues = "https://github.com/o/x/issues")),
        )
        assertEquals(ModSources(github = "o/x"), assertIs<Identification.Identified>(report.of("x")).sources)
    }
}
