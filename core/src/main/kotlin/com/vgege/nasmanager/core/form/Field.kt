package com.vgege.nasmanager.core.form

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

class Option(val value: JsonElement, val label: String)

/** Compares a field at the same level, as in `["type", "=", "host_path"]`. */
class Condition(val name: String, val operator: String, val value: JsonElement)

/**
 * Something to fill in, whether it comes from the API or from an app of the catalog.
 *
 * What is being filled in is kept as plain JSON, null being not set. Two things differ from what is sent: a number may
 * still be the text typed so far, and [FieldType.Json] is always the text. [load] and [clean] go from one to the other.
 */
class Field(
    val name: String,
    val label: String,
    val type: FieldType,
    val help: String = "",
    val required: Boolean = false,
    val default: JsonElement? = null,
    val nullable: Boolean = false,
    val hidden: Boolean = false,
    /** Cannot change once created. */
    val fixed: Boolean = false,
    val secret: Boolean = false,
    val showIf: List<Condition> = emptyList(),
)

sealed interface FieldType {
    class Text(
        val options: List<Option> = emptyList(),
        val length: IntRange = 0..Int.MAX_VALUE,
        val pattern: Regex? = null,
        val patternHelp: String? = null,
        val format: Format? = null,
        val multiline: Boolean = false,
        /** A folder or file of the NAS. */
        val path: Boolean = false,
        /** Of those, only files. */
        val file: Boolean = false,
        /** Takes numbers too, which are sent as such. */
        val orNumber: Boolean = false,
    ) : FieldType

    class Number(val whole: Boolean, val min: Double? = null, val max: Double? = null, val options: List<Option> = emptyList()) : FieldType
    data object Flag : FieldType
    class Group(val fields: List<Field>) : FieldType
    class Items(val item: Field, val size: IntRange = 0..Int.MAX_VALUE) : FieldType

    /** One of several shapes. Those with no name of their own have no label. */
    class OneOf(val variants: List<Field>) : FieldType
    class Fixed(val value: JsonElement) : FieldType

    /** What has no known shape is written by hand. */
    class Json(val shape: Shape = Shape.Any) : FieldType {
        enum class Shape { Any, Object, List }
    }
}

/** @param path of the field, such as `storage.data.type`. */
class Problem(val path: String, val field: Field, val reason: Reason)

/** What is wrong, for the app to say it in the language of the user. */
sealed interface Reason {
    data object Missing : Reason
    data object NotAnOption : Reason
    data object NotAVariant : Reason

    /** TrueNAS hides what it holds, so that it cannot be sent back. */
    data object Hidden : Reason
    data object Unclear : Reason
    class TooShort(val least: Int) : Reason
    class TooLong(val most: Int) : Reason

    /** @param help what it should be like, in the words of whoever made the field. */
    class Malformed(val format: Format?, val help: String?) : Reason
    data object NotANumber : Reason
    data object NotWhole : Reason
    class TooLow(val least: String) : Reason
    class TooHigh(val most: String) : Reason
    class TooFew(val least: Int) : Reason
    class TooMany(val most: Int) : Reason
    data object NotJson : Reason
    data object NotAnObject : Reason
    data object NotAList : Reason
}

/** What is known by name of how a text has to be. */
enum class Format(val pattern: Regex) {
    Address(Regex("^[A-Za-z][A-Za-z0-9+.-]*://\\S+$")),
    Ip(Regex("^[0-9A-Fa-f.:]+(/\\d{1,3})?$")),
    AbsolutePath(Regex("^/")),
}

private val pretty = kotlinx.serialization.json.Json { prettyPrint = true }

fun prettyJson(value: JsonElement) = pretty.encodeToString(JsonElement.serializer(), value)

private fun parseJson(value: JsonElement): JsonElement? =
    runCatching { pretty.parseToJsonElement((value as JsonPrimitive).content) }.getOrNull()

/** What it holds before anything is filled in. */
fun Field.initial(): JsonElement? {
    if (default != null && default != JsonNull) return load(default)
    if (type is FieldType.Fixed) return type.value
    if (!required) return null
    return start()
}

/** What it holds once the user decides to fill it in. */
fun Field.start(): JsonElement? = when (type) {
    FieldType.Flag -> JsonPrimitive(false)
    is FieldType.Group -> JsonObject(
        type.fields.mapNotNull { child -> child.initial()?.let { child.name to it } }.toMap(),
    )
    is FieldType.Items -> JsonArray(emptyList())
    is FieldType.OneOf -> type.variants.first().start()
    is FieldType.Fixed -> type.value
    is FieldType.Text, is FieldType.Number, is FieldType.Json -> null
}

/** What is added to a list, where nothing can be without a value. */
fun FieldType.Items.newItem(): JsonElement = item.initial() ?: item.start() ?: JsonPrimitive("")

/**
 * From what the NAS has to what is edited. What it does not have gets its default.
 *
 * Some answers give the whole object where its id is wanted.
 */
fun Field.load(value: JsonElement?): JsonElement? {
    if (value == null) return initial()
    if (value == JsonNull) return if (type is FieldType.Json && !nullable) JsonPrimitive("null") else null
    return when (type) {
        // The properties of a dataset come with what they were parsed from.
        is FieldType.Text -> value as? JsonPrimitive ?: (value as? JsonObject)?.get("value") as? JsonPrimitive
        is FieldType.Number -> value as? JsonPrimitive ?: (value as? JsonObject)?.let { it["id"] ?: it["parsed"] } as? JsonPrimitive
        FieldType.Flag -> (value as? JsonPrimitive)?.booleanOrNull?.let(::JsonPrimitive)
        is FieldType.Group -> (value as? JsonObject)?.let { known ->
            JsonObject(type.fields.mapNotNull { child -> child.load(known[child.name])?.let { child.name to it } }.toMap())
        }
        is FieldType.Items -> (value as? JsonArray)?.let { list -> JsonArray(list.mapNotNull(type.item::load)) }
        is FieldType.OneOf -> type.variants.getOrNull(type.variantOf(value))?.load(value)
        is FieldType.Fixed -> type.value
        // The default of a secret object comes as text already.
        is FieldType.Json -> if (type.shape != FieldType.Json.Shape.Any && value is JsonPrimitive) value else JsonPrimitive(prettyJson(value))
    }
}

/** Which of the shapes a value has, or -1. */
fun FieldType.OneOf.variantOf(value: JsonElement?): Int {
    if (value == null) return -1
    val fitting = variants.indices.filter { variants[it].fits(value) }
    // Among several it may be, the one that knows the most of what it holds.
    return fitting.maxByOrNull { index ->
        val fields = (variants[index].type as? FieldType.Group)?.fields.orEmpty()
        (value as? JsonObject)?.keys.orEmpty().count { key -> fields.any { it.name == key } }
    } ?: -1
}

private fun Field.fits(value: JsonElement): Boolean = when (type) {
    is FieldType.Group -> value is JsonObject && type.fields.all {
        it.type !is FieldType.Fixed || value[it.name] == it.type.value || (value[it.name] == null && !it.required)
    }
    is FieldType.Items -> value is JsonArray
    FieldType.Flag -> (value as? JsonPrimitive)?.booleanOrNull != null && !value.isString
    is FieldType.Fixed -> value == type.value
    is FieldType.Number -> value is JsonPrimitive && !value.isString && value.booleanOrNull == null
    is FieldType.Text -> value is JsonPrimitive && value.isString && (type.options.isEmpty() || type.options.any { it.value == value })
    is FieldType.OneOf -> type.variantOf(value) >= 0
    is FieldType.Json -> true
}

/** Whether what was filled in at the same level makes this one count. */
fun Field.visible(siblings: JsonObject): Boolean = !hidden && applies(siblings)

private fun Field.applies(siblings: JsonObject) = showIf.all { condition ->
    val actual = siblings[condition.name] ?: JsonNull
    val same = actual == condition.value || actual == JsonNull && (condition.value as? JsonPrimitive)?.contentOrNull == ""
    when (condition.operator) {
        "=" -> same
        "!=" -> !same
        "in" -> actual in (condition.value as? JsonArray).orEmpty()
        "nin" -> actual !in (condition.value as? JsonArray).orEmpty()
        // Better one field too many than one that cannot be reached.
        else -> true
    }
}

/** What to hold for a text typed, empty meaning not set wherever that is possible. */
fun Field.typed(text: String): JsonElement? =
    if (type is FieldType.Number && text.toLongOrNull()?.toString() == text) {
        JsonPrimitive(text.toLong())
    } else if (text.isEmpty() && (nullable || type !is FieldType.Text || (default as? JsonPrimitive)?.contentOrNull.isNullOrEmpty())) null else JsonPrimitive(text)

/** What is sent, or null to leave it out. Only for what has no [problems]. */
fun Field.clean(value: JsonElement?): JsonElement? {
    if (value == null) {
        // It was emptied on purpose if it had a default, and must be there if required.
        return if (nullable && (required || default != null && default != JsonNull)) JsonNull else null
    }
    return when (type) {
        is FieldType.Text -> if (type.orNumber) (value as JsonPrimitive).content.toLongOrNull()?.let(::JsonPrimitive) ?: value else value
        is FieldType.Number -> number(value) ?: value
        is FieldType.Group -> {
            val group = value as JsonObject
            JsonObject(
                type.fields.filter { it.applies(group) }.mapNotNull { child -> child.clean(group[child.name])?.let { child.name to it } }.toMap(),
            )
        }
        is FieldType.Items -> JsonArray((value as JsonArray).mapNotNull(type.item::clean))
        is FieldType.OneOf -> type.variants[type.variantOf(value)].clean(value)
        is FieldType.Fixed, FieldType.Flag -> value
        is FieldType.Json -> parseJson(value)
    }
}

private fun number(value: JsonElement): JsonPrimitive? {
    val text = (value as? JsonPrimitive)?.content?.trim() ?: return null
    return text.toLongOrNull()?.let(::JsonPrimitive) ?: text.replace(',', '.').toDoubleOrNull()?.let(::JsonPrimitive)
}

/** What must be put right before sending it. */
fun Field.problems(value: JsonElement?, path: String = name): List<Problem> {
    fun problem(reason: Reason) = listOf(Problem(path, this, reason))
    if (value == null || value == JsonNull) {
        return if (required && !nullable && default == null && type !is FieldType.Fixed) problem(Reason.Missing) else emptyList()
    }
    return when (type) {
        is FieldType.Text -> {
            val text = (value as? JsonPrimitive)?.content.orEmpty()
            when {
                type.options.isNotEmpty() -> if (type.options.any { it.value == value }) emptyList() else problem(Reason.NotAnOption)
                text == REDACTED -> problem(Reason.Hidden)
                text.isEmpty() && required && (default as? JsonPrimitive)?.content.isNullOrEmpty() -> problem(Reason.Missing)
                text.isEmpty() && !required -> emptyList()
                text.length < type.length.first -> problem(Reason.TooShort(type.length.first))
                text.length > type.length.last -> problem(Reason.TooLong(type.length.last))
                (type.pattern ?: type.format?.pattern)?.containsMatchIn(text) == false -> problem(Reason.Malformed(type.format, type.patternHelp))
                else -> emptyList()
            }
        }
        is FieldType.Number -> {
            val number = number(value)
            when {
                type.options.isNotEmpty() -> if (type.options.any { it.value == value }) emptyList() else problem(Reason.NotAnOption)
                number == null || type.whole && number.content.toLongOrNull() == null -> problem(if (type.whole) Reason.NotWhole else Reason.NotANumber)
                type.min != null && number.content.toDouble() < type.min -> problem(Reason.TooLow(plain(type.min)))
                type.max != null && number.content.toDouble() > type.max -> problem(Reason.TooHigh(plain(type.max)))
                else -> emptyList()
            }
        }
        is FieldType.Group -> {
            val group = value as? JsonObject ?: return problem(Reason.Unclear)
            type.fields.filter { it.visible(group) }.flatMap { it.problems(group[it.name], "$path.${it.name}") }
        }
        is FieldType.Items -> {
            val list = value as? JsonArray ?: return problem(Reason.Unclear)
            val size = when {
                list.size < type.size.first -> problem(Reason.TooFew(type.size.first))
                list.size > type.size.last -> problem(Reason.TooMany(type.size.last))
                else -> emptyList()
            }
            size + list.flatMapIndexed { index, item -> type.item.problems(item, "$path.$index") }
        }
        is FieldType.OneOf -> type.variants.getOrNull(type.variantOf(value))?.problems(value, path) ?: problem(Reason.NotAVariant)
        is FieldType.Fixed, FieldType.Flag -> emptyList()
        is FieldType.Json -> {
            val parsed = parseJson(value)
            when {
                parsed == null -> problem(Reason.NotJson)
                type.shape == FieldType.Json.Shape.Object && parsed !is JsonObject -> problem(Reason.NotAnObject)
                type.shape == FieldType.Json.Shape.List && parsed !is JsonArray -> problem(Reason.NotAList)
                else -> emptyList()
            }
        }
    }
}

private fun plain(number: Double) = if (number % 1 == 0.0) number.toLong().toString() else number.toString()

/** What the API gives in place of a secret to those who may not see it. */
const val REDACTED = "********"

/**
 * What to send to an update, which leaves alone whatever is not there.
 *
 * @param before,after as edited, both of this group.
 */
fun Field.changes(before: JsonObject, after: JsonObject): JsonObject {
    val fields = (type as FieldType.Group).fields
    return JsonObject(
        fields.filter { before[it.name] != after[it.name] }.mapNotNull { field ->
            val sent = field.clean(after[field.name]) ?: when {
                field.nullable -> JsonNull
                field.type is FieldType.Text -> JsonPrimitive("")
                field.type is FieldType.Items -> JsonArray(emptyList())
                else -> null
            }
            sent?.let { field.name to it }
        }.toMap(),
    )
}

/** The parameters of a method before anything is filled in. */
fun List<Field>.start(): List<JsonElement?> = map { it.initial() ?: if (it.type is FieldType.Group) it.start() else null }

/** The parameters to call a method with. They go by position, so only the last ones can be left out. */
fun List<Field>.arguments(values: List<JsonElement?>): List<JsonElement> {
    val cleaned = zip(values) { field, value -> field.clean(value) }
    val count = 1 + indices.indexOfLast { cleaned[it] != null || this[it].required }
    return take(count).mapIndexed { index, field ->
        cleaned[index] ?: field.default ?: (if (field.nullable) null else field.start()?.let(field::clean)) ?: JsonNull
    }
}

/** The one at a path such as `storage.data.type`, or null. */
fun Field.at(path: List<String>): Field? {
    val name = path.firstOrNull() ?: return this
    return when (type) {
        is FieldType.Group -> type.fields.find { it.name == name }?.at(path.drop(1))
        is FieldType.Items -> type.item.at(path.drop(1))
        is FieldType.OneOf -> type.variants.firstNotNullOfOrNull { it.at(path) }
        else -> null
    }
}

private val SECRET = Regex("passw|passphrase|secret|token|private_?key|api_?key|access_key|encryption_key", RegexOption.IGNORE_CASE)

/** Whether something with this name should not be shown at once. */
fun secretName(name: String) = SECRET.containsMatchIn(name)

const val HIDDEN = "••••••"

/** The same without the values of what looks secret. */
fun hideSecrets(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> JsonObject(
        value.mapValues { (name, it) ->
            if (it is JsonPrimitive && it.isString && it.content.isNotEmpty() && secretName(name)) JsonPrimitive(HIDDEN) else hideSecrets(it)
        },
    )
    is JsonArray -> JsonArray(value.map(::hideSecrets))
    is JsonPrimitive -> value
}
