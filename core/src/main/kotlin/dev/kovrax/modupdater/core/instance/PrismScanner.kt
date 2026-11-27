package dev.kovrax.modupdater.core.instance

import dev.kovrax.modupdater.core.array
import dev.kovrax.modupdater.core.asObject
import dev.kovrax.modupdater.core.parseJsonObject
import dev.kovrax.modupdater.core.string
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.readText

/**
 * Prism Launcher: `%APPDATA%/PrismLauncher`. MultiMC uses the same layout, so this can be reused for it.
 *
 * Instances live in `instances/` (or `InstanceDir` from `prismlauncher.cfg`). Each has
 * `instance.cfg` (`name=`), `mmc-pack.json` (components with versions) and a game folder:
 * `.minecraft/` if it exists, else `minecraft/` (same rule as Prism).
 */
class PrismScanner(
    private val root: Path,
    private val launcher: Launcher = Launcher.PRISM,
    private val configFileName: String = "prismlauncher.cfg",
) : LauncherScanner {

    override fun scan(): ScanResult {
        val instancesDir = instancesDir()
        if (!instancesDir.isDirectory()) return ScanResult.EMPTY
        val problems = mutableListOf<ScanProblem>()

        val instances = instancesDir.listDirectoryEntries()
            .filter { it.isDirectory() && it.resolve("instance.cfg").exists() }
            .sortedBy { it.name.lowercase() }
            .mapNotNull { dir ->
                runCatching { readInstance(dir, problems) }.getOrElse {
                    problems += ScanProblem(dir, "Couldn't read instance: ${it.message}")
                    null
                }
            }
        return ScanResult(instances, problems)
    }

    private fun instancesDir(): Path {
        val cfg = root.resolve(configFileName)
        val custom = if (cfg.exists()) runCatching { readIni(cfg)["InstanceDir"] }.getOrNull() else null
        return custom?.takeIf { it.isNotBlank() }?.let { root.resolve(it) } ?: root.resolve("instances")
    }

    private fun readInstance(dir: Path, problems: MutableList<ScanProblem>): Instance {
        val cfg = readIni(dir.resolve("instance.cfg"))
        val gameDir = dir.resolve(".minecraft").takeIf { it.isDirectory() } ?: dir.resolve("minecraft")

        val packFile = dir.resolve("mmc-pack.json")
        val components: Map<String, String?> = if (packFile.exists()) {
            runCatching {
                parseJsonObject(packFile.readText()).array("components").orEmpty()
                    .mapNotNull { it.asObject() }
                    .mapNotNull { c -> c.string("uid")?.let { uid -> uid to c.string("version") } }
                    .toMap()
            }.getOrElse {
                problems += ScanProblem(packFile, "Couldn't read mmc-pack.json: ${it.message}")
                emptyMap()
            }
        } else {
            emptyMap()
        }

        val loaderEntry = LOADER_UIDS.firstOrNull { (uid, _) -> uid in components }
        return Instance(
            launcher = launcher,
            name = cfg["name"]?.takeIf { it.isNotBlank() } ?: dir.name,
            gameDir = gameDir,
            modsDir = gameDir.resolve("mods"),
            minecraftVersion = components["net.minecraft"],
            loader = when {
                loaderEntry != null -> loaderEntry.second
                components.isEmpty() -> ModLoader.UNKNOWN
                else -> ModLoader.NONE
            },
            loaderVersion = loaderEntry?.let { components[it.first] },
        )
    }

    private companion object {
        val LOADER_UIDS = listOf(
            "net.fabricmc.fabric-loader" to ModLoader.FABRIC,
            "org.quiltmc.quilt-loader" to ModLoader.QUILT,
            "net.neoforged" to ModLoader.NEOFORGE,
            "net.minecraftforge" to ModLoader.FORGE,
        )

        /** Qt-style INI: `key=value` lines; `[sections]` and `#`/`;` comments ignored; quotes stripped. */
        fun readIni(file: Path): Map<String, String> = file.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it[0] !in "[#;" && '=' in it }
            .associate { line ->
                line.substringBefore('=').trim() to line.substringAfter('=').trim().removeSurrounding("\"")
            }
    }
}
