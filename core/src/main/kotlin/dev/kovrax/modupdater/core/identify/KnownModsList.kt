package dev.kovrax.modupdater.core.identify

import dev.kovrax.modupdater.core.CoreJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Result of reading `known-mods.json`. [problems] lists entries that were skipped; the rest still load. */
sealed interface KnownModsLoad {
    data class Ok(val mods: List<KnownMod>, val problems: List<String> = emptyList()) : KnownModsLoad {
        val knownMods: KnownMods get() = KnownMods.of(mods)
    }

    /** The whole file is unusable (unreadable, not JSON, newer schema). */
    data class Failed(val reason: String) : KnownModsLoad
}

/**
 * Parses `known-mods.json` (repo root; a copy is bundled at `/known-mods.json` in core's resources).
 * Lenient: comments and trailing commas are fine, unknown keys are ignored, bad entries are skipped
 * with a problem instead of failing the whole list.
 */
object KnownModsList {
    const val SCHEMA = 1
    const val RESOURCE = "/known-mods.json"

    private val githubRepo = Regex("""^[A-Za-z0-9-]+/[A-Za-z0-9._-]+$""")

    fun parse(text: String): KnownModsLoad {
        val root = try {
            CoreJson.parseToJsonElement(text.removePrefix("﻿"))
        } catch (e: Exception) {
            return KnownModsLoad.Failed("not valid JSON: ${e.message}")
        }
        if (root !is JsonObject) return KnownModsLoad.Failed("top level is not an object")
        val schema = (root["schema"] as? JsonPrimitive)?.longOrNull
        if (schema != null && schema > SCHEMA) return KnownModsLoad.Failed("schema $schema is newer than $SCHEMA — update the app")
        val list = root["mods"] as? JsonArray ?: return KnownModsLoad.Failed("\"mods\" is missing or not an array")

        val problems = mutableListOf<String>()
        val mods = linkedMapOf<String, KnownMod>()
        list.forEachIndexed { i, element ->
            when (val entry = entry(element)) {
                is Entry.Bad -> problems += "mods[$i]: ${entry.reason}"
                is Entry.Good -> {
                    if (entry.mod.modId in mods) problems += "mods[$i]: duplicate modId \"${entry.mod.modId}\", kept the first"
                    else mods[entry.mod.modId] = entry.mod
                }
            }
        }
        return KnownModsLoad.Ok(mods.values.toList(), problems)
    }

    fun load(file: Path): KnownModsLoad = try {
        parse(Files.readString(file))
    } catch (e: IOException) {
        KnownModsLoad.Failed("can't read $file: ${e.message}")
    }

    /** The copy shipped inside the app — the fallback when the fetched list is missing or broken. */
    fun bundled(): KnownModsLoad {
        val stream = KnownModsList::class.java.getResourceAsStream(RESOURCE)
            ?: return KnownModsLoad.Failed("bundled $RESOURCE is missing")
        return stream.use { parse(it.readBytes().decodeToString()) }
    }

    private sealed interface Entry {
        data class Good(val mod: KnownMod) : Entry
        data class Bad(val reason: String) : Entry
    }

    private fun entry(element: JsonElement): Entry {
        if (element !is JsonObject) return Entry.Bad("not an object")
        val modId = string(element["modId"])?.takeIf { it.isNotBlank() } ?: return Entry.Bad("modId is missing")

        val github = string(element["github"])
        if (github != null && !githubRepo.matches(github)) return Entry.Bad("\"$modId\": github must be owner/repo, got \"$github\"")

        val curseforge = when (val cf = element["curseforge"]) {
            null, JsonNull -> null
            is JsonPrimitive -> cf.longOrNull ?: cf.content.toLongOrNull()
                ?: return Entry.Bad("\"$modId\": curseforge must be a number")
            else -> return Entry.Bad("\"$modId\": curseforge must be a number")
        }

        val sources = ModSources(github = github, modrinth = string(element["modrinth"]), curseforge = curseforge)
        if (sources.isEmpty) return Entry.Bad("\"$modId\": no sources")
        return Entry.Good(KnownMod(modId, string(element["name"]), sources))
    }

    private fun string(e: JsonElement?): String? =
        (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }
}
