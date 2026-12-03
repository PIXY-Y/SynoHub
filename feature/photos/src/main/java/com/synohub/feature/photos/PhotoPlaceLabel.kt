package com.synohub.feature.photos

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Browse.Geocoding and Browse.Item.additional.address use different field names on DSM. */
internal data class PhotoPlaceLabel(val title: String, val context: String) {
    val full get() = listOf(title, context).filter(String::isNotEmpty).joinToString(" · ")
}

internal fun photoPlaceLabel(row: JsonObject): PhotoPlaceLabel {
    fun text(key: String) = (row[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
    val country = text("country")
    val levels = listOf("third_level", "village", "town", "district", "second_level", "city",
        "county", "first_level", "state").map(::text).filter(String::isNotEmpty)
    // Geocoding.name can already contain the formatted city and province; do not append it again.
    val names = (levels.ifEmpty { listOf(text("name")) } + country).filter(String::isNotEmpty)
        .distinctBy { it.lowercase() }
    return PhotoPlaceLabel(names.firstOrNull().orEmpty(), names.drop(1).joinToString(" · "))
}
