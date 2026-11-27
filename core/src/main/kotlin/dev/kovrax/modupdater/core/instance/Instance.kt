package dev.kovrax.modupdater.core.instance

import java.nio.file.Path

enum class Launcher(val displayName: String) {
    VANILLA("Minecraft Launcher"),
    PRISM("Prism Launcher"),
}

enum class ModLoader { FABRIC, QUILT, FORGE, NEOFORGE, NONE, UNKNOWN }

/** One launcher profile with its own game folder and `mods` folder. */
data class Instance(
    val launcher: Launcher,
    val name: String,
    val gameDir: Path,
    val modsDir: Path,
    /** Null when the launcher doesn't say (e.g. vanilla folder with no Fabric profile). */
    val minecraftVersion: String?,
    val loader: ModLoader,
    val loaderVersion: String?,
)

/** Something that couldn't be read. Scanning carries on; the UI decides whether to show it. */
data class ScanProblem(val path: Path, val reason: String)

data class ScanResult(val instances: List<Instance>, val problems: List<ScanProblem> = emptyList()) {
    operator fun plus(other: ScanResult) = ScanResult(instances + other.instances, problems + other.problems)

    companion object {
        val EMPTY = ScanResult(emptyList())
    }
}

/** Finds the instances of one launcher. Must never modify anything on disk. */
interface LauncherScanner {
    fun scan(): ScanResult
}
