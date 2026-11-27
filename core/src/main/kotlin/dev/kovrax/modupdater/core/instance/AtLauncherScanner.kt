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
 * ATLauncher: the Windows installer puts it in `%APPDATA%/ATLauncher`; portable copies live
 * wherever the exe is (use "Add folder").
 *
 * Instances are `<root>/instances/<dir>/`, which is also the game folder. `instance.json` has
 * `id` (Minecraft version) and `launcher { name, loaderVersion { type: "Fabric", version } }`.
 */
class AtLauncherScanner(private val root: Path) : LauncherScanner {

    override fun scan(): ScanResult {
        val instancesDir = root.resolve("instances")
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
        val launcher = json.obj("launcher")
        val loader = launcher?.obj("loaderVersion")
        return Instance(
            launcher = Launcher.ATLAUNCHER,
            name = launcher?.string("name")?.takeIf { it.isNotBlank() } ?: dir.name,
            gameDir = dir,
            modsDir = dir.resolve("mods"),
            minecraftVersion = json.string("id"),
            loader = if (loader == null) ModLoader.NONE else ModLoader.fromName(loader.string("type")),
            loaderVersion = loader?.string("version"),
        )
    }

    private companion object {
        const val FILE = "instance.json"
    }
}
