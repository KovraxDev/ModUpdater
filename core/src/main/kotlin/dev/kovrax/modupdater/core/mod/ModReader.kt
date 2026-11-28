package dev.kovrax.modupdater.core.mod

import dev.kovrax.modupdater.core.parseJsonObject
import dev.kovrax.modupdater.core.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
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
        val metadata = try {
            ZipFile(jar.toFile()).use { zip ->
                val entry = zip.getEntry(METADATA_FILE) ?: return ModReadResult.NotFabricMod(jar)
                val text = zip.getInputStream(entry).use { it.readBytes().decodeToString() }
                val parsed = parseMetadata(text).getOrElse {
                    return ModReadResult.Failed(jar, "Bad $METADATA_FILE: ${it.message}")
                }
                val nested = parsed.jars.flatMap { path ->
                    val nestedEntry = zip.getEntry(path.removePrefix("/")) ?: return@flatMap emptyList()
                    // A broken nested jar never fails the outer one — conflict checks just know less.
                    try {
                        zip.getInputStream(nestedEntry).use { readNested(it, depth = 1) }
                    } catch (e: IOException) {
                        emptyList()
                    }
                }
                parsed.copy(nested = nested)
            }
        } catch (e: ZipException) {
            return ModReadResult.Failed(jar, "Not a valid jar: ${e.message}")
        } catch (e: IOException) {
            return ModReadResult.Failed(jar, "Couldn't read file: ${e.message}")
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
            provides = (root["provides"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) },
            conflicts = root.versionMap("conflicts"),
            jars = (root["jars"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.string("file")?.takeIf(String::isNotBlank) },
        )
    }

    /** Deepest jar-in-jar level read; real mods rarely go past 2. */
    private const val MAX_NESTING = 4

    /** Cap on one nested jar's size held in memory — bundled libraries are small. */
    private const val MAX_NESTED_BYTES = 64 shl 20

    /**
     * Reads the jar in [input] (a jar-in-jar stream) and the jars it bundles. Non-Fabric or broken
     * nested jars give nothing.
     */
    private fun readNested(input: InputStream, depth: Int): List<NestedMod> {
        if (depth > MAX_NESTING) return emptyList()
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(input).use { zin ->
            var total = 0L
            while (true) {
                val e = zin.nextEntry ?: break
                val keep = e.name == METADATA_FILE || e.name.endsWith(".jar", ignoreCase = true)
                if (!keep || e.isDirectory) continue
                val bytes = zin.readNBytes(MAX_NESTED_BYTES + 1)
                if (bytes.size > MAX_NESTED_BYTES) continue
                total += bytes.size
                if (total > MAX_NESTED_BYTES) break
                entries[e.name] = bytes
            }
        }
        val meta = entries[METADATA_FILE]?.let { parseMetadata(it.decodeToString()).getOrNull() }
            ?: return emptyList()
        val self = NestedMod(meta.id, meta.version, meta.provides)
        val inner = meta.jars.flatMap { path ->
            val bytes = entries[path.removePrefix("/")] ?: return@flatMap emptyList()
            try {
                readNested(ByteArrayInputStream(bytes), depth + 1)
            } catch (e: IOException) {
                emptyList()
            }
        }
        return listOf(self) + inner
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
