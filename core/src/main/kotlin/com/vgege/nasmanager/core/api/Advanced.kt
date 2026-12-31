package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.schemaField
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

@Serializable
data class CatalogApp(
    val name: String,
    val title: String = name,
    val description: String = "",
    val train: String = "stable",
    val categories: List<String> = emptyList(),
    val installed: Boolean = false,
    val recommended: Boolean = false,
    val home: String = "",
    @SerialName("latest_app_version") val version: String? = null,
    val healthy: Boolean = true,
)

/** @param groups of questions, each with its title. */
class AppForm(val version: String, val shownVersion: String, val groups: List<Pair<String, List<Field>>>) {
    val fields get() = groups.flatMap { it.second }
}

/** A part of the API, such as `cronjob`. */
data class ApiService(val name: String, val kind: Kind, val description: String) {
    /** Whether it keeps a list of things, some settings, or none of both. */
    enum class Kind { LIST, SETTINGS, OTHER }
}

class ApiMethod(
    val name: String,
    val description: String,
    val parameters: List<Field>,
    val job: Boolean,
    /** It needs a file sent or received, which is not done through this connection. */
    val withFile: Boolean,
) {
    val action get() = name.substringAfterLast('.')

    /** Known to change nothing. When in doubt, it is not. */
    val reads get() = !job && (action in READERS || action.endsWith("_choices"))

    /** Gives a list of things that can be filtered, as almost every `query` does. */
    val lists get() = action == "query" && parameters.firstOrNull()?.name?.contains("filters") == true

    private companion object {
        val READERS = setOf("query", "config", "get_instance", "choices")
    }
}

internal fun apiMethod(name: String, method: JsonObject): ApiMethod {
    fun flag(key: String) = (method[key] as? JsonPrimitive)?.booleanOrNull == true
    return ApiMethod(
        name = name,
        description = (method["description"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim(),
        parameters = (method["accepts"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map(::schemaField),
        job = flag("job"),
        withFile = flag("downloadable") || flag("uploadable"),
    )
}
