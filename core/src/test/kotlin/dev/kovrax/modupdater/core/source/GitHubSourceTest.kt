package dev.kovrax.modupdater.core.source

import dev.kovrax.modupdater.core.AppInfo
import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.instance.ModLoader
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitHubSourceTest {
    private val requests = mutableListOf<HttpRequestData>()

    /** A clock tests can move forward. */
    private class TestClock(var now: Instant) : Clock() {
        override fun instant() = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
    }

    private val clock = TestClock(Instant.parse("2026-11-27T12:00:00Z"))
    private val query = UpdateQuery("1.21.5", ModLoader.FABRIC, Channel.STABLE)

    private fun source(
        cache: ResponseCache = MemoryResponseCache(),
        token: String? = null,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) = GitHubSource(
        client = CoreHttp.create(MockEngine { request -> requests += request; handler(request) }),
        cache = cache,
        token = token,
        clock = clock,
        baseUrl = "https://gh.test",
    )

    private fun MockRequestHandleScope.json(text: String, vararg extra: Pair<String, String>) =
        respond(
            text,
            HttpStatusCode.OK,
            headersOf(*(listOf(HttpHeaders.ContentType to "application/json") + extra).map { it.first to listOf(it.second) }.toTypedArray()),
        )

    private fun release(
        id: Long,
        tag: String,
        published: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        assets: List<String> = listOf("mod-$tag+1.21.5.jar"),
    ) = """
        {"id": $id, "tag_name": "$tag", "name": "Release $tag", "body": "Changes in $tag",
         "draft": $draft, "prerelease": $prerelease, "created_at": "$published", "published_at": "$published",
         "assets": [${assets.joinToString(",") { asset(it) }}]}
    """.trimIndent()

    private fun asset(name: String) = """
        {"name": "$name", "browser_download_url": "https://dl.test/$name", "size": 2048,
         "state": "uploaded", "content_type": "application/java-archive",
         "digest": "sha256:ABCDEF0123"}
    """.trimIndent()

    private val releases = "[" + listOf(
        release(4, "v4.0.0-beta.1", "2026-11-20T00:00:00Z", prerelease = true),
        release(5, "v5.0.0", "2026-11-25T00:00:00Z", draft = true),
        release(3, "v3.0.0", "2026-11-10T00:00:00Z", assets = listOf("mod-3.0.0+1.21.4.jar")),
        release(2, "v2.0.0", "2026-10-01T00:00:00Z", assets = listOf("mod-2.0.0+1.21.5-sources.jar", "mod-2.0.0+1.21.5.jar")),
        release(1, "v1.0.0", "2026-09-01T00:00:00Z"),
    ).joinToString(",") + "]"

    @Test
    fun `stable picks the newest release with a fitting jar`() = runTest {
        val src = source { json(releases) }

        val v = assertIs<SourceResult.Ok<ModVersion?>>(src.latest("Owner/repo", query)).value!!

        // v5 is a draft, v4 a pre-release, v3 has no 1.21.5 jar.
        assertEquals("2", v.versionId)
        assertEquals("2.0.0", v.versionNumber)
        assertEquals(ReleaseType.RELEASE, v.type)
        assertEquals("Changes in v2.0.0", v.changelog)
        assertEquals(listOf("1.21.5"), v.gameVersions)
        val file = v.primaryFile!!
        assertEquals("mod-2.0.0+1.21.5.jar", file.fileName)
        assertEquals("https://dl.test/mod-2.0.0+1.21.5.jar", file.url)
        assertEquals("abcdef0123", file.sha256)
        assertEquals(2048, file.sizeBytes)

        val request = requests.single()
        assertEquals("https://gh.test/repos/Owner/repo/releases?per_page=30", request.url.toString())
        assertEquals(AppInfo.userAgent, request.headers[HttpHeaders.UserAgent])
        assertEquals("application/vnd.github+json", request.headers[HttpHeaders.Accept])
        assertNull(request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `beta channel includes pre-releases`() = runTest {
        val src = source { json(releases) }
        val v = assertIs<SourceResult.Ok<ModVersion?>>(src.latest("o/r", query.copy(channel = Channel.BETA))).value!!
        assertEquals("4", v.versionId)
        assertEquals(ReleaseType.BETA, v.type)
    }

    @Test
    fun `no fitting release gives null`() = runTest {
        val src = source { json(releases) }
        assertNull(assertIs<SourceResult.Ok<ModVersion?>>(src.latest("o/r", query.copy(minecraftVersion = "26.2"))).value)
    }

    @Test
    fun `token is sent as bearer`() = runTest {
        val src = source(token = "t0k") { json("[]") }
        src.latest("o/r", query)
        assertEquals("Bearer t0k", requests.single().headers[HttpHeaders.Authorization])
    }

    @Test
    fun `fresh cache answers without a request`() = runTest {
        val src = source { json(releases, HttpHeaders.ETag to "\"e1\"") }
        src.latest("o/r", query)
        clock.now = clock.now.plus(Duration.ofMinutes(29))
        assertIs<SourceResult.Ok<ModVersion?>>(src.latest("o/r", query))
        assertEquals(1, requests.size)
    }

    @Test
    fun `stale cache revalidates with the etag and reuses the body on 304`() = runTest {
        var calls = 0
        val src = source {
            if (calls++ == 0) json(releases, HttpHeaders.ETag to "\"e1\"")
            else respond("", HttpStatusCode.NotModified)
        }
        src.latest("o/r", query)
        clock.now = clock.now.plus(Duration.ofMinutes(31))

        val v = assertIs<SourceResult.Ok<ModVersion?>>(src.latest("o/r", query)).value
        assertEquals("2", v?.versionId)
        assertEquals("\"e1\"", requests[1].headers[HttpHeaders.IfNoneMatch])

        // The 304 refreshed the entry, so the next call is free again.
        src.latest("o/r", query)
        assertEquals(2, requests.size)
    }

    @Test
    fun `file cache survives a new source instance`(@TempDir dir: Path) = runTest {
        val cacheDir = dir.resolve("cache")
        source(FileResponseCache(cacheDir)) { json(releases) }.latest("o/r", query)
        val v = source(FileResponseCache(cacheDir)) { error("should not be called") }.latest("o/r", query)
        assertEquals("2", assertIs<SourceResult.Ok<ModVersion?>>(v).value?.versionId)
        assertEquals(1, requests.size)
    }

    @Test
    fun `broken cache file is just a miss`(@TempDir dir: Path) = runTest {
        val cache = FileResponseCache(dir)
        cache.put("k", CachedResponse("body", null, clock.now))
        Files.list(dir).use { files -> files.forEach { Files.writeString(it, "{not json") } }
        assertNull(cache.get("k"))
    }

    @Test
    fun `rate limit with no requests left reports seconds until reset`() = runTest {
        val reset = clock.now.epochSecond + 600
        val src = source {
            respond(
                """{"message":"API rate limit exceeded"}""",
                HttpStatusCode.Forbidden,
                headersOf("x-ratelimit-remaining" to listOf("0"), "x-ratelimit-reset" to listOf(reset.toString())),
            )
        }
        assertEquals(SourceError.RateLimited(600), assertIs<SourceResult.Err>(src.latest("o/r", query)).error)
    }

    @Test
    fun `secondary limit uses retry-after`() = runTest {
        val src = source { respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "60")) }
        assertEquals(SourceError.RateLimited(60), assertIs<SourceResult.Err>(src.latest("o/r", query)).error)
    }

    @Test
    fun `missing repo is an http error and is not cached`() = runTest {
        val src = source { respond("""{"message":"Not Found"}""", HttpStatusCode.NotFound) }
        assertEquals(404, assertIs<SourceError.Http>(assertIs<SourceResult.Err>(src.latest("o/r", query)).error).status)
        src.latest("o/r", query)
        assertEquals(2, requests.size)
    }

    @Test
    fun `bad repo id and unknown loader fail without a request`() = runTest {
        val src = source { error("should not be called") }
        assertIs<SourceError.Unsupported>(assertIs<SourceResult.Err>(src.latest("https://github.com/o/r", query)).error)
        assertIs<SourceError.Unsupported>(
            assertIs<SourceResult.Err>(src.latest("o/r", query.copy(loader = ModLoader.UNKNOWN))).error,
        )
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `network failure is a value`() = runTest {
        val src = source { throw IOException("offline") }
        assertEquals(SourceError.Network("offline"), assertIs<SourceResult.Err>(src.latest("o/r", query)).error)
    }
}
