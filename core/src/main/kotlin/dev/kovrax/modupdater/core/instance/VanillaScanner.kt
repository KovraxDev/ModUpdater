package dev.kovrax.modupdater.core.instance

import dev.kovrax.modupdater.core.array
import dev.kovrax.modupdater.core.asObject
import dev.kovrax.modupdater.core.obj
import dev.kovrax.modupdater.core.parseJsonObject
import dev.kovrax.modupdater.core.string
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.readText

/**
 * Official Minecraft Launcher (also the Microsoft Store one): `%APPDATA%/.minecraft`.
 *
 * Profiles live in `launcher_profiles.json`. Several profiles can share one game folder, so this
 * returns one instance per game folder that has a Fabric/Quilt profile or a `mods` folder; its
 * version comes from the most recently used modded profile pointing there.
 */
class VanillaScanner(private val root: Path) : LauncherScanner {

    private data class Profile(val name: String, val gameDir: Path, val versionId: String, val lastUsed: String)

    internal data class VersionInfo(val minecraftVersion: String?, val loader: ModLoader, val loaderVersion: String?) {
        val isModded get() = loader == ModLoader.FABRIC || loader == ModLoader.QUILT
    }

    override fun scan(): ScanResult {
        if (!root.isDirectory()) return ScanResult.EMPTY
        val problems = mutableListOf<ScanProblem>()
        val profilesFile = root.resolve("launcher_profiles.json")

        val profiles = if (profilesFile.exists()) {
            runCatching { readProfiles(profilesFile) }.getOrElse {
                problems += ScanProblem(profilesFile, "Couldn't read launcher profiles: ${it.message}")
                emptyList()
            }
        } else {
            emptyList()
        }

        val defaultDir = root.normalize()
        val moddedByDir = profiles
            .map { it to resolveVersion(it.versionId) }
            .filter { (_, v) -> v.isModded }
            .groupBy { (p, _) -> p.gameDir.normalize() }

        val dirs = buildList {
            addAll(moddedByDir.keys)
            if (defaultDir.resolve("mods").isDirectory()) add(defaultDir)
        }.distinct()

        val instances = dirs.map { dir ->
            val latest = moddedByDir[dir]?.maxByOrNull { (p, _) -> p.lastUsed }
            Instance(
                launcher = Launcher.VANILLA,
                name = when {
                    latest == null -> ".minecraft"
                    dir == defaultDir -> latest.first.name
                    else -> "${latest.first.name} (${dir.fileName})"
                },
                gameDir = dir,
                modsDir = dir.resolve("mods"),
                minecraftVersion = latest?.second?.minecraftVersion,
                loader = latest?.second?.loader ?: ModLoader.UNKNOWN,
                loaderVersion = latest?.second?.loaderVersion,
            )
        }
        return ScanResult(instances, problems)
    }

    private fun readProfiles(file: Path): List<Profile> {
        val profiles = parseJsonObject(file.readText()).obj("profiles") ?: return emptyList()
        return profiles.mapNotNull { (key, element) ->
            val p = element.asObject() ?: return@mapNotNull null
            val versionId = p.string("lastVersionId") ?: return@mapNotNull null
            Profile(
                name = p.string("name")?.takeIf { it.isNotBlank() } ?: versionId.ifBlank { key },
                gameDir = p.string("gameDir")?.takeIf { it.isNotBlank() }?.let { root.resolve(Path(it)) } ?: root,
                versionId = versionId,
                lastUsed = p.string("lastUsed").orEmpty(),
            )
        }
    }

    /**
     * Prefer `versions/<id>/<id>.json` (`inheritsFrom` + loader library); fall back to parsing ids
     * like `fabric-loader-0.20.1-26.2` when the json is missing or unreadable.
     */
    internal fun resolveVersion(versionId: String): VersionInfo {
        val fromJson = runCatching {
            val json = parseJsonObject(root.resolve("versions").resolve(versionId).resolve("$versionId.json").readText())
            val libs = json.array("libraries").orEmpty().mapNotNull { it.asObject()?.string("name") }
            LOADER_LIBRARIES.firstNotNullOfOrNull { (prefix, loader) ->
                libs.firstOrNull { it.startsWith(prefix) }
                    ?.let { VersionInfo(json.string("inheritsFrom"), loader, it.removePrefix(prefix)) }
            }
        }.getOrNull()
        if (fromJson != null) return fromJson

        for ((regex, loader) in ID_PATTERNS) {
            regex.matchEntire(versionId)?.let { return VersionInfo(it.groupValues[2], loader, it.groupValues[1]) }
        }
        return VersionInfo(null, ModLoader.NONE, null)
    }

    private companion object {
        val LOADER_LIBRARIES = listOf(
            "net.fabricmc:fabric-loader:" to ModLoader.FABRIC,
            "org.quiltmc:quilt-loader:" to ModLoader.QUILT,
        )
        val ID_PATTERNS = listOf(
            Regex("^fabric-loader-([^-]+)-(.+)$") to ModLoader.FABRIC,
            Regex("^quilt-loader-([^-]+)-(.+)$") to ModLoader.QUILT,
        )
    }
}
