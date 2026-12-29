package cn.anitabi.navigator.data.network.web

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

internal fun JsonElement?.record(): JsonObject = this as? JsonObject ?: changed()
internal fun JsonElement?.array(): JsonArray = this as? JsonArray ?: changed()
internal fun JsonElement?.entriesOrEmpty(): List<JsonElement> = (this as? JsonArray).orEmpty()
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonElement?.value(): String? = (this as? JsonPrimitive)?.takeUnless { it == JsonNull }?.content
internal fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
internal fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
internal fun JsonElement?.amount(): Double = number()?.takeIf { it >= 0.0 } ?: changed()

private val spaces = Regex("\\s+")
private val markup = Regex("<[^>]*>|&nbsp;", RegexOption.IGNORE_CASE)
private val unsafe = Regex("[\\x00-\\x1f\\x7f\\u202a-\\u202e\\u2066-\\u2069]")

internal fun String?.mapLabel(max: Int = 256): String? = this?.takeIf { it.length <= max * 8 }
    ?.replace(markup, " ")?.replace(spaces, " ")?.trim()
    ?.takeIf { it.length in 1..max && !unsafe.containsMatchIn(it) }
