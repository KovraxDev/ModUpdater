package dev.kovrax.modupdater.core.source

import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.CoreJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * GitHub Releases. Unauthenticated limit is 60 requests/hour per IP, and a 304 still counts
 * unless signed in, so answers younger than [freshFor] are reused without asking at all;
 * older ones are revalidated with `If-None-Match`.
 */
class GitHubSource(
    private val client: HttpClient = CoreHttp.client,
    private val cache: ResponseCache = MemoryResponseCache(),
    private val token: String? = null,
    private val freshFor: Duration = Duration.ofMinutes(30),
    private val clock: Clock = Clock.systemUTC(),
    private val baseUrl: String = "https://api.github.com",
) : UpdateSource {
    override val kind = SourceKind.GITHUB

    /** [projectId] is `owner/repo`. Looks at the newest 30 releases. */
    override suspend fun latest(projectId: String, query: UpdateQuery): SourceResult<ModVersion?> {
        if (!REPO.matches(projectId)) {
            return SourceResult.Err(SourceError.Unsupported("\"$projectId\" is not owner/repo"))
        }
        val accepted = AssetPicker.acceptedLoaders(query.loader)
            ?: return SourceResult.Err(SourceError.Unsupported("No GitHub jars for loader ${query.loader}"))

        val text = when (val r = fetch("$baseUrl/repos/$projectId/releases?per_page=30")) {
            is SourceResult.Err -> return r
            is SourceResult.Ok -> r.value
        }
        val releases = try {
            CoreJson.decodeFromString(ListSerializer(ReleaseDto.serializer()), text)
        } catch (e: SerializationException) {
            return SourceResult.Err(SourceError.BadResponse(e.message ?: "invalid JSON"))
        } catch (e: IllegalArgumentException) {
            return SourceResult.Err(SourceError.BadResponse(e.message ?: "invalid value"))
        }

        val newestFirst = releases
            .filter { !it.draft && (query.channel == Channel.BETA || !it.prerelease) }
            .mapNotNull { release -> release.publishedInstant()?.let { release to it } }
            .sortedByDescending { it.second }

        for ((release, published) in newestFirst) {
            val assets = release.assets.filter { it.state == "uploaded" }
            val pick = AssetPicker.pick(
                assetNames = assets.map { it.name },
                releaseText = "${release.tagName} ${release.name.orEmpty()}",
                minecraftVersion = query.minecraftVersion,
                accepted = accepted,
            ) ?: continue
            val asset = assets[pick.index]
            return SourceResult.Ok(
                ModVersion(
                    source = SourceKind.GITHUB,
                    projectId = projectId,
                    versionId = release.id.toString(),
                    name = release.name?.takeIf { it.isNotBlank() } ?: release.tagName,
                    versionNumber = release.tagName.removePrefix("v"),
                    type = if (release.prerelease) ReleaseType.BETA else ReleaseType.RELEASE,
                    published = published,
                    gameVersions = pick.gameVersions,
                    loaders = pick.loaders,
                    changelog = release.body,
                    files = listOf(
                        VersionFile(
                            url = asset.browserDownloadUrl,
                            fileName = asset.name,
                            sizeBytes = asset.size,
                            primary = true,
                            sha1 = null,
                            sha512 = null,
                            sha256 = asset.digest
                                ?.takeIf { it.startsWith("sha256:", ignoreCase = true) }
                                ?.substringAfter(':')?.lowercase(),
                        ),
                    ),
                    dependencies = emptyList(),
                ),
            )
        }
        return SourceResult.Ok(null)
    }

    /** GET with the cache: fresh → no request; stale → conditional request; 304 → cached body. */
    private suspend fun fetch(url: String): SourceResult<String> {
        val cached = cache.get(url)
        val now = clock.instant()
        if (cached != null && Duration.between(cached.storedAt, now) < freshFor) {
            return SourceResult.Ok(cached.body)
        }

        val response: HttpResponse
        val text: String
        try {
            response = client.get(url) {
                header(HttpHeaders.Accept, "application/vnd.github+json")
                header("X-GitHub-Api-Version", API_VERSION)
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                cached?.etag?.let { header(HttpHeaders.IfNoneMatch, it) }
            }
            text = response.bodyAsText()
        } catch (e: IOException) {
            return SourceResult.Err(SourceError.Network(e.message ?: e.javaClass.simpleName))
        }

        if (response.status == HttpStatusCode.NotModified && cached != null) {
            cache.put(url, cached.copy(storedAt = now))
            return SourceResult.Ok(cached.body)
        }
        rateLimit(response, now)?.let { return SourceResult.Err(it) }
        if (!response.status.isSuccess()) {
            return SourceResult.Err(SourceError.Http(response.status.value, text.take(500)))
        }
        cache.put(url, CachedResponse(text, response.headers[HttpHeaders.ETag], now))
        return SourceResult.Ok(text)
    }

    /** 403/429 with no requests left or a `retry-after` is a rate limit; any other 403 is a normal error. */
    private fun rateLimit(response: HttpResponse, now: Instant): SourceError.RateLimited? {
        val status = response.status
        if (status != HttpStatusCode.Forbidden && status != HttpStatusCode.TooManyRequests) return null
        val retryAfter = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()
        val remaining = response.headers["x-ratelimit-remaining"]?.toLongOrNull()
        val reset = response.headers["x-ratelimit-reset"]?.toLongOrNull()
        return when {
            retryAfter != null -> SourceError.RateLimited(retryAfter)
            remaining == 0L -> SourceError.RateLimited(reset?.let { maxOf(0, it - now.epochSecond) })
            status == HttpStatusCode.TooManyRequests -> SourceError.RateLimited(null)
            else -> null
        }
    }

    private companion object {
        val REPO = Regex("""[A-Za-z0-9-]+/[A-Za-z0-9._-]+""")
        const val API_VERSION = "2026-03-10"
    }
}

@Serializable
private data class ReleaseDto(
    val id: Long,
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<AssetDto> = emptyList(),
) {
    fun publishedInstant(): Instant? = (publishedAt ?: createdAt)?.let {
        try {
            OffsetDateTime.parse(it).toInstant()
        } catch (e: DateTimeParseException) {
            null
        }
    }
}

@Serializable
private data class AssetDto(
    val name: String,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long = 0,
    val state: String = "uploaded",
    val digest: String? = null,
)
