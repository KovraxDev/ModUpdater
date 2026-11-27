package dev.kovrax.modupdater.core.source

import dev.kovrax.modupdater.core.instance.ModLoader
import java.time.Instant

enum class SourceKind { GITHUB, MODRINTH, CURSEFORGE }

/** Stable = releases only. Beta = releases plus beta/pre-release files (no alphas). */
enum class Channel { STABLE, BETA }

enum class ReleaseType { RELEASE, BETA, ALPHA }

/** What we're updating for: the instance's MC version and loader, and the user's channel. */
data class UpdateQuery(
    val minecraftVersion: String,
    val loader: ModLoader,
    val channel: Channel,
)

/** One downloadable version of a mod, the same shape for every source. */
data class ModVersion(
    val source: SourceKind,
    /** The source's project id (Modrinth project id, GitHub `owner/repo`...). */
    val projectId: String,
    val versionId: String,
    val name: String,
    val versionNumber: String,
    val type: ReleaseType,
    val published: Instant,
    val gameVersions: List<String>,
    val loaders: List<String>,
    /** Null when the source didn't send it (Modrinth list calls skip it to save bandwidth). */
    val changelog: String?,
    val files: List<VersionFile>,
    val dependencies: List<VersionDependency>,
) {
    /** The jar to install: the one marked primary, else the first. */
    val primaryFile: VersionFile? get() = files.firstOrNull { it.primary } ?: files.firstOrNull()
}

data class VersionFile(
    val url: String,
    val fileName: String,
    val sizeBytes: Long,
    val primary: Boolean,
    /** Lowercase hex. Null when the source doesn't publish it. Modrinth sends SHA-1/512, GitHub SHA-256. */
    val sha1: String?,
    val sha512: String?,
    val sha256: String? = null,
)

enum class DependencyType { REQUIRED, OPTIONAL, INCOMPATIBLE, EMBEDDED }

data class VersionDependency(
    val projectId: String?,
    val versionId: String?,
    val type: DependencyType,
)

/** Why a source call failed. Errors are values; the UI decides how to show them. */
sealed interface SourceError {
    /** No connection, DNS failure, timeout... */
    data class Network(val message: String) : SourceError

    /** Too many requests. [retryAfterSeconds] is null when the source didn't say. */
    data class RateLimited(val retryAfterSeconds: Long?) : SourceError

    /** Any other non-2xx answer. */
    data class Http(val status: Int, val body: String) : SourceError

    /** The answer didn't have the shape we expected. */
    data class BadResponse(val message: String) : SourceError

    /** The query can't be asked of this source (e.g. loader it doesn't know). */
    data class Unsupported(val message: String) : SourceError
}

sealed interface SourceResult<out T> {
    data class Ok<T>(val value: T) : SourceResult<T>
    data class Err(val error: SourceError) : SourceResult<Nothing>
}

/** A place mods can be updated from. */
interface UpdateSource {
    val kind: SourceKind

    /** Newest version of [projectId] that fits [query], or null when none fits. */
    suspend fun latest(projectId: String, query: UpdateQuery): SourceResult<ModVersion?>
}
