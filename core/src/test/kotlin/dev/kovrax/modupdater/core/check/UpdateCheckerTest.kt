package dev.kovrax.modupdater.core.check

import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.identify.IdentifiedBy
import dev.kovrax.modupdater.core.identify.IdentifiedMod
import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.identify.ModSources
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.Launcher
import dev.kovrax.modupdater.core.instance.ModLoader
import dev.kovrax.modupdater.core.mod.FabricModMetadata
import dev.kovrax.modupdater.core.mod.FileHashes
import dev.kovrax.modupdater.core.mod.ModFile
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.ModVersion
import dev.kovrax.modupdater.core.source.ModrinthSource
import dev.kovrax.modupdater.core.source.ReleaseType
import dev.kovrax.modupdater.core.source.SourceError
import dev.kovrax.modupdater.core.source.SourceKind
import dev.kovrax.modupdater.core.source.SourceResult
import dev.kovrax.modupdater.core.source.UpdateQuery
import dev.kovrax.modupdater.core.source.UpdateSource
import dev.kovrax.modupdater.core.source.VersionFile
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UpdateCheckerTest {
    private val instance = Instance(
        Launcher.entries.first(), "Test", Path.of("game"), Path.of("game", "mods"), "26.2", ModLoader.FABRIC, "0.20.1",
    )

    private fun meta(id: String, version: String, minecraft: String? = null) = FabricModMetadata(
        id, version, null, null, emptyList(), null, null, null,
        minecraft?.let { mapOf("minecraft" to listOf(it)) } ?: emptyMap(), emptyMap(),
    )

    private fun mod(id: String, version: String = "1.0.0", sha1: String = "sha1-$id", sha256: String? = null, minecraft: String? = null) = ModFile(
        path = Path.of("mods", "$id-$version.jar"),
        metadata = meta(id, version, minecraft),
        hashes = FileHashes(sha1, "sha512-$id", sha256),
        sizeBytes = 1,
    )

    private fun version(
        source: SourceKind, project: String, number: String, id: String = "v-$project-$number",
        fileName: String = "$project-$number.jar", sha1: String? = null, sha256: String? = null,
        gameVersions: List<String> = listOf("26.2"),
    ) = ModVersion(
        source, project, id, number, number, ReleaseType.RELEASE, Instant.parse("2026-11-01T00:00:00Z"),
        gameVersions, listOf("fabric"), null,
        listOf(VersionFile("https://x/$fileName", fileName, 1, true, sha1, null, sha256)), emptyList(),
    )

    private fun identified(mod: ModFile, sources: ModSources, hashHit: ModVersion? = null) =
        IdentifiedMod(mod, Identification.Identified(sources, IdentifiedBy.KNOWN_LIST, hashHit))

    /** GitHub stand-in: answers from [answers] by repo, records each call. */
    private class FakeSource(val answers: Map<String, SourceResult<ModVersion?>>) : UpdateSource {
        override val kind = SourceKind.GITHUB
        val asked = mutableListOf<String>()
        val channels = mutableMapOf<String, Channel>()
        override suspend fun latest(projectId: String, query: UpdateQuery): SourceResult<ModVersion?> {
            asked += projectId
            channels[projectId] = query.channel
            return answers[projectId] ?: SourceResult.Ok(null)
        }
    }

    private val requests = mutableListOf<String>()

    /**
     * Modrinth whose batch endpoint answers [batch] (raw JSON map) and project list answers [lists], both for
     * this MC version. Calls without a game version (newest on any MC) answer [newest] / [newestLists].
     */
    private fun modrinth(
        batch: String = "{}", lists: Map<String, String> = emptyMap(), batchStatus: HttpStatusCode = HttpStatusCode.OK,
        newest: String = "{}", newestLists: Map<String, String> = emptyMap(),
    ) = ModrinthSource(
        CoreHttp.create(MockEngine { request ->
            val path = request.url.encodedPath
            val isBatch = path.endsWith("/version_files/update")
            val anyMc = if (isBatch) "game_versions" !in request.body.toByteArray().decodeToString()
            else request.url.parameters["game_versions"] == null
            requests += path + if (anyMc) " (any MC)" else ""
            val json = when {
                isBatch && anyMc -> newest
                isBatch -> if (batchStatus == HttpStatusCode.OK) batch else "{}"
                else -> (if (anyMc) newestLists else lists).entries.firstOrNull { path.contains("/project/${it.key}/") }?.value ?: "[]"
            }
            val status = if (isBatch && !anyMc) batchStatus else HttpStatusCode.OK
            respond(json, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }),
        baseUrl = "https://api.test/v2",
    )

    private fun mrVersion(
        project: String, number: String, sha1: String,
        mc: String = "26.2", published: String = "2026-11-01T00:00:00Z",
    ) = """
        {"id": "mr-$project-$number", "project_id": "$project", "version_number": "$number", "version_type": "release",
         "date_published": "$published", "game_versions": ["$mc"], "loaders": ["fabric"],
         "files": [{"hashes": {"sha1": "$sha1"}, "url": "https://cdn/$project.jar", "filename": "$project-$number.jar", "primary": true, "size": 1}]}
    """

    private fun CheckReport.of(id: String) = mods.single { it.mod.metadata.id == id }

    @Test
    fun `Modrinth first - GitHub only asked when Modrinth has nothing newer`() = runTest {
        val github = FakeSource(
            mapOf(
                "a/both" to SourceResult.Ok(version(SourceKind.GITHUB, "a/both", "3.0.0")),
                "a/mrolder" to SourceResult.Ok(version(SourceKind.GITHUB, "a/mrolder", "2.1.0")),
                "a/mrnone" to SourceResult.Ok(version(SourceKind.GITHUB, "a/mrnone", "2.0.0")),
            ),
        )
        val mr = modrinth(
            batch = """{ "sha1-mrolder": ${mrVersion("P2", "1.5.0", "x")} }""",
            lists = mapOf("P1" to "[${mrVersion("P1", "2.0.0", "y")}]"),
        )
        val hit = { p: String -> version(SourceKind.MODRINTH, p, "1.0.0") }
        val mods = listOf(
            identified(mod("both"), ModSources(github = "a/both", modrinth = "P1")),
            identified(mod("mrolder", "2.0.0"), ModSources(github = "a/mrolder", modrinth = "P2"), hashHit = hit("P2")),
            identified(mod("mrnone"), ModSources(github = "a/mrnone", modrinth = "P3")),
        )

        val report = UpdateChecker(github, mr).check(instance, mods, Channel.STABLE)

        assertEquals(SourceKind.MODRINTH, report.of("both").latest?.source, "Modrinth wins even when GitHub is newer")
        assertEquals("2.0.0", report.of("both").latest?.versionNumber)
        assertEquals(SourceKind.GITHUB, report.of("mrolder").latest?.source, "Modrinth's fit is older than installed")
        assertEquals("2.1.0", report.of("mrolder").latest?.versionNumber)
        assertEquals(SourceKind.GITHUB, report.of("mrnone").latest?.source, "no Modrinth fit → GitHub")
        assertEquals(listOf("a/mrolder", "a/mrnone"), github.asked)
    }

    @Test
    fun `Modrinth batch by hash, Modrinth by project, GitHub-only mods`() = runTest {
        val github = FakeSource(
            mapOf(
                "a/gh-new" to SourceResult.Ok(version(SourceKind.GITHUB, "a/gh-new", "2.0.0")),
                "a/gh-same" to SourceResult.Ok(version(SourceKind.GITHUB, "a/gh-same", "1.0.0", sha256 = "abc")),
            ),
        )
        val mr = modrinth(
            batch = """{ "sha1-hashed": ${mrVersion("P1", "1.0.0", "sha1-hashed")}, "sha1-hashednew": ${mrVersion("P2", "3.0.0", "other")} }""",
            lists = mapOf("P3" to "[${mrVersion("P3", "1.1.0", "zzz")}]"),
        )
        val mods = listOf(
            identified(mod("ghnew"), ModSources(github = "a/gh-new")),
            identified(mod("ghsame", version = "v-other", sha256 = "abc"), ModSources(github = "a/gh-same")),
            identified(mod("hashed"), ModSources(modrinth = "P1"), hashHit = version(SourceKind.MODRINTH, "P1", "1.0.0")),
            identified(mod("hashednew"), ModSources(modrinth = "P2"), hashHit = version(SourceKind.MODRINTH, "P2", "1.0.0")),
            identified(mod("byproject"), ModSources(github = "a/no-releases", modrinth = "P3")),
            IdentifiedMod(mod("mystery"), Identification.Unknown),
        )

        val report = UpdateChecker(github, mr).check(instance, mods, Channel.STABLE)

        assertEquals(CheckStatus.UPDATE_AVAILABLE, report.of("ghnew").status)
        assertEquals("2.0.0", report.of("ghnew").latest?.versionNumber)
        assertEquals(CheckStatus.UP_TO_DATE, report.of("ghsame").status, "sha256 match")
        assertEquals(CheckStatus.UP_TO_DATE, report.of("hashed").status)
        assertEquals(CheckStatus.UPDATE_AVAILABLE, report.of("hashednew").status)
        assertEquals("1.1.0", report.of("byproject").latest?.versionNumber, "Modrinth by project")
        assertEquals(CheckStatus.UNKNOWN, report.of("mystery").status)
        assertEquals(1, requests.count { it.endsWith("/version_files/update") }, "one batched call for this MC")
        assertEquals(1, requests.count { it.endsWith("/version_files/update (any MC)") }, "one batch for newest-MC notes")
        assertEquals(1, requests.count { "/project/" in it })
        assertEquals(listOf("a/gh-new", "a/gh-same"), github.asked, "byproject: Modrinth answered, GitHub not asked")
    }

    @Test
    fun `a failing source falls through, all failing is FAILED, no fit is NO_COMPATIBLE_VERSION`() = runTest {
        val github = FakeSource(
            mapOf(
                "a/up" to SourceResult.Ok(version(SourceKind.GITHUB, "a/up", "2.0.0")),
                "a/alsodown" to SourceResult.Err(SourceError.Network("offline")),
            ),
        )
        val mr = modrinth(batchStatus = HttpStatusCode.InternalServerError)
        val mods = listOf(
            identified(mod("fallsback"), ModSources(github = "a/up", modrinth = "P1"), hashHit = version(SourceKind.MODRINTH, "P1", "1.0.0")),
            identified(mod("failed"), ModSources(github = "a/alsodown")),
            identified(mod("batchdown"), ModSources(modrinth = "P9"), hashHit = version(SourceKind.MODRINTH, "P9", "1.0.0")),
            identified(mod("nofit"), ModSources(modrinth = "P2")),
        )

        val report = UpdateChecker(github, mr).check(instance, mods, Channel.STABLE)

        val fallsBack = report.of("fallsback")
        assertEquals(CheckStatus.UPDATE_AVAILABLE, fallsBack.status)
        assertEquals(SourceKind.GITHUB, fallsBack.latest?.source, "Modrinth batch down → GitHub")
        assertTrue(fallsBack.errors.single() is SourceError.Http)
        assertEquals(CheckStatus.FAILED, report.of("failed").status)
        assertEquals(CheckStatus.FAILED, report.of("batchdown").status)
        assertTrue(report.of("batchdown").errors.single() is SourceError.Http)
        assertEquals(CheckStatus.NO_COMPATIBLE_VERSION, report.of("nofit").status)
    }

    @Test
    fun `newest MC note - moved on, not caught up, or released together`() = runTest {
        val hit = { p: String -> version(SourceKind.MODRINTH, p, "1.0.0") }
        val mr = modrinth(
            // This-MC batch: "stale" and "together" have a 26.2 build; "odin" has none.
            batch = """{
                "sha1-stale": ${mrVersion("S", "1.0.0", "sha1-stale", published = "2026-09-01T00:00:00Z")},
                "sha1-together": ${mrVersion("T", "1.0.0", "sha1-together", published = "2026-11-01T00:00:00Z")},
                "sha1-backport": ${mrVersion("B", "1.0.0", "sha1-backport", published = "2026-09-01T00:00:00Z")}
            }""",
            newest = """{
                "sha1-odin": ${mrVersion("ODIN", "0.4.1", "o", mc = "26.3")},
                "sha1-stale": ${mrVersion("S", "2.0.0", "s", mc = "26.3", published = "2026-11-01T00:00:00Z")},
                "sha1-together": ${mrVersion("T", "1.0.1", "t", mc = "26.3", published = "2026-11-02T00:00:00Z")},
                "sha1-backport": ${mrVersion("B", "0.9.9", "b", mc = "1.21.1", published = "2026-11-01T00:00:00Z")}
            }""",
            newestLists = mapOf("FIRM" to "[${mrVersion("FIRM", "41.2.0", "f", mc = "26.1.2")}]"),
        )
        val mods = listOf(
            identified(mod("odin", "0.3.6"), ModSources(modrinth = "ODIN"), hashHit = hit("ODIN")),
            identified(mod("stale"), ModSources(modrinth = "S"), hashHit = hit("S")),
            identified(mod("together"), ModSources(modrinth = "T"), hashHit = hit("T")),
            identified(mod("backport"), ModSources(modrinth = "B"), hashHit = hit("B")),
            identified(mod("firmament", "41.2.0"), ModSources(modrinth = "FIRM")),
        )

        val report = UpdateChecker(FakeSource(emptyMap()), mr).check(instance, mods, Channel.STABLE)

        assertEquals(CheckStatus.NO_COMPATIBLE_VERSION, report.of("odin").status)
        assertEquals("26.3", report.of("odin").newestMinecraft, "moved on to 26.3")
        assertEquals(CheckStatus.UP_TO_DATE, report.of("stale").status)
        assertEquals("26.3", report.of("stale").newestMinecraft, "26.3 builds kept coming for 2 months")
        assertEquals(null, report.of("together").newestMinecraft, "26.2 and 26.3 builds released a day apart")
        assertEquals(null, report.of("backport").newestMinecraft, "newest build is a backport for an older MC")
        assertEquals("26.1.2", report.of("firmament").newestMinecraft, "not caught up yet, from the project list")
        assertEquals(1, requests.count { it.endsWith("(any MC)") && "version_files" in it })
    }

    @Test
    fun `highest MC version skips snapshots`() {
        assertEquals("1.21.11", UpdateChecker.highestMinecraft(listOf("1.21.2", "1.21.11", "25w14a")))
        assertEquals("26w14a", UpdateChecker.highestMinecraft(listOf("26w14a")))
        assertEquals(null, UpdateChecker.highestMinecraft(emptyList()))
    }

    @Test
    fun `instance without MC version is skipped`() = runTest {
        val report = UpdateChecker(null, null).check(instance.copy(minecraftVersion = null), emptyList(), Channel.BETA)
        assertEquals("Minecraft version unknown", report.skippedReason)
    }

    @Test
    fun `same version by file name or version string, leading v ignored`() {
        val m = mod("x", version = "6.11.0+26.2")
        assertTrue(UpdateChecker.isSameVersion(m, null, version(SourceKind.GITHUB, "a/x", "v6.11.0+26.2", sha256 = "different")))
        assertTrue(UpdateChecker.isSameVersion(m, null, version(SourceKind.GITHUB, "a/x", "9", fileName = "x-6.11.0+26.2.jar")))
        assertEquals(false, UpdateChecker.isSameVersion(m, null, version(SourceKind.GITHUB, "a/x", "6.12.0+26.2")))
    }

    @Test
    fun `older GitHub pick is never an update - falls through to Modrinth, else up to date`() = runTest {
        val github = FakeSource(
            mapOf(
                "a/fps" to SourceResult.Ok(version(SourceKind.GITHUB, "a/fps", "3.11.5")),
                "a/sb" to SourceResult.Ok(version(SourceKind.GITHUB, "a/sb", "6.5.3+26.1.2")),
            ),
        )
        val mr = modrinth(batch = """{ "sha1-fps": ${mrVersion("FPS", "3.11.8", "new")} }""")
        val mods = listOf(
            identified(mod("fps", "3.11.7"), ModSources(github = "a/fps", modrinth = "FPS"), hashHit = version(SourceKind.MODRINTH, "FPS", "3.11.7")),
            identified(mod("sb", "6.6.0+26.1.2"), ModSources(github = "a/sb")),
        )

        val report = UpdateChecker(github, mr).check(instance, mods, Channel.STABLE)

        assertEquals(CheckStatus.UPDATE_AVAILABLE, report.of("fps").status)
        assertEquals("3.11.8", report.of("fps").latest?.versionNumber)
        assertEquals(CheckStatus.UP_TO_DATE, report.of("sb").status)
    }

    @Test
    fun `version comparison ignores mc tags and build metadata`() {
        assertEquals(-1, UpdateChecker.compareVersions("3.11.5", "3.11.7"))
        assertEquals(1, UpdateChecker.compareVersions("mc26.1.2-0.24.7", "0.24.6+mc26.1.2"))
        assertEquals(1, UpdateChecker.compareVersions("Fabric-MC26.1-v1.2.0", "Fabric-MC26.1-v1.1.0"))
        assertEquals(0, UpdateChecker.compareVersions("1.15.3", "1.15.3+26.1"))
        assertEquals(1, UpdateChecker.compareVersions("0.1.32", "0.1.2"))
        assertEquals(1, UpdateChecker.compareVersions("2.0", "1.9.9"))
        assertEquals(null, UpdateChecker.compareVersions("beta", "1.0"))
    }

    @Test
    fun `GitHub jar with no MC version only used when Modrinth has nothing`() = runTest {
        val noMc = { p: String -> SourceResult.Ok(version(SourceKind.GITHUB, p, "0.4.1", gameVersions = emptyList())) }
        val github = FakeSource(mapOf("a/odin" to noMc("a/odin"), "a/ghonly" to noMc("a/ghonly"), "a/nofit" to noMc("a/nofit")))
        val mr = modrinth(lists = mapOf("ODIN" to "[${mrVersion("ODIN", "0.3.4", "x")}]"))
        val mods = listOf(
            identified(mod("odin", "0.2.3"), ModSources(github = "a/odin", modrinth = "ODIN")),
            identified(mod("ghonly", "0.2.3"), ModSources(github = "a/ghonly")),
            identified(mod("nofit", "0.2.3"), ModSources(github = "a/nofit", modrinth = "NONE")),
        )

        val report = UpdateChecker(github, mr).check(instance, mods, Channel.STABLE)

        assertEquals("0.3.4", report.of("odin").latest?.versionNumber)
        assertEquals(SourceKind.MODRINTH, report.of("odin").latest?.source)
        assertEquals("0.4.1", report.of("ghonly").latest?.versionNumber, "no other source: GitHub pick kept")
        assertEquals("0.4.1", report.of("nofit").latest?.versionNumber, "Modrinth had nothing: GitHub pick kept")
    }

    /** Probe answering from a map of file URL → metadata; records what it was asked. */
    private class FakeProbe(val answers: Map<String, FabricModMetadata?>) : JarProbe {
        val asked = mutableListOf<String>()
        override suspend fun metadata(file: VersionFile): FabricModMetadata? = answers[file.url].also { asked += file.url }
    }

    @Test
    fun `GitHub jar with no MC version is probed and only offered when its metadata fits`() = runTest {
        val noMc = { p: String, n: String -> SourceResult.Ok(version(SourceKind.GITHUB, p, n, gameVersions = emptyList())) }
        val github = FakeSource(
            mapOf(
                "a/odin" to noMc("a/odin", "0.4.1"),
                "a/fits" to noMc("a/fits", "2.0.0"),
                "a/norange" to noMc("a/norange", "2.0.0"),
                "a/unreadable" to noMc("a/unreadable", "2.0.0"),
                "a/same" to noMc("a/same", "1.0.0"),
                "a/other" to noMc("a/other", "2.0.0"),
            ),
        )
        val probe = FakeProbe(
            mapOf(
                "https://x/a/odin-0.4.1.jar" to meta("odin", "0.4.1", ">=26.3- <26.4-"),
                "https://x/a/fits-2.0.0.jar" to meta("fits", "2.0.0", "~26.2"),
                "https://x/a/norange-2.0.0.jar" to meta("norange", "2.0.0"),
                "https://x/a/unreadable-2.0.0.jar" to null,
                "https://x/a/other-2.0.0.jar" to meta("someone-else", "2.0.0"),
            ),
        )
        val mods = listOf(
            identified(mod("odin", "0.3.4"), ModSources(github = "a/odin", modrinth = "NONE")),
            identified(mod("fits"), ModSources(github = "a/fits")),
            identified(mod("norange"), ModSources(github = "a/norange")),
            identified(mod("unreadable"), ModSources(github = "a/unreadable")),
            identified(mod("same"), ModSources(github = "a/same")),
            identified(mod("other"), ModSources(github = "a/other")),
        )

        val report = UpdateChecker(github, modrinth(), probe).check(instance, mods, Channel.STABLE)

        assertEquals(CheckStatus.NO_COMPATIBLE_VERSION, report.of("odin").status, "26.3-only jar not offered on 26.2")
        assertEquals(null, report.of("odin").latest)
        assertEquals(CheckStatus.UPDATE_AVAILABLE, report.of("fits").status)
        assertEquals(CheckStatus.UPDATE_AVAILABLE, report.of("norange").status, "no minecraft dependency = any version")
        assertEquals(CheckStatus.NO_COMPATIBLE_VERSION, report.of("unreadable").status)
        assertEquals(CheckStatus.NO_COMPATIBLE_VERSION, report.of("other").status, "different mod id inside")
        assertEquals(CheckStatus.UP_TO_DATE, report.of("same").status)
        assertTrue(probe.asked.none { "same" in it }, "no download when the pick is the installed version")
    }

    @Test
    fun `installed jar built for another MC version is INCOMPATIBLE, and any fitting version is offered`() = runTest {
        val odin = ">=26.3- <26.4-"
        val github = FakeSource(
            mapOf(
                // GitHub's pick is the broken jar itself (no MC in name) — must not count as "up to date".
                "a/odin" to SourceResult.Ok(version(SourceKind.GITHUB, "a/odin", "0.4.1", gameVersions = emptyList())),
                "a/stuck" to SourceResult.Ok(version(SourceKind.GITHUB, "a/stuck", "0.4.1", gameVersions = emptyList())),
            ),
        )
        val probe = FakeProbe(
            mapOf(
                "https://x/a/odin-0.4.1.jar" to meta("odin", "0.4.1", odin),
                "https://x/a/stuck-0.4.1.jar" to meta("stuck", "0.4.1", odin),
            ),
        )
        val mr = modrinth(batch = """{ "sha1-odin": ${mrVersion("ODIN", "0.3.4", "older")} }""")
        val hit = version(SourceKind.MODRINTH, "ODIN", "0.4.1")
        val mods = listOf(
            identified(mod("odin", "0.4.1", minecraft = odin), ModSources(github = "a/odin", modrinth = "ODIN"), hashHit = hit),
            identified(mod("stuck", "0.4.1", minecraft = odin), ModSources(github = "a/stuck", modrinth = "NONE")),
            IdentifiedMod(mod("mystery", minecraft = "1.21.x"), Identification.Unknown),
            identified(mod("fine", minecraft = "~26.2"), ModSources(github = "a/none")),
        )

        val report = UpdateChecker(github, mr, probe).check(instance, mods, Channel.STABLE)

        val fixed = report.of("odin")
        assertEquals(CheckStatus.INCOMPATIBLE, fixed.status)
        assertEquals("0.3.4", fixed.latest?.versionNumber, "older version offered: no-downgrade rule is off")
        assertEquals("26.3", fixed.needsMinecraft)
        assertEquals(CheckStatus.INCOMPATIBLE, report.of("stuck").status)
        assertEquals(null, report.of("stuck").latest, "no fitting version anywhere")
        assertEquals(CheckStatus.INCOMPATIBLE, report.of("mystery").status)
        assertEquals("1.21", report.of("mystery").needsMinecraft)
        assertEquals(CheckStatus.NO_COMPATIBLE_VERSION, report.of("fine").status)
        assertEquals(null, report.of("fine").needsMinecraft)

        val plan = dev.kovrax.modupdater.core.update.planUpdates(report.mods)
        assertEquals(listOf("odin"), plan.map { it.check.mod.metadata.id }, "fix for an incompatible jar is planned")
    }

    @Test
    fun `per-mod channel overrides - each mod asked on its own channel, one hash batch per channel`() = runTest {
        val github = FakeSource(emptyMap())
        val bodies = mutableListOf<String>()
        val mr = ModrinthSource(
            CoreHttp.create(MockEngine { request ->
                val body = request.body.toByteArray().decodeToString()
                // Only this-MC batches; the any-MC batch for newest-MC notes is checked elsewhere.
                if (request.url.encodedPath.endsWith("/version_files/update") && "game_versions" in body) bodies += body
                respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }),
            baseUrl = "https://api.test/v2",
        )
        val hit = version(SourceKind.MODRINTH, "P", "1.0.0")
        val mods = listOf(
            identified(mod("stable"), ModSources(github = "a/stable", modrinth = "P1"), hashHit = hit),
            identified(mod("beta"), ModSources(github = "a/beta", modrinth = "P2"), hashHit = hit),
            identified(mod("beta2"), ModSources(modrinth = "P3"), hashHit = hit),
            IdentifiedMod(mod("mystery"), Identification.Unknown),
        )
        val choice = ChannelChoice(Channel.BETA, mapOf("stable" to Channel.STABLE))

        val report = UpdateChecker(github, mr).check(instance, mods, choice)

        assertEquals(Channel.BETA, report.channel)
        assertEquals(Channel.STABLE, report.of("stable").channel)
        assertEquals(Channel.BETA, report.of("beta").channel)
        assertEquals(Channel.BETA, report.of("mystery").channel)
        assertEquals(mapOf("a/stable" to Channel.STABLE, "a/beta" to Channel.BETA), github.channels.toMap())
        assertEquals(2, bodies.size, "one batch per channel")
        val stableBody = bodies.single { "sha1-stable" in it }
        val betaBody = bodies.single { "sha1-beta" in it }
        assertTrue("sha1-beta2" in betaBody && "\"beta\"" in betaBody)
        assertTrue("\"beta\"" !in stableBody.substringAfter("version_types"))
    }

    @Test
    fun `channel choice overrides stay when the default changes and can be cleared`() {
        val c = ChannelChoice().withOverride("a", Channel.STABLE).copy(default = Channel.BETA)
        assertEquals(Channel.STABLE, c.forMod("a"))
        assertEquals(Channel.BETA, c.forMod("b"))
        assertEquals(Channel.BETA, c.withOverride("a", null).forMod("a"))
    }
}
