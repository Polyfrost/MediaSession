package org.polyfrost.mediasession.internal.json

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

internal fun JsonObject.string(name: String): String? = primitive(name)?.asString?.takeIf { it.isNotBlank() }

internal fun JsonObject.number(name: String): Double? = string(name)?.toDoubleOrNull()?.takeIf { it.isFinite() }

internal fun JsonObject.long(name: String): Long? = string(name)?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }

internal fun JsonObject.flag(name: String): Boolean = primitive(name)?.asString.let { it == "true" || it == "1" }

internal fun JsonObject.child(name: String): JsonObject? = get(name)?.takeIf { it.isJsonObject }?.asJsonObject

internal fun JsonObject.objects(name: String): List<JsonObject> =
    get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.filter { it.isJsonObject }?.map { it.asJsonObject }.orEmpty()

internal fun JsonObject.strings(name: String): List<String> =
    get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.filter { it.isJsonPrimitive }?.map { it.asString }.orEmpty()

private fun JsonObject.primitive(name: String): JsonPrimitive? = get(name)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
