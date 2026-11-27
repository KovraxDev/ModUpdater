package dev.kovrax.modupdater.core.instance

import dev.kovrax.modupdater.core.obj
import dev.kovrax.modupdater.core.parseJsonObject
import dev.kovrax.modupdater.core.string
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * CurseForge app: `%USERPROFILE%/curseforge/minecraft/Instances/<name>/` by default. The modding
 * folder can be moved in the app's settings; that location isn't read yet (use "Add folder").
 *
 * Each instance folder is the game folder and holds `minecraftinstance.json`:
 * `name`, `gameVersion`, `baseModLoader { name: "fabric-0.16.10-1.21.4", forgeVersion, minecraftVersion }`.
 * `baseModLoader` is null for vanilla instances. `forgeVersion` holds the loader version for every loader.
 */
class CurseForgeScanner(private val instancesDir: Path) : LauncherScanner {

    override fun scan(): ScanResult {
        if (!instancesDir.isDirectory()) return ScanResult.EMPTY
        val problems = mutableListOf<ScanProblem>()
        val instances = instancesDir.listDirectoryEntries()
            .filter { it.isDirectory() && it.resolve(FILE).exists() }
            .sortedBy { it.name.lowercase() }
            .mapNotNull { dir ->
                runCatching { readInstance(dir) }.getOrElse {
                    problems += ScanProblem(dir.resolve(FILE), "Couldn't read $FILE: ${it.message}")
                    null
                }
            }
        return ScanResult(instances, problems)
    }

    private fun readInstance(dir: Path): Instance {
        val json = parseJsonObject(dir.resolve(FILE).readText())
        val base = json.obj("baseModLoader")
        val loaderName = base?.string("name")
        return Instance(
            launcher = Launcher.CURSEFORGE,
            name = json.string("name")?.takeIf { it.isNotBlank() } ?: dir.name,
            gameDir = dir,
            modsDir = dir.resolve("mods"),
            minecraftVersion = base?.string("minecraftVersion")?.takeIf { it.isNotBlank() } ?: json.string("gameVersion"),
            loader = if (base == null) ModLoader.NONE else ModLoader.fromName(loaderName?.substringBefore('-')),
            loaderVersion = base?.string("forgeVersion")?.takeIf { it.isNotBlank() },
        )
    }

    private companion object {
        const val FILE = "minecraftinstance.json"
    }
}
