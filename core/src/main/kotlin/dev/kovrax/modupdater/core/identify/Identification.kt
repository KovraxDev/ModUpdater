package dev.kovrax.modupdater.core.identify

import dev.kovrax.modupdater.core.mod.ModFile
import dev.kovrax.modupdater.core.source.ModVersion
import dev.kovrax.modupdater.core.source.SourceError

/** Where a mod can be updated from. Any mix can be set; the updater picks by source order. */
data class ModSources(
    /** `owner/repo`. */
    val github: String? = null,
    /** Modrinth project id or slug. */
    val modrinth: String? = null,
    /** CurseForge project id (check-only in v1). */
    val curseforge: Long? = null,
) {
    val isEmpty: Boolean get() = github == null && modrinth == null && curseforge == null

    /** Fills gaps in this with [other]; this wins where both are set. */
    infix fun orElse(other: ModSources?) = if (other == null) this else ModSources(
        github = github ?: other.github,
        modrinth = modrinth ?: other.modrinth,
        curseforge = curseforge ?: other.curseforge,
    )
}

/** Which pipeline step found the mod first. */
enum class IdentifiedBy { KNOWN_LIST, MODRINTH_HASH, GITHUB_LINK, USER_LINK }

sealed interface Identification {
    data class Identified(
        val sources: ModSources,
        val by: IdentifiedBy,
        /** The exact Modrinth version this jar is, when its hash matched. Gives the installed version reliably. */
        val modrinthVersion: ModVersion? = null,
    ) : Identification

    /** No step found a source. The UI offers "Link source" / "Suggest for the list". */
    data object Unknown : Identification
}

data class IdentifiedMod(val mod: ModFile, val identification: Identification)

/**
 * Result for a whole folder. [problems] holds source errors that skipped a step
 * (e.g. Modrinth offline); mods still went through the remaining steps.
 */
data class IdentifyReport(val mods: List<IdentifiedMod>, val problems: List<SourceError> = emptyList())

/** One entry of `known-mods.json`, keyed by the `fabric.mod.json` id. */
data class KnownMod(val modId: String, val name: String? = null, val sources: ModSources)

fun interface KnownMods {
    fun find(modId: String): KnownMod?

    companion object {
        val NONE = KnownMods { null }
        fun of(mods: Collection<KnownMod>): KnownMods {
            val byId = mods.associateBy { it.modId }
            return KnownMods { byId[it] }
        }
    }
}

/** Sources the user linked by hand for mods that came out Unknown before. */
fun interface UserLinks {
    fun find(modId: String): ModSources?

    companion object {
        val NONE = UserLinks { null }
    }
}
