package dev.kovrax.modupdater.core.conflict

import dev.kovrax.modupdater.core.mod.FabricModMetadata
import dev.kovrax.modupdater.core.mod.ModFile
import dev.kovrax.modupdater.core.mod.VersionRange

/** One mod jar as the conflict check sees it. [fileName] identifies it in messages. */
data class CheckedMod(val fileName: String, val metadata: FabricModMetadata) {
    companion object {
        fun of(mod: ModFile) = CheckedMod(mod.path.fileName.toString(), mod.metadata)
    }
}

enum class Severity {
    /** The game would crash or refuse to start. */
    BLOCKING,

    /** It starts, but a mod says it misbehaves. */
    WARNING,
}

/** A problem between mods in one folder. Values, never thrown. Flow: `docs/flows/conflict-check.md`. */
sealed interface Conflict {
    val severity: Severity

    /** File names of the top-level jars involved, the offending one first. */
    val files: List<String>

    /** One line for the UI / CLI. */
    val message: String

    /** Two or more top-level jars with the same mod id (or one provides the other's id). */
    data class Duplicate(val modId: String, override val files: List<String>) : Conflict {
        override val severity get() = Severity.BLOCKING
        override val message get() = "Two copies of $modId: ${files.joinToString(", ")}"
    }

    /** The jar's `depends.minecraft` excludes this instance. */
    data class WrongMinecraft(
        val file: String,
        val modName: String,
        val needs: String,
        val minecraft: String,
    ) : Conflict {
        override val severity get() = Severity.BLOCKING
        override val files get() = listOf(file)
        override val message get() = "$modName needs Minecraft $needs, not $minecraft"
    }

    /** Nothing in the folder (or the game/loader) provides a required mod id. */
    data class MissingDependency(
        val file: String,
        val modName: String,
        val dependency: String,
        val ranges: List<String>,
    ) : Conflict {
        override val severity get() = Severity.BLOCKING
        override val files get() = listOf(file)
        override val message get() = "$modName needs $dependency${rangeText(ranges)} — not installed"
    }

    /** The required mod is there, but no copy of it has a version the range allows. */
    data class WrongDependencyVersion(
        val file: String,
        val modName: String,
        val dependency: String,
        val ranges: List<String>,
        val found: List<String>,
    ) : Conflict {
        override val severity get() = Severity.BLOCKING
        override val files get() = listOf(file)
        override val message get() =
            "$modName needs $dependency${rangeText(ranges)} — found ${found.distinct().joinToString(", ")}"
    }

    /** A `breaks` (blocking) or `conflicts` (warning) entry matches an installed mod. */
    data class Incompatible(
        val file: String,
        val modName: String,
        val other: String,
        val otherVersion: String,
        val otherFile: String?,
        override val severity: Severity,
    ) : Conflict {
        override val files get() = listOfNotNull(file, otherFile?.takeIf { it != file })
        override val message get() = when (severity) {
            Severity.BLOCKING -> "$modName doesn't work with $other $otherVersion"
            Severity.WARNING -> "$modName may have problems with $other $otherVersion"
        }
    }

    private companion object {
        /** `" >=0.130.0"`, or nothing when any version will do. */
        fun rangeText(ranges: List<String>): String {
            val real = ranges.map { it.trim() }.filter { it.isNotEmpty() && it != "*" }
            return if (real.size < ranges.size || real.isEmpty()) "" else " " + real.joinToString(" or ")
        }
    }
}

/**
 * Finds duplicates, wrong Minecraft versions, missing or wrong-version dependencies, and
 * `breaks`/`conflicts` hits among [mods]. Pure: give it the installed folder, or the planned folder
 * after an update. Ranges or versions that can't be parsed are never reported.
 *
 * @param minecraft the instance's MC version; null skips `minecraft` checks.
 * @param fabricLoader the instance's Fabric loader version; null (unknown, or Quilt) skips `fabricloader` checks.
 */
object ConflictChecker {
    /**
     * Ids we can't check: the JVM, and `mixinextras`, which Fabric Loader (0.15+) bundles as a built-in
     * mod — its version isn't in any file we read, and the loader's copy wins when it's newest.
     */
    private val alwaysSkipped = setOf("java", "mixinextras")

    /** [file] is null for Minecraft and the loader. */
    private data class Provider(val version: String, val file: String?, val topLevel: Boolean)

    fun check(mods: List<CheckedMod>, minecraft: String?, fabricLoader: String?): List<Conflict> {
        val providers = HashMap<String, MutableList<Provider>>()
        fun add(id: String, p: Provider) {
            providers.getOrPut(id) { mutableListOf() }.add(p)
        }
        minecraft?.let { add("minecraft", Provider(it, null, topLevel = false)) }
        fabricLoader?.let { add("fabricloader", Provider(it, null, topLevel = false)) }
        for (mod in mods) {
            val m = mod.metadata
            (listOf(m.id) + m.provides).distinct().forEach { add(it, Provider(m.version, mod.fileName, topLevel = true)) }
            for (n in m.nested) {
                (listOf(n.id) + n.provides).distinct().forEach { add(it, Provider(n.version, mod.fileName, topLevel = false)) }
            }
        }
        val skipped = alwaysSkipped +
            (if (minecraft == null) setOf("minecraft") else emptySet()) +
            (if (fabricLoader == null) setOf("fabricloader") else emptySet())

        val out = mutableListOf<Conflict>()
        out += duplicates(providers)

        for (mod in mods) {
            val m = mod.metadata
            for ((dep, ranges) in m.depends) {
                if (dep in skipped) continue
                val found = providers[dep].orEmpty()
                if (dep == "minecraft") {
                    if (m.supportsMinecraft(minecraft!!) == false) {
                        out += Conflict.WrongMinecraft(mod.fileName, m.displayName, m.minecraftRequirement ?: ranges.joinToString(" or "), minecraft)
                    }
                    continue
                }
                if (found.isEmpty()) {
                    out += Conflict.MissingDependency(mod.fileName, m.displayName, dep, ranges)
                    continue
                }
                val results = found.map { VersionRange.matches(ranges, it.version) }
                if (results.none { it == true } && results.all { it == false }) {
                    out += Conflict.WrongDependencyVersion(mod.fileName, m.displayName, dep, ranges, found.map { it.version })
                }
            }
            out += incompatibilities(mod, m.breaks, providers, Severity.BLOCKING)
            out += incompatibilities(mod, m.conflicts, providers, Severity.WARNING)
        }
        return out.distinct().sortedBy { it.severity }
    }

    /** Same id in two different top-level jars; one report per set of files. */
    private fun duplicates(providers: Map<String, List<Provider>>): List<Conflict> {
        val seen = HashSet<Set<String>>()
        return providers.entries.sortedBy { it.key }.mapNotNull { (id, list) ->
            val files = list.filter { it.topLevel }.mapNotNull { it.file }.distinct()
            if (files.size < 2 || !seen.add(files.toSet())) null else Conflict.Duplicate(id, files.sorted())
        }
    }

    private fun incompatibilities(
        mod: CheckedMod,
        entries: Map<String, List<String>>,
        providers: Map<String, List<Provider>>,
        severity: Severity,
    ): List<Conflict> = entries.flatMap { (other, ranges) ->
        providers[other].orEmpty()
            .filter { it.file != mod.fileName } // a jar can't break what it bundles itself
            .filter { VersionRange.matches(ranges, it.version) == true }
            .map {
                Conflict.Incompatible(
                    file = mod.fileName,
                    modName = mod.metadata.displayName,
                    other = other,
                    otherVersion = it.version,
                    otherFile = it.file,
                    severity = severity,
                )
            }
            .distinctBy { it.otherVersion to it.otherFile }
    }
}
