package dev.kovrax.modupdater.core.source

import dev.kovrax.modupdater.core.AppInfo
import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.instance.ModLoader
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModrinthSourceTest {
    private val requests = mutableListOf<Pair<HttpRequestData, String>>()

    private fun source(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        ModrinthSource(
            CoreHttp.create(MockEngine { request ->
                requests += request to request.body.toByteArray().decodeToString()
                handler(request)
            }),
            baseUrl = "https://api.test/v2",
        )

    private fun MockRequestHandleScope.json(text: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(text, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private val query = UpdateQuery("1.21.5", ModLoader.FABRIC, Channel.STABLE)

    private fun version(
        id: String,
        type: String = "release",
        date: String = "2026-05-01T10:00:00.123456Z",
        sha1: String = "AA11",
    ) = """
        {
          "id": "$id", "project_id": "proj1", "author_id": "u1",
          "name": "Mod $id", "version_number": "$id+1.21.5", "version_type": "$type",
          "date_published": "$date", "downloads": 5, "featured": false, "status": "listed",
          "game_versions": ["1.21.5"], "loaders": ["fabric"],
          "files": [
            {"hashes": {"sha1": "ff00", "sha512": "ee00"}, "url": "https://cdn.test/sources.jar",
             "filename": "mod-sources.jar", "primary": false, "size": 10, "file_type": "sources-jar"},
            {"hashes": {"sha1": "$sha1", "sha512": "BB22"}, "url": "https://cdn.test/mod.jar",
             "filename": "mod.jar", "primary": true, "size": 1234, "file_type": null}
          ],
          "dependencies": [
            {"version_id": null, "project_id": "P7lbfJcs", "file_name": null, "dependency_type": "required"},
            {"project_id": "x", "dependency_type": "something-new"}
          ]
        }
    """.trimIndent()

    @Test
    fun `identify posts sha1 hashes and maps the answer`() = runTest {
        val src = source { json("""{"abc123": ${version("v1")}}""") }

        val result = src.identify(listOf("ABC123", "abc123", "def456"))

        val map = assertIs<SourceResult.Ok<Map<String, ModVersion>>>(result).value
        assertEquals(setOf("abc123"), map.keys)
        val v = map.getValue("abc123")
        assertEquals("proj1", v.projectId)
        assertEquals(ReleaseType.RELEASE, v.type)
        assertEquals(Instant.parse("2026-05-01T10:00:00.123456Z"), v.published)
        assertEquals("mod.jar", v.primaryFile?.fileName)
        assertEquals("aa11", v.primaryFile?.sha1)
        assertEquals("bb22", v.primaryFile?.sha512)
        assertEquals(listOf(VersionDependency("P7lbfJcs", null, DependencyType.REQUIRED)), v.dependencies)

        val (request, body) = requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://api.test/v2/version_files", request.url.toString())
        assertEquals(AppInfo.userAgent, request.headers[HttpHeaders.UserAgent])
        val sent = Json.parseToJsonElement(body) as JsonObject
        assertEquals("sha1", sent["algorithm"]!!.jsonPrimitive.content)
        assertEquals(listOf("abc123", "def456"), sent["hashes"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `empty input makes no request`() = runTest {
        val src = source { error("should not be called") }
        assertEquals(SourceResult.Ok(emptyMap()), src.identify(emptyList()))
        assertEquals(SourceResult.Ok(emptyMap()), src.latestByHash(emptyList(), query))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `latestByHash sends loader, game version and channel types`() = runTest {
        val src = source { json("""{"abc": ${version("v2", type = "beta")}}""") }

        val result = src.latestByHash(listOf("abc"), UpdateQuery("1.21.5", ModLoader.QUILT, Channel.BETA))

        val map = assertIs<SourceResult.Ok<Map<String, ModVersion>>>(result).value
        assertEquals(ReleaseType.BETA, map.getValue("abc").type)
        val (request, body) = requests.single()
        assertEquals("https://api.test/v2/version_files/update", request.url.toString())
        val sent = Json.parseToJsonElement(body) as JsonObject
        fun list(key: String) = sent[key]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("quilt", "fabric"), list("loaders"))
        assertEquals(listOf("1.21.5"), list("game_versions"))
        assertEquals(listOf("release", "beta"), list("version_types"))
    }

    @Test
    fun `stable channel asks for releases only`() = runTest {
        val src = source { json("{}") }
        src.latestByHash(listOf("abc"), query)
        val sent = Json.parseToJsonElement(requests.single().second) as JsonObject
        assertEquals(listOf("release"), sent["version_types"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `latest by project filters by channel and picks the newest`() = runTest {
        val src = source {
            json(
                "[" + listOf(
                    version("old", date = "2026-01-01T00:00:00Z"),
                    version("newest-alpha", type = "alpha", date = "2026-09-01T00:00:00Z"),
                    version("new-beta", type = "beta", date = "2026-08-01T00:00:00Z"),
                    version("new", date = "2026-07-01T00:00:00+02:00"),
                ).joinToString(",") + "]",
            )
        }

        val stable = assertIs<SourceResult.Ok<ModVersion?>>(src.latest("sodium", query)).value
        assertEquals("new", stable?.versionId)
        val beta = assertIs<SourceResult.Ok<ModVersion?>>(src.latest("sodium", query.copy(channel = Channel.BETA))).value
        assertEquals("new-beta", beta?.versionId)

        val url = requests.first().first.url
        assertEquals("/v2/project/sodium/version", url.encodedPath)
        assertEquals("[\"fabric\"]", url.parameters["loaders"])
        assertEquals("[\"1.21.5\"]", url.parameters["game_versions"])
        assertEquals("false", url.parameters["include_changelog"])
    }

    @Test
    fun `latest by project is null when nothing fits`() = runTest {
        val src = source { json("[${version("a", type = "alpha")}]") }
        assertNull(assertIs<SourceResult.Ok<ModVersion?>>(src.latest("x", query)).value)
    }

    @Test
    fun `unsupported loader fails without a request`() = runTest {
        val src = source { error("should not be called") }
        val result = src.latestByHash(listOf("abc"), query.copy(loader = ModLoader.NONE))
        assertIs<SourceError.Unsupported>(assertIs<SourceResult.Err>(result).error)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `rate limit is reported with the reset time`() = runTest {
        val src = source {
            respond("", HttpStatusCode.TooManyRequests, headersOf("X-Ratelimit-Reset", "42"))
        }
        val error = assertIs<SourceResult.Err>(src.identify(listOf("abc"))).error
        assertEquals(SourceError.RateLimited(42), error)
    }

    @Test
    fun `http errors carry status and body`() = runTest {
        val src = source { json("""{"error":"invalid_input"}""", HttpStatusCode.BadRequest) }
        val error = assertIs<SourceResult.Err>(src.identify(listOf("abc"))).error
        assertEquals(SourceError.Http(400, """{"error":"invalid_input"}"""), error)
    }

    @Test
    fun `broken json is a bad response, not a crash`() = runTest {
        val src = source { json("""{"abc": {"id": 1}}""") }
        assertIs<SourceError.BadResponse>(assertIs<SourceResult.Err>(src.identify(listOf("abc"))).error)
    }

    @Test
    fun `network failure is a value`() = runTest {
        val src = source { throw IOException("no route to host") }
        assertEquals(
            SourceError.Network("no route to host"),
            assertIs<SourceResult.Err>(src.identify(listOf("abc"))).error,
        )
    }
}
