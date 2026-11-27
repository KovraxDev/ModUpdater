package dev.kovrax.modupdater.core.identify

import dev.kovrax.modupdater.core.mod.ModFile
import dev.kovrax.modupdater.core.source.ModVersion
import dev.kovrax.modupdater.core.source.ModrinthSource
import dev.kovrax.modupdater.core.source.SourceError
import dev.kovrax.modupdater.core.source.SourceResult

/**
 * Works out where each mod comes from (docs/flows/identification.md):
 * known list → Modrinth hash → GitHub link in `fabric.mod.json` → user link → Unknown.
 *
 * Every jar is hashed against Modrinth in one batched request, even known ones,
 * so we also learn the exact installed version where Modrinth has it.
 */
class ModIdentifier(
    private val knownMods: KnownMods = KnownMods.NONE,
    /** Null skips the Modrinth step (offline). */
    private val modrinth: ModrinthSource? = null,
    private val userLinks: UserLinks = UserLinks.NONE,
) {
    suspend fun identify(mods: List<ModFile>): IdentifyReport {
        val problems = mutableListOf<SourceError>()
        val byHash: Map<String, ModVersion> = when {
            modrinth == null || mods.isEmpty() -> emptyMap()
            else -> when (val r = modrinth.identify(mods.map { it.hashes.sha1 })) {
                is SourceResult.Ok -> r.value
                is SourceResult.Err -> {
                    problems += r.error
                    emptyMap()
                }
            }
        }
        return IdentifyReport(mods.map { IdentifiedMod(it, identifyOne(it, byHash[it.hashes.sha1.lowercase()])) }, problems)
    }

    private fun identifyOne(mod: ModFile, hashHit: ModVersion?): Identification {
        val id = mod.metadata.id
        val fromHash = hashHit?.let { ModSources(modrinth = it.projectId) }
        val repo = GitHubLinks.repoOf(mod.metadata)
        val fromLink = repo?.let { ModSources(github = it) }

        knownMods.find(id)?.takeUnless { it.sources.isEmpty }?.let { known ->
            return Identification.Identified(known.sources orElse fromHash, IdentifiedBy.KNOWN_LIST, hashHit)
        }
        if (fromHash != null) {
            return Identification.Identified(fromHash orElse fromLink, IdentifiedBy.MODRINTH_HASH, hashHit)
        }
        if (fromLink != null) {
            return Identification.Identified(fromLink, IdentifiedBy.GITHUB_LINK)
        }
        userLinks.find(id)?.takeUnless { it.isEmpty }?.let {
            return Identification.Identified(it, IdentifiedBy.USER_LINK)
        }
        return Identification.Unknown
    }
}
