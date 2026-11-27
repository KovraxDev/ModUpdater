package dev.kovrax.modupdater.core.mod

import java.nio.file.Path

/** One mod jar on disk, with what its `fabric.mod.json` says about it. */
data class ModFile(
    val path: Path,
    val metadata: FabricModMetadata,
    val hashes: FileHashes,
    val sizeBytes: Long,
)

/** Lowercase hex digests of the whole file. Modrinth looks up versions by either. */
data class FileHashes(val sha1: String, val sha512: String, val sha256: String? = null)

/** The parts of `fabric.mod.json` the updater uses. Unknown fields are ignored. */
data class FabricModMetadata(
    val id: String,
    val version: String,
    val name: String?,
    val description: String?,
    val authors: List<String>,
    val homepage: String?,
    val sources: String?,
    val issues: String?,
    /** Mod id → version ranges. A single range in the JSON becomes a one-item list. */
    val depends: Map<String, List<String>>,
    val breaks: Map<String, List<String>>,
    /** Path of the icon PNG inside the jar, if the mod declares one. */
    val icon: String? = null,
) {
    /** Display name, falling back to the id like Fabric does. */
    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: id
}

/** Result of reading one jar. Errors are values, never thrown. */
sealed interface ModReadResult {
    data class Success(val mod: ModFile) : ModReadResult

    /** A valid jar without `fabric.mod.json` (Forge/Quilt-only mod, library, resource pack...). */
    data class NotFabricMod(val path: Path) : ModReadResult

    /** Couldn't read the file, or its metadata is broken. */
    data class Failed(val path: Path, val reason: String) : ModReadResult
}
