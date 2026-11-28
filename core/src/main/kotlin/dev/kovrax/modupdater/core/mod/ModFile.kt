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
    /** Other mod ids this mod stands in for (`"provides"`). */
    val provides: List<String> = emptyList(),
    /** Mods this one warns about but still runs with (`"conflicts"`). */
    val conflicts: Map<String, List<String>> = emptyMap(),
    /** Jar-in-jar paths it declares (`"jars": [{"file": ...}]`). */
    val jars: List<String> = emptyList(),
    /** Fabric mods bundled inside this jar (read from [jars], nested ones flattened). */
    val nested: List<NestedMod> = emptyList(),
) {
    /** Display name, falling back to the id like Fabric does. */
    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: id

    /**
     * Does this jar's `depends.minecraft` allow Minecraft [mc]? Null when it declares no Minecraft
     * dependency or the range/version can't be parsed. The jar's own metadata is the truth: file names
     * and release tags often don't say which MC version a jar is for.
     */
    fun supportsMinecraft(mc: String): Boolean? {
        val ranges = depends["minecraft"] ?: return null
        return VersionRange.matches(ranges, mc)
    }

    /** Short label of the Minecraft version this jar needs (`>=26.3- <26.4-` → `26.3`), or null. */
    val minecraftRequirement: String? get() = depends["minecraft"]?.let(VersionRange::describe)
}

/** A Fabric mod bundled inside another jar (`META-INF/jars/`). Only what conflict checks need. */
data class NestedMod(val id: String, val version: String, val provides: List<String> = emptyList())

/** Result of reading one jar. Errors are values, never thrown. */
sealed interface ModReadResult {
    data class Success(val mod: ModFile) : ModReadResult

    /** A valid jar without `fabric.mod.json` (Forge/Quilt-only mod, library, resource pack...). */
    data class NotFabricMod(val path: Path) : ModReadResult

    /** Couldn't read the file, or its metadata is broken. */
    data class Failed(val path: Path, val reason: String) : ModReadResult
}
