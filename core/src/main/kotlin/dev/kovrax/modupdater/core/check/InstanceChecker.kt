package dev.kovrax.modupdater.core.check

import dev.kovrax.modupdater.core.AppPaths
import dev.kovrax.modupdater.core.conflict.CheckedMod
import dev.kovrax.modupdater.core.conflict.Conflict
import dev.kovrax.modupdater.core.conflict.ConflictChecker
import dev.kovrax.modupdater.core.identify.IdentifiedMod
import dev.kovrax.modupdater.core.identify.KnownMods
import dev.kovrax.modupdater.core.identify.KnownModsList
import dev.kovrax.modupdater.core.identify.KnownModsLoad
import dev.kovrax.modupdater.core.identify.ModIdentifier
import dev.kovrax.modupdater.core.identify.UserLinks
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.mod.ModReadResult
import dev.kovrax.modupdater.core.mod.ModReader
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.FileResponseCache
import dev.kovrax.modupdater.core.source.GitHubSource
import dev.kovrax.modupdater.core.source.ModrinthSource
import dev.kovrax.modupdater.core.source.SourceError
import java.nio.file.Path

/** Everything one "check this instance" run found. Nothing here is fatal; the UI decides what to show. */
data class InstanceCheckResult(
    val report: CheckReport,
    /** Identification per mod, same jars as [CheckReport.mods]. */
    val identified: List<IdentifiedMod>,
    /** Jars that couldn't be read at all. */
    val readFailures: List<ModReadResult.Failed>,
    /** Source errors that made identification skip a step (e.g. Modrinth offline). */
    val identifyProblems: List<SourceError>,
    /** Problems loading `known-mods.json` (bad entries, or the whole file). */
    val knownListProblems: List<String>,
    /** Conflicts in the folder as it is now (duplicates, missing deps, breaks…), blocking first. */
    val conflicts: List<Conflict> = emptyList(),
)

/**
 * The read → identify → check pipeline for one instance (`docs/flows/update-check.md`).
 * Shared by the CLI and the app so both behave the same. Read-only: never touches the mods folder.
 */
class InstanceChecker(
    private val identifier: ModIdentifier,
    private val checker: UpdateChecker,
    private val knownListProblems: List<String> = emptyList(),
    private val readFolder: (Path) -> List<ModReadResult> = ModReader::readFolder,
) {
    suspend fun check(instance: Instance, channel: Channel): InstanceCheckResult = check(instance, ChannelChoice(channel))

    suspend fun check(instance: Instance, channels: ChannelChoice): InstanceCheckResult {
        val read = readFolder(instance.modsDir)
        val mods = read.filterIsInstance<ModReadResult.Success>().map { it.mod }
        val idReport = identifier.identify(mods)
        val report = checker.check(instance, idReport.mods, channels)
        return InstanceCheckResult(
            report = report,
            identified = idReport.mods,
            readFailures = read.filterIsInstance<ModReadResult.Failed>(),
            identifyProblems = idReport.problems,
            knownListProblems = knownListProblems,
            conflicts = ConflictChecker.check(mods.map(CheckedMod::of), instance.minecraftVersion, instance.fabricLoaderVersion),
        )
    }

    companion object {
        /**
         * Real sources: bundled known list, Modrinth, GitHub with an on-disk cache so repeat checks
         * don't spend GitHub's 60 requests/hour.
         */
        fun create(
            githubToken: String? = null,
            githubCacheDir: Path = AppPaths.cacheDir().resolve("github"),
            jarCacheDir: Path = AppPaths.cacheDir().resolve("jars"),
            /** Sources the user linked by hand (the app's `UserChoices`); they win over every other step. */
            userLinks: UserLinks = UserLinks.NONE,
        ): InstanceChecker {
            val (known, problems) = when (val k = KnownModsList.bundled()) {
                is KnownModsLoad.Ok -> k.knownMods to k.problems
                is KnownModsLoad.Failed -> KnownMods.NONE to listOf(k.reason)
            }
            val modrinth = ModrinthSource()
            val github = GitHubSource(cache = FileResponseCache(githubCacheDir), token = githubToken)
            return InstanceChecker(ModIdentifier(known, modrinth, userLinks),UpdateChecker(github, modrinth, CachingJarProbe(jarCacheDir)), problems)
        }
    }
}
