package dev.kovrax.modupdater.core.check

import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.identify.IdentifiedMod
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.mod.LooseVersion
import dev.kovrax.modupdater.core.mod.ModFile
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.ModVersion
import dev.kovrax.modupdater.core.source.ModrinthSource
import dev.kovrax.modupdater.core.source.SourceError
import dev.kovrax.modupdater.core.source.SourceResult
import dev.kovrax.modupdater.core.source.UpdateQuery
import dev.kovrax.modupdater.core.source.UpdateSource

enum class CheckStatus {
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    /** Sources answered, but nothing fits this MC version / loader / channel. */
    NO_COMPATIBLE_VERSION,
    /** Identification found no source. */
    UNKNOWN,
    /** Every source we tried failed; see [ModCheck.errors]. */
    FAILED,
    /**
     * The installed jar's `depends.minecraft` excludes this instance's MC version: the game won't start.
     * [ModCheck.latest] is a version that fits (possibly older), or null when none does.
     */
    INCOMPATIBLE,
}

data class ModCheck(
    val mod: ModFile,
    val status: CheckStatus,
    /** The newest fitting version, from the first source in Modrinth → GitHub order that had one. */
    val latest: ModVersion? = null,
    val errors: List<SourceError> = emptyList(),
    /** The channel this mod was checked on (global default or its override). */
    val channel: Channel = Channel.STABLE,
    /**
     * The newest MC version of the mod's newest Modrinth build, when that build doesn't support this
     * instance: the mod moved on (`26.3` on a 26.2 instance — "discontinued" for this version) or hasn't
     * caught up yet (`26.1.2`). Null when unknown or when the newest build fits.
     */
    val newestMinecraft: String? = null,
) {
    val currentVersion: String get() = mod.metadata.version

    /** For [CheckStatus.INCOMPATIBLE]: the MC version the installed jar needs (`26.3`). */
    val needsMinecraft: String? get() = if (status == CheckStatus.INCOMPATIBLE) mod.metadata.minecraftRequirement else null
}

data class CheckReport(
    val instance: Instance,
    /** The global default; a mod with an override shows its own in [ModCheck.channel]. */
    val channel: Channel,
    val mods: List<ModCheck>,
    /** Set when the instance itself can't be checked (e.g. MC version unknown). */
    val skippedReason: String? = null,
)

/**
 * Finds the newest version of every identified mod, trying sources in the BRAIN.md order
 * Modrinth → GitHub (CurseForge is check-only and not wired yet): GitHub is only asked when
 * Modrinth has no newer fitting version, which also keeps us under GitHub's 60 requests/hour.
 * A failing source falls through to the next one. Mods whose jar Modrinth matched by hash are
 * checked in one batched request. A second batch (any MC version) fills [ModCheck.newestMinecraft].
 *
 * A jar's own `fabric.mod.json` is the truth about which MC version it's for, not its file name:
 * an installed jar whose `depends.minecraft` excludes the instance is [CheckStatus.INCOMPATIBLE]
 * (and any fitting version is offered, even an older one), and a GitHub pick with no MC version in
 * its name/tag is downloaded by [probe] and only offered when its metadata fits.
 */
class UpdateChecker(
    private val github: UpdateSource?,
    private val modrinth: ModrinthSource?,
    /** Null = unverified GitHub picks are trusted when Modrinth has nothing (old behaviour, tests). */
    private val probe: JarProbe? = null,
) {
    suspend fun check(instance: Instance, mods: List<IdentifiedMod>, channel: Channel): CheckReport =
        check(instance, mods, ChannelChoice(channel))

    suspend fun check(instance: Instance, mods: List<IdentifiedMod>, channels: ChannelChoice): CheckReport {
        val mc = instance.minecraftVersion
            ?: return CheckReport(instance, channels.default, emptyList(), skippedReason = "Minecraft version unknown")
        fun channelOf(m: IdentifiedMod) = channels.forMod(m.mod.metadata.id)
        val queries = Channel.entries.associateWith { UpdateQuery(mc, instance.loader, it) }

        // One batched call per channel in use for every jar Modrinth knows by hash.
        val hashed = mods.filter { (it.identification as? Identification.Identified)?.modrinthVersion != null }
        val batches: Map<Channel, Batch> = hashed.groupBy(::channelOf).mapValues { (ch, group) ->
            if (modrinth == null) Batch(emptyMap(), null)
            else when (val r = modrinth.latestByHash(group.map { it.mod.hashes.sha1 }, queries.getValue(ch))) {
                is SourceResult.Ok -> Batch(r.value, null)
                is SourceResult.Err -> Batch(emptyMap(), r.error)
            }
        }

        val checks = mods.map { identified ->
            val ch = channelOf(identified)
            when (val id = identified.identification) {
                Identification.Unknown -> ModCheck(
                    identified.mod,
                    if (identified.mod.metadata.supportsMinecraft(mc) == false) CheckStatus.INCOMPATIBLE else CheckStatus.UNKNOWN,
                    channel = ch,
                )
                is Identification.Identified -> {
                    val batch = batches[ch] ?: Batch(emptyMap(), null)
                    checkOne(identified.mod, id, queries.getValue(ch), batch.byHash, batch.error).copy(channel = ch)
                }
            }
        }
        return CheckReport(instance, channels.default, withNewestMinecraft(instance, mc, mods, checks, hashed, ::channelOf))
    }

    /**
     * Fills [ModCheck.newestMinecraft] — best effort, errors are ignored (it's only a note).
     * One batch per channel for hash-matched jars; one project call only for a no-fit mod Modrinth
     * didn't match by hash. Up-to-date mods are only flagged when the newest build is [MOVED_ON_AFTER]
     * newer than the one that fits, so a mod releasing 26.2 and 26.3 builds together isn't flagged.
     */
    private suspend fun withNewestMinecraft(
        instance: Instance,
        mc: String,
        mods: List<IdentifiedMod>,
        checks: List<ModCheck>,
        hashed: List<IdentifiedMod>,
        channelOf: (IdentifiedMod) -> Channel,
    ): List<ModCheck> {
        val modrinth = modrinth ?: return checks
        fun wanted(c: ModCheck) = when (c.status) {
            CheckStatus.UP_TO_DATE -> c.latest != null
            CheckStatus.NO_COMPATIBLE_VERSION -> true
            CheckStatus.INCOMPATIBLE -> c.latest == null
            else -> false
        }
        val checkOf = mods.zip(checks).toMap()
        val wantedHashed = hashed.filter { wanted(checkOf.getValue(it)) }
        val newest: Map<Channel, Map<String, ModVersion>> = wantedHashed.groupBy(channelOf).mapValues { (ch, group) ->
            when (val r = modrinth.newestAnyMinecraftByHash(group.map { it.mod.hashes.sha1 }, instance.loader, ch)) {
                is SourceResult.Ok -> r.value
                is SourceResult.Err -> emptyMap()
            }
        }
        return mods.zip(checks).map { (m, c) ->
            if (!wanted(c)) return@map c
            val n = newest[c.channel]?.get(m.mod.hashes.sha1.lowercase())
                ?: run {
                    val project = (m.identification as? Identification.Identified)?.sources?.modrinth
                    if (c.status == CheckStatus.UP_TO_DATE || project == null) null
                    else (modrinth.newestAnyMinecraft(project, instance.loader, c.channel) as? SourceResult.Ok)?.value
                }
                ?: return@map c
            if (mc in n.gameVersions) return@map c
            val fit = c.latest
            val highest = highestMinecraft(n.gameVersions) ?: return@map c
            if (c.status == CheckStatus.UP_TO_DATE) {
                if (fit == null || n.published < fit.published.plus(MOVED_ON_AFTER)) return@map c
                // A backport for an older MC (ImmediatelyFast 1.21.1 builds) isn't "moved on".
                val newer = LooseVersion.parse(highest)?.let { h -> LooseVersion.parse(mc)?.let { h > it } }
                if (newer != true) return@map c
            }
            c.copy(newestMinecraft = highest)
        }
    }

    private class Batch(val byHash: Map<String, ModVersion>, val error: SourceError?)

    private suspend fun checkOne(
        mod: ModFile,
        id: Identification.Identified,
        query: UpdateQuery,
        byHash: Map<String, ModVersion>,
        batchError: SourceError?,
    ): ModCheck {
        val errors = mutableListOf<SourceError>()
        var answered = false

        suspend fun ask(source: UpdateSource?, project: String?): ModVersion? {
            if (source == null || project == null) return null
            return when (val r = source.latest(project, query)) {
                is SourceResult.Ok -> r.value.also { answered = true }
                is SourceResult.Err -> null.also { errors += r.error }
            }
        }

        suspend fun fromModrinth(): ModVersion? {
            val project = id.sources.modrinth ?: return null
            return when {
                id.modrinthVersion == null || modrinth == null -> ask(modrinth, project)
                batchError != null -> null.also { errors += batchError }
                // Missing from the batch answer = nothing fits this MC version/loader/channel.
                else -> byHash[mod.hashes.sha1.lowercase()].also { answered = true }
            }
        }

        val mc = query.minecraftVersion
        // The installed jar itself says it doesn't run on this MC version: any fitting version fixes
        // it, so the no-downgrade rule is off, and the source's pick being this same jar isn't "up to date".
        val broken = mod.metadata.supportsMinecraft(mc) == false

        // Modrinth first (James 2026-11-27); GitHub only when Modrinth has nothing newer that fits.
        // A source's newest fit can be *older* than what's installed (e.g. Modrinth's last build
        // when the jar came from GitHub) — never offer a downgrade; try the next source instead.
        // A GitHub jar whose name/tag carries no MC version can't be trusted to fit (Odin ships
        // `Odin-0.4.1.jar` for 26.3 only): it's tried last, and only offered when its own
        // `fabric.mod.json` (read by [probe]) allows this MC version.
        var unverified: ModVersion? = null
        suspend fun fromGitHub(): ModVersion? = ask(github, id.sources.github)?.let {
            if (it.gameVersions.isEmpty() && (probe != null || id.sources.modrinth != null)) null.also { _ -> unverified = it } else it
        }

        suspend fun fromUnverified(): ModVersion? {
            val v = unverified ?: return null
            if (probe == null) return v
            // Same or older and the installed jar is fine: the loop settles it without a download.
            if (!broken && (isSameVersion(mod, id.modrinthVersion, v) || isOlder(mod, id.modrinthVersion, v))) return v
            val meta = probe.metadata(v.primaryFile ?: return null) ?: return null
            return v.takeIf { meta.id == mod.metadata.id && meta.supportsMinecraft(mc) != false }
        }

        var sawOlder = false
        for (candidate in listOf(suspend { fromModrinth() }, suspend { fromGitHub() }, suspend { fromUnverified() })) {
            val latest = candidate() ?: continue
            if (isSameVersion(mod, id.modrinthVersion, latest)) {
                if (broken) continue
                return ModCheck(mod, CheckStatus.UP_TO_DATE, latest, errors)
            }
            if (broken) return ModCheck(mod, CheckStatus.INCOMPATIBLE, latest, errors)
            if (isOlder(mod, id.modrinthVersion, latest)) {
                sawOlder = true
                continue
            }
            return ModCheck(mod, CheckStatus.UPDATE_AVAILABLE, latest, errors)
        }
        val status = when {
            broken -> CheckStatus.INCOMPATIBLE
            sawOlder -> CheckStatus.UP_TO_DATE
            answered -> CheckStatus.NO_COMPATIBLE_VERSION
            else -> CheckStatus.FAILED
        }
        return ModCheck(mod, status, if (sawOlder) id.modrinthVersion else null, errors)
    }

    internal companion object {
        /** How much newer a build for another MC version must be before an up-to-date mod counts as "moved on". */
        val MOVED_ON_AFTER: java.time.Duration = java.time.Duration.ofDays(14)

        /** Highest parseable MC version in [gameVersions] (snapshots like `26w14a` skipped), else the last one. */
        fun highestMinecraft(gameVersions: List<String>): String? =
            gameVersions.mapNotNull { v -> LooseVersion.parse(v)?.let { v to it } }.maxByOrNull { it.second }?.first
                ?: gameVersions.lastOrNull()

        /**
         * Is [latest] the jar that's installed? Any one match is enough: a file hash, the same source
         * version id, the same file name, or the same version string (ignoring a leading `v`).
         * A hash *mismatch* alone isn't proof — the same release on GitHub and Modrinth can be
         * different builds byte-for-byte.
         */
        fun isSameVersion(mod: ModFile, installed: ModVersion?, latest: ModVersion): Boolean {
            val file = latest.primaryFile
            val h = mod.hashes
            if (file != null) {
                if (file.sha1 != null && file.sha1.equals(h.sha1, ignoreCase = true)) return true
                if (file.sha512 != null && file.sha512.equals(h.sha512, ignoreCase = true)) return true
                if (file.sha256 != null && file.sha256.equals(h.sha256, ignoreCase = true)) return true
                if (file.fileName.equals(mod.path.fileName.toString(), ignoreCase = true)) return true
            }
            if (installed != null && installed.source == latest.source && installed.versionId == latest.versionId) return true
            return normalize(latest.versionNumber) == normalize(mod.metadata.version)
        }

        /**
         * Is [latest] older than the installed jar? Compares version numbers when both parse;
         * otherwise publish dates when Modrinth told us which version is installed; else assumes not.
         */
        fun isOlder(mod: ModFile, installed: ModVersion?, latest: ModVersion): Boolean {
            compareVersions(latest.versionNumber, mod.metadata.version)?.let { return it < 0 }
            return installed != null && latest.published < installed.published
        }

        private val mcTag = Regex("""(?i)mc\d+(?:\.\d+)*""")
        private val numbers = Regex("""\d+(?:\.\d+)*""")

        /**
         * Compares the numeric part of two mod version strings: drops `mc<version>` tags and
         * `+build` metadata first, so `mc26.1.2-0.24.7` reads as 0.24.7 and `6.11.0+26.2` as 6.11.0.
         * Null when either has no number.
         */
        fun compareVersions(a: String, b: String): Int? {
            fun parse(v: String) = numbers.find(mcTag.replace(v.substringBefore('+'), ""))
                ?.value?.split('.')?.map { it.toBigInteger() }
            val x = parse(a) ?: return null
            val y = parse(b) ?: return null
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = (x.getOrNull(i) ?: 0.toBigInteger()).compareTo(y.getOrNull(i) ?: 0.toBigInteger())
                if (c != 0) return c
            }
            return 0
        }

        private fun normalize(v: String) = v.trim().removePrefix("v").removePrefix("V").lowercase()
    }
}
