package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.schemaField
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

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
    @SerialName("icon_url") private val picture: String? = null,
) {
    /** Where its picture is, outside of the NAS. */
    val icon get() = picture?.takeIf(::safe)
}

private fun safe(address: String) = address.startsWith("https://")

/**
 * What one may want to know of an app before installing it.
 *
 * @param about a fragment of HTML.
 * @param risks what it may be given that others are not, by its key, each with its name in English.
 * @param updated when its entry in the catalog last changed.
 */
data class CatalogDetails(
    val about: String,
    val screenshots: List<String>,
    val tags: List<String>,
    val risks: Map<String, String>,
    val asRoot: Boolean,
    val home: String?,
    val changes: String?,
    val sources: List<String>,
    val updated: Long?,
)

internal fun catalogDetails(entry: JsonObject): CatalogDetails {
    fun JsonObject.list(key: String) = (this[key] as? JsonArray).orEmpty()
    fun JsonObject.texts(key: String) = list(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    fun JsonObject.objects(key: String) = list(key).mapNotNull { it as? JsonObject }
    val latest = entry.child("versions")?.let { it.child(entry.text("latest_version").orEmpty()) ?: it.values.firstOrNull() as? JsonObject }
    val inside = latest?.child("app_metadata") ?: JsonObject(emptyMap())
    // Those that are not in the entry itself may be in its latest version.
    fun objects(key: String) = entry.objects(key).ifEmpty { inside.objects(key) }
    val home = entry.text("home")?.takeIf(::safe)
    return CatalogDetails(
        // The warnings are told on their own, and the name is already above.
        about = entry.text("app_readme").orEmpty().replace(WARNINGS, "").replace(TITLE, "").trim(),
        screenshots = entry.texts("screenshots").filter(::safe),
        tags = entry.texts("tags").distinct(),
        risks = objects("risks").mapNotNull { risk -> risk.text("key")?.let { it to (risk.text("label") ?: it) } }.toMap(),
        asRoot = objects("run_as_context").any { (it["uid"] as? JsonPrimitive)?.intOrNull == 0 },
        home = home,
        changes = inside.text("changelog_url")?.takeIf(::safe),
        sources = entry.texts("sources").filter { safe(it) && it.trimEnd('/') != home?.trimEnd('/') }.distinct(),
        updated = entry["last_update"]?.let(::moment),
    )
}

private val WARNINGS = Regex("<!-- x-readme:warnings:start -->.*?<!-- x-readme:warnings:end -->", RegexOption.DOT_MATCHES_ALL)
private val TITLE = Regex("^\\s*<h1>.*?</h1>", RegexOption.DOT_MATCHES_ALL)

/** A date as TrueNAS sends them or, in the catalog, as text without its zone. */
private fun moment(value: JsonElement): Long? {
    val inside = (value as? JsonObject)?.get("\$date") ?: value
    val text = (inside as? JsonPrimitive)?.contentOrNull ?: return null
    return text.toLongOrNull() ?: try {
        LocalDateTime.parse(text.take(19).replace(' ', 'T')).toInstant(ZoneOffset.UTC).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}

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
