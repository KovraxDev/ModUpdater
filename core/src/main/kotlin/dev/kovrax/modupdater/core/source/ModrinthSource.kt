package dev.kovrax.modupdater.core.source

import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.CoreJson
import dev.kovrax.modupdater.core.instance.ModLoader
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import java.io.IOException
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Modrinth API v2 (https://docs.modrinth.com/api/). 300 requests/minute per IP;
 * hash calls are batched so a whole mods folder costs one request.
 */
class ModrinthSource(
    private val client: HttpClient = CoreHttp.client,
    private val baseUrl: String = "https://api.modrinth.com/v2",
) : UpdateSource {
    override val kind = SourceKind.MODRINTH

    /** Finds the exact version each jar is, by SHA-1. Hashes Modrinth doesn't know are left out of the map. */
    suspend fun identify(sha1s: Collection<String>): SourceResult<Map<String, ModVersion>> {
        if (sha1s.isEmpty()) return SourceResult.Ok(emptyMap())
        val body = HashesRequest(sha1s.map { it.lowercase() }.distinct(), "sha1")
        return call(versionMap) {
            client.post("$baseUrl/version_files") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
    }

    /** Newest version that fits [query] for each jar, keyed by its SHA-1. Jars with no fit are left out. */
    suspend fun latestByHash(sha1s: Collection<String>, query: UpdateQuery): SourceResult<Map<String, ModVersion>> {
        if (sha1s.isEmpty()) return SourceResult.Ok(emptyMap())
        val loaders = loaderNames(query.loader) ?: return unsupported(query.loader)
        val body = UpdateRequest(
            hashes = sha1s.map { it.lowercase() }.distinct(),
            algorithm = "sha1",
            loaders = loaders,
            gameVersions = listOf(query.minecraftVersion),
            versionTypes = versionTypes(query.channel),
        )
        return call(versionMap) {
            client.post("$baseUrl/version_files/update") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
    }

    /**
     * Newest version for this loader + channel on **any** MC version, per jar SHA-1 — the same batch call
     * without `game_versions` (verified live 2026-11-28: Modrinth accepts it). Used to tell when a mod
     * moved on to another MC version.
     */
    suspend fun newestAnyMinecraftByHash(sha1s: Collection<String>, loader: ModLoader, channel: Channel): SourceResult<Map<String, ModVersion>> {
        if (sha1s.isEmpty()) return SourceResult.Ok(emptyMap())
        val loaders = loaderNames(loader) ?: return unsupported(loader)
        val body = UpdateAnyRequest(sha1s.map { it.lowercase() }.distinct(), "sha1", loaders, versionTypes(channel))
        return call(versionMap) {
            client.post("$baseUrl/version_files/update") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
    }

    /** Newest version of a project for this loader + channel on any MC version. */
    suspend fun newestAnyMinecraft(projectId: String, loader: ModLoader, channel: Channel): SourceResult<ModVersion?> =
        newestOf(projectId, loader, channel, minecraftVersion = null)

    /** Newest version of a project (id or slug). The list endpoint can't filter by type, so we filter here. */
    override suspend fun latest(projectId: String, query: UpdateQuery): SourceResult<ModVersion?> =
        newestOf(projectId, query.loader, query.channel, query.minecraftVersion)

    private suspend fun newestOf(projectId: String, loader: ModLoader, channel: Channel, minecraftVersion: String?): SourceResult<ModVersion?> {
        val loaders = loaderNames(loader) ?: return unsupported(loader)
        val allowed = versionTypes(channel).toSet()
        val result = call(versionList) {
            client.get("$baseUrl/project/${projectId.encodeURLPathPart()}/version") {
                parameter("loaders", CoreJson.encodeToString(loaders))
                if (minecraftVersion != null) parameter("game_versions", CoreJson.encodeToString(listOf(minecraftVersion)))
                parameter("include_changelog", false)
            }
        }
        return when (result) {
            is SourceResult.Err -> result
            is SourceResult.Ok -> SourceResult.Ok(
                result.value
                    .filter { it.type.name.lowercase() in allowed }
                    .maxByOrNull { it.published },
            )
        }
    }

    private suspend fun <T> call(decode: (String) -> T, request: suspend () -> HttpResponse): SourceResult<T> {
        val response = try {
            request()
        } catch (e: IOException) {
            return SourceResult.Err(SourceError.Network(e.message ?: e.javaClass.simpleName))
        }
        val text = try {
            response.bodyAsText()
        } catch (e: IOException) {
            return SourceResult.Err(SourceError.Network(e.message ?: e.javaClass.simpleName))
        }
        if (response.status == HttpStatusCode.TooManyRequests) {
            val reset = response.headers["X-Ratelimit-Reset"]?.toLongOrNull()
            return SourceResult.Err(SourceError.RateLimited(reset))
        }
        if (!response.status.isSuccess()) {
            return SourceResult.Err(SourceError.Http(response.status.value, text.take(500)))
        }
        return try {
            SourceResult.Ok(decode(text))
        } catch (e: SerializationException) {
            SourceResult.Err(SourceError.BadResponse(e.message ?: "invalid JSON"))
        } catch (e: IllegalArgumentException) {
            SourceResult.Err(SourceError.BadResponse(e.message ?: "invalid value"))
        }
    }

    private val versionMap: (String) -> Map<String, ModVersion> = { text ->
        CoreJson.decodeFromString(MapSerializer(String.serializer(), VersionDto.serializer()), text)
            .mapKeys { it.key.lowercase() }
            .mapValues { it.value.toModel() }
    }

    private val versionList: (String) -> List<ModVersion> = { text ->
        CoreJson.decodeFromString(ListSerializer(VersionDto.serializer()), text).map { it.toModel() }
    }

    private fun unsupported(loader: ModLoader) =
        SourceResult.Err(SourceError.Unsupported("Modrinth has no loader for $loader"))

    internal companion object {
        /** Quilt loads Fabric mods, so a Quilt instance accepts both. */
        fun loaderNames(loader: ModLoader): List<String>? = when (loader) {
            ModLoader.FABRIC -> listOf("fabric")
            ModLoader.QUILT -> listOf("quilt", "fabric")
            ModLoader.FORGE -> listOf("forge")
            ModLoader.NEOFORGE -> listOf("neoforge")
            ModLoader.NONE, ModLoader.UNKNOWN -> null
        }

        fun versionTypes(channel: Channel): List<String> = when (channel) {
            Channel.STABLE -> listOf("release")
            Channel.BETA -> listOf("release", "beta")
        }
    }
}

@Serializable
private data class HashesRequest(val hashes: List<String>, val algorithm: String)

@Serializable
private data class UpdateRequest(
    val hashes: List<String>,
    val algorithm: String,
    val loaders: List<String>,
    @SerialName("game_versions") val gameVersions: List<String>,
    @SerialName("version_types") val versionTypes: List<String>,
)

@Serializable
private data class UpdateAnyRequest(
    val hashes: List<String>,
    val algorithm: String,
    val loaders: List<String>,
    @SerialName("version_types") val versionTypes: List<String>,
)

@Serializable
private data class VersionDto(
    val id: String,
    @SerialName("project_id") val projectId: String,
    val name: String? = null,
    @SerialName("version_number") val versionNumber: String,
    @SerialName("version_type") val versionType: String,
    @SerialName("date_published") val datePublished: String,
    @SerialName("game_versions") val gameVersions: List<String> = emptyList(),
    val loaders: List<String> = emptyList(),
    val changelog: String? = null,
    val files: List<FileDto> = emptyList(),
    val dependencies: List<DependencyDto> = emptyList(),
) {
    fun toModel() = ModVersion(
        source = SourceKind.MODRINTH,
        projectId = projectId,
        versionId = id,
        name = name ?: versionNumber,
        versionNumber = versionNumber,
        type = when (versionType) {
            "release" -> ReleaseType.RELEASE
            "beta" -> ReleaseType.BETA
            // "alpha" and anything new: never offered on either channel.
            else -> ReleaseType.ALPHA
        },
        published = try {
            OffsetDateTime.parse(datePublished).toInstant()
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("bad date_published \"$datePublished\"")
        },
        gameVersions = gameVersions,
        loaders = loaders,
        changelog = changelog,
        files = files.map { it.toModel() },
        dependencies = dependencies.mapNotNull { it.toModel() },
    )
}

@Serializable
private data class FileDto(
    val hashes: Map<String, String> = emptyMap(),
    val url: String,
    val filename: String,
    val primary: Boolean = false,
    val size: Long = 0,
) {
    fun toModel() = VersionFile(
        url = url,
        fileName = filename,
        sizeBytes = size,
        primary = primary,
        sha1 = hashes["sha1"]?.lowercase(),
        sha512 = hashes["sha512"]?.lowercase(),
    )
}

@Serializable
private data class DependencyDto(
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("version_id") val versionId: String? = null,
    @SerialName("dependency_type") val dependencyType: String,
) {
    /** Unknown dependency types are dropped rather than failing the whole version. */
    fun toModel(): VersionDependency? {
        val type = when (dependencyType) {
            "required" -> DependencyType.REQUIRED
            "optional" -> DependencyType.OPTIONAL
            "incompatible" -> DependencyType.INCOMPATIBLE
            "embedded" -> DependencyType.EMBEDDED
            else -> return null
        }
        return VersionDependency(projectId, versionId, type)
    }
}
