package hoshi.card.internal

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/*
 * Manifests are read from JSON trees instead of @Serializable classes, so a host build does not
 * need the kotlinx-serialization compiler plugin to compile this library.
 */

internal val CardJson = Json { ignoreUnknownKeys = true }

internal fun parseObject(raw: String): JsonObject =
    CardJson.parseToJsonElement(raw) as? JsonObject ?: throw IllegalArgumentException("Expected a JSON object.")

internal fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.map { it as? JsonObject ?: throw IllegalArgumentException("Expected objects in $key.") }
        .orEmpty()

internal fun JsonObject.requireString(key: String): String =
    string(key) ?: throw IllegalArgumentException("Missing \"$key\".")

internal fun JsonObject.requireLong(key: String): Long =
    long(key) ?: throw IllegalArgumentException("Missing \"$key\".")

internal fun JsonObject.requireInt(key: String): Int =
    int(key) ?: throw IllegalArgumentException("Missing \"$key\".")
