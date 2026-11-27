package dev.kovrax.modupdater.core.source

import dev.kovrax.modupdater.core.instance.ModLoader

/**
 * Picks the right jar from a GitHub release, which often holds several (per MC version,
 * per loader, sources/dev jars). Works only from file names, tag and title. It's a best guess.
 */
internal object AssetPicker {
    data class Pick(val index: Int, val gameVersions: List<String>, val loaders: List<String>)

    private val skippedSuffixes = listOf("-sources", "-dev", "-javadoc")
    private val loaderTokens = setOf("fabric", "quilt", "forge", "neoforge")

    /**
     * MC versions we care about: 1.14–1.29 (optional patch or `.x`) and the new 26.x+ scheme.
     * Not preceded by a digit or dot, so `2.1.21.5` doesn't count.
     */
    private val mcVersion = Regex(
        """(?<![0-9.])(1\.(?:1[4-9]|2[0-9])(?:\.(?:[0-9]{1,2}|x))?|(?:2[6-9]|3[0-9])\.[0-9]{1,2}(?:\.(?:[0-9]{1,2}|x))?)(?![0-9])""",
    )

    fun acceptedLoaders(loader: ModLoader): Set<String>? = when (loader) {
        ModLoader.FABRIC -> setOf("fabric")
        ModLoader.QUILT -> setOf("quilt", "fabric")
        ModLoader.FORGE -> setOf("forge")
        ModLoader.NEOFORGE -> setOf("neoforge")
        ModLoader.NONE, ModLoader.UNKNOWN -> null
    }

    /** Index of the best asset for [minecraftVersion] and [accepted] loaders, or null if none fits. */
    fun pick(
        assetNames: List<String>,
        releaseText: String,
        minecraftVersion: String,
        accepted: Set<String>,
    ): Pick? {
        val releaseVersions = versionsIn(releaseText)
        return assetNames.withIndex()
            .mapNotNull { (index, name) ->
                val lower = name.lowercase()
                if (!lower.endsWith(".jar")) return@mapNotNull null
                val stem = lower.removeSuffix(".jar")
                if (skippedSuffixes.any { stem.endsWith(it) || stem.contains("$it-") || stem.contains("$it+") }) {
                    return@mapNotNull null
                }
                val loaders = stem.split(Regex("[^a-z0-9]+")).filter { it in loaderTokens }.distinct()
                if (loaders.isNotEmpty() && loaders.none { it in accepted }) return@mapNotNull null

                val versions = versionsIn(stem).ifEmpty { releaseVersions }
                val score = if (versions.isEmpty()) 0 else versions.maxOf { fit(it, minecraftVersion) }
                if (versions.isNotEmpty() && score < 0) return@mapNotNull null
                Scored(Pick(index, versions, loaders), score, loaders.isNotEmpty(), name.length)
            }
            .maxWithOrNull(
                compareBy<Scored> { it.score }
                    .thenBy { it.namesLoader }
                    .thenByDescending { it.nameLength },
            )
            ?.pick
    }

    private data class Scored(val pick: Pick, val score: Int, val namesLoader: Boolean, val nameLength: Int)

    internal fun versionsIn(text: String): List<String> =
        mcVersion.findAll(text.lowercase()).map { it.value }.distinct().toList()

    /** 3 exact, 2 `1.21.x` wildcard, 1 same minor without patch (`1.21` for `1.21.5`), -1 no fit. */
    internal fun fit(found: String, wanted: String): Int {
        val w = wanted.lowercase()
        return when {
            found == w -> 3
            found.endsWith(".x") && (w == found.removeSuffix(".x") || w.startsWith(found.removeSuffix("x"))) -> 2
            found.count { it == '.' } == 1 && w.startsWith("$found.") -> 1
            else -> -1
        }
    }
}
