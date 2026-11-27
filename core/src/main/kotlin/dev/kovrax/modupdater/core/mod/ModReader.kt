package dev.kovrax.modupdater.core.mod

import dev.kovrax.modupdater.core.parseJsonObject
import dev.kovrax.modupdater.core.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** Reads `fabric.mod.json` and hashes from mod jars. Never modifies files. */
object ModReader {
    private const val METADATA_FILE = "fabric.mod.json"

    /** Reads every `*.jar` directly inside [modsDir], sorted by file name. Missing folder → empty list. */
    fun readFolder(modsDir: Path): List<ModReadResult> {
        if (!Files.isDirectory(modsDir)) return emptyList()
        return modsDir.listDirectoryEntries()
            .filter { it.isRegularFile() && it.extension.equals("jar", ignoreCase = true) }
            .sortedBy { it.name.lowercase() }
            .map(::read)
    }

    fun read(jar: Path): ModReadResult {
        val text = try {
            ZipFile(jar.toFile()).use { zip ->
                val entry = zip.getEntry(METADATA_FILE) ?: return ModReadResult.NotFabricMod(jar)
                zip.getInputStream(entry).use { it.readBytes().decodeToString() }
            }
        } catch (e: ZipException) {
            return ModReadResult.Failed(jar, "Not a valid jar: ${e.message}")
        } catch (e: IOException) {
            return ModReadResult.Failed(jar, "Couldn't read file: ${e.message}")
        }

        val metadata = parseMetadata(text).getOrElse {
            return ModReadResult.Failed(jar, "Bad $METADATA_FILE: ${it.message}")
        }

        return try {
            ModReadResult.Success(ModFile(jar, metadata, Hashing.of(jar), Files.size(jar)))
        } catch (e: IOException) {
            ModReadResult.Failed(jar, "Couldn't hash file: ${e.message}")
        }
    }

    internal fun parseMetadata(text: String): Result<FabricModMetadata> = runCatching {
        val root = parseJsonObject(text)
        val id = root.string("id")?.takeIf { it.isNotBlank() } ?: error("missing \"id\"")
        val contact = root["contact"] as? JsonObject
        FabricModMetadata(
            id = id,
            version = root.string("version") ?: error("missing \"version\""),
            name = root.string("name"),
            description = root.string("description"),
            authors = (root["authors"] as? JsonArray).orEmpty().mapNotNull(::personName),
            homepage = contact?.string("homepage"),
            sources = contact?.string("sources"),
            issues = contact?.string("issues"),
            depends = root.versionMap("depends"),
            breaks = root.versionMap("breaks"),
            icon = iconPath(root["icon"]),
        )
    }

    /**
     * Reads the icon bytes at [iconPath] inside [jar]. Null when missing, unreadable or larger
     * than [maxBytes] — an icon is never worth failing over.
     */
    fun readIcon(jar: Path, iconPath: String, maxBytes: Int = 1 shl 20): ByteArray? = try {
        ZipFile(jar.toFile()).use { zip ->
            val entry = zip.getEntry(iconPath.removePrefix("/")) ?: return null
            if (entry.size > maxBytes) return null
            zip.getInputStream(entry).use { it.readNBytes(maxBytes + 1) }.takeIf { it.size <= maxBytes }
        }
    } catch (e: IOException) {
        null
    }

    /**
     * `"icon": "assets/x/icon.png"` or `{ "16": "...", "128": "..." }` (size → path).
     * From a map, picks the smallest size ≥ [ICON_SIZE], else the largest.
     */
    internal fun iconPath(element: JsonElement?): String? = when (element) {
        is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonObject -> {
            val bySize = element.mapNotNull { (k, v) ->
                val size = k.toIntOrNull() ?: return@mapNotNull null
                val path = (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                size to path
            }.sortedBy { it.first }
            (bySize.firstOrNull { it.first >= ICON_SIZE } ?: bySize.lastOrNull())?.second
        }
        else -> null
    }

    /** Icon size the UI asks for (rows show 40 dp icons; 64 px stays sharp at 150 % scaling). */
    private const val ICON_SIZE = 64

    /** Authors are either `"Name"` or `{ "name": "Name", ... }`. */
    private fun personName(element: JsonElement): String? = when (element) {
        is JsonPrimitive -> element.contentOrNull
        is JsonObject -> element.string("name")
        else -> null
    }

    /** `"depends": { "x": ">=1.0" }` or `{ "x": [">=1.0", "<2"] }` → id to list of ranges. */
    private fun JsonObject.versionMap(key: String): Map<String, List<String>> {
        val obj = this[key] as? JsonObject ?: return emptyMap()
        return obj.mapValues { (_, v) ->
            when (v) {
                is JsonPrimitive -> listOfNotNull(v.contentOrNull)
                is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                else -> emptyList()
            }
        }
    }
}
