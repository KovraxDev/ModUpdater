package dev.kovrax.modupdater.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Lenient JSON for files written by mods and launchers: comments, trailing commas, BOM, unknown keys. */
@OptIn(ExperimentalSerializationApi::class)
internal val CoreJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    allowTrailingComma = true
    allowComments = true
}

internal fun parseJsonObject(text: String): JsonObject =
    CoreJson.parseToJsonElement(text.removePrefix("﻿")) as? JsonObject
        ?: error("top level is not an object")

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonElement.asObject(): JsonObject? = this as? JsonObject
