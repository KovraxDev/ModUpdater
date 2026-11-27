package dev.kovrax.modupdater.core.check

import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.identify.IdentifiedMod
import dev.kovrax.modupdater.core.instance.Instance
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
}

data class ModCheck(
    val mod: ModFile,
    val status: CheckStatus,
    /** The newest fitting version, from the first source in GitHub → Modrinth order that had one. */
    val latest: ModVersion? = null,
    val errors: List<SourceError> = emptyList(),
    /** The channel this mod was checked on (global default or its override). */
    val channel: Channel = Channel.STABLE,
) {
    val currentVersion: String get() = mod.metadata.version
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
 * GitHub → Modrinth (CurseForge is check-only and not wired yet). A failing source falls
 * through to the next one. Mods whose jar Modrinth matched by hash are checked in one
 * batched request.
 */
class UpdateChecker(
    private val github: UpdateSource?,
    private val modrinth: ModrinthSource?,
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
                Identification.Unknown -> ModCheck(identified.mod, CheckStatus.UNKNOWN, channel = ch)
                is Identification.Identified -> {
                    val batch = batches[ch] ?: Batch(emptyMap(), null)
                    checkOne(identified.mod, id, queries.getValue(ch), batch.byHash, batch.error).copy(channel = ch)
                }
            }
        }
        return CheckReport(instance, channels.default, checks)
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

        // A source's newest fit can be *older* than what's installed (e.g. GitHub's last 26.1 build
        // when the jar came from Modrinth) — never offer a downgrade; try the next source instead.
        // A GitHub jar whose name/tag carries no MC version can't be trusted to fit (Odin ships
        // `Odin-0.4.1.jar` for 26.3 only), so it's used only when Modrinth has nothing.
        var unverified: ModVersion? = null
        suspend fun fromGitHub(): ModVersion? = ask(github, id.sources.github)
            ?.let { if (it.gameVersions.isEmpty() && id.sources.modrinth != null) null.also { _ -> unverified = it } else it }

        var sawOlder = false
        for (candidate in listOf(suspend { fromGitHub() }, suspend { fromModrinth() }, suspend { unverified })) {
            val latest = candidate() ?: continue
            if (isSameVersion(mod, id.modrinthVersion, latest)) return ModCheck(mod, CheckStatus.UP_TO_DATE, latest, errors)
            if (isOlder(mod, id.modrinthVersion, latest)) {
                sawOlder = true
                continue
            }
            return ModCheck(mod, CheckStatus.UPDATE_AVAILABLE, latest, errors)
        }
        val status = when {
            sawOlder -> CheckStatus.UP_TO_DATE
            answered -> CheckStatus.NO_COMPATIBLE_VERSION
            else -> CheckStatus.FAILED
        }
        return ModCheck(mod, status, if (sawOlder) id.modrinthVersion else null, errors)
    }

    internal companion object {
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
