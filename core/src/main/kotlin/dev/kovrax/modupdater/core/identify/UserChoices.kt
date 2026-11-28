package dev.kovrax.modupdater.core.identify

import dev.kovrax.modupdater.core.AppPaths
import dev.kovrax.modupdater.core.CoreJson
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * What the user decided for mods with no fitting version (`docs/flows/update-check.md`):
 * - **links**: sources pasted by hand (mod id → [ModSources]); they win over every other step;
 * - **kept**: "keep this jar" for one mod id + installed version on one MC version — the row stops
 *   warning until a different version is installed or the instance moves to another MC version.
 *
 * Saved to [file] (one JSON, written atomically) after every change; null = memory only.
 * A broken file is ignored (see [loadProblem]) and overwritten on the next change.
 */
class UserChoices(private val file: Path? = AppPaths.localData().resolve(FILE_NAME)) : UserLinks {
    private val links = linkedMapOf<String, ModSources>()
    private val kept = mutableSetOf<Kept>()

    /** Why [file] couldn't be read, if it couldn't. */
    var loadProblem: String? = null
        private set

    data class Kept(val modId: String, val version: String, val minecraft: String)

    init {
        load()
    }

    @Synchronized
    override fun find(modId: String): ModSources? = links[modId]

    @Synchronized
    fun isLinked(modId: String): Boolean = modId in links

    @Synchronized
    fun link(modId: String, sources: ModSources) {
        require(!sources.isEmpty) { "empty link" }
        links[modId] = sources
        save()
    }

    @Synchronized
    fun unlink(modId: String) {
        if (links.remove(modId) != null) save()
    }

    @Synchronized
    fun isKept(modId: String, version: String, minecraft: String): Boolean = Kept(modId, version, minecraft) in kept

    @Synchronized
    fun keep(modId: String, version: String, minecraft: String) {
        // One choice per mod + MC version: keeping a newer jar replaces the old choice.
        kept.removeAll { it.modId == modId && it.minecraft == minecraft }
        kept += Kept(modId, version, minecraft)
        save()
    }

    @Synchronized
    fun unkeep(modId: String, minecraft: String) {
        if (kept.removeAll { it.modId == modId && it.minecraft == minecraft }) save()
    }

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        try {
            val dto = CoreJson.decodeFromString(ChoicesDto.serializer(), f.readText())
            if (dto.schema > SCHEMA) {
                loadProblem = "${f.fileName} is from a newer app version (schema ${dto.schema})"
                return
            }
            dto.links.forEach { (id, l) ->
                val s = ModSources(github = l.github, modrinth = l.modrinth)
                if (!s.isEmpty) links[id] = s
            }
            dto.kept.forEach { kept += Kept(it.modId, it.version, it.minecraft) }
        } catch (e: Exception) {
            loadProblem = "${f.fileName} can't be read: ${e.message ?: e::class.simpleName}"
        }
    }

    private fun save() {
        val f = file ?: return
        val dto = ChoicesDto(
            schema = SCHEMA,
            links = links.mapValues { (_, s) -> LinkDto(s.github, s.modrinth) },
            kept = kept.sortedWith(compareBy({ it.modId }, { it.minecraft })).map { KeptDto(it.modId, it.version, it.minecraft) },
        )
        Files.createDirectories(f.toAbsolutePath().parent)
        val tmp = f.resolveSibling(f.fileName.toString() + ".tmp")
        tmp.writeText(CoreJson.encodeToString(ChoicesDto.serializer(), dto))
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        loadProblem = null
    }

    companion object {
        const val FILE_NAME = "user-choices.json"
        const val SCHEMA = 1
    }
}

@Serializable
private data class ChoicesDto(
    val schema: Int = 1,
    val links: Map<String, LinkDto> = emptyMap(),
    val kept: List<KeptDto> = emptyList(),
)

@Serializable
private data class LinkDto(val github: String? = null, val modrinth: String? = null)

@Serializable
private data class KeptDto(val modId: String, val version: String, val minecraft: String)
