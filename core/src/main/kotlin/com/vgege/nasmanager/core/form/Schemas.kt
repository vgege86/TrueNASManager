package com.vgege.nasmanager.core.form

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.double(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.list(key: String) = this[key] as? JsonArray
private fun label(value: JsonElement) = (value as? JsonPrimitive)?.contentOrNull ?: value.toString()

/** A pattern Java does not understand is left to the NAS to check. */
private fun pattern(text: String?) = text?.let { runCatching { Regex(it) }.getOrNull() }

private val LONG = Regex("script|certificate|CSR|private_?key|compose_config_string|motd|options_str|smb_options|auxiliary|ssh_key|sshpubkey|text", RegexOption.IGNORE_CASE)

private val FORMATS = mapOf(
    "uri" to (Regex("^[A-Za-z][A-Za-z0-9+.-]*://\\S+$") to "tiene que ser una dirección completa, como https://ejemplo.com"),
    "ipaddr" to (Regex("^[0-9A-Fa-f.:]+(/\\d{1,3})?$") to "tiene que ser una dirección IP"),
    "path" to (Regex("^/") to "tiene que empezar por /"),
    "hostpath" to (Regex("^/") to "tiene que empezar por /"),
)

/** `max_protocol` becomes `Max protocol`. */
fun readable(name: String) = name.replace('_', ' ').replace('-', ' ').trim().replaceFirstChar(Char::uppercase)

/** One parameter of a method, from the JSON Schema that `core.get_methods` gives. */
fun schemaField(schema: JsonObject, name: String = schema.text("_name_") ?: schema.text("title").orEmpty(), required: Boolean = schema.flag("_required_")): Field {
    val alternatives = flatten(schema)
    val shapes = alternatives.filter { it["type"] != JsonPrimitive("null") }
    val nullable = shapes.size < alternatives.size || listOf(schema).plus(shapes).any { shape ->
        (shape["type"] as? JsonArray)?.contains(JsonPrimitive("null")) == true || shape.list("enum")?.contains(JsonNull) == true
    }
    // What is said of the whole holds for its only shape too.
    val single = shapes.singleOrNull()?.let { JsonObject(it + schema.filterKeys { key -> key != "anyOf" && key != "oneOf" }) }
    val type = single?.let { type(it, name) } ?: merged(shapes, name)
    return Field(
        name = name,
        label = readable(name),
        type = type,
        help = (schema.text("description") ?: single?.text("description")).orEmpty().trim(),
        required = required,
        default = schema["default"],
        nullable = nullable,
        secret = secretName(name) && type is FieldType.Text && type.options.isEmpty(),
    )
}

private fun flatten(schema: JsonObject): List<JsonObject> {
    val choices = schema.list("anyOf") ?: schema.list("oneOf") ?: return listOf(schema)
    return choices.filterIsInstance<JsonObject>().flatMap(::flatten)
}

private fun options(schema: JsonObject): List<Option>? =
    schema["const"]?.let { listOf(Option(it, label(it))) }
        ?: schema.list("enum")?.filter { it != JsonNull }?.map { Option(it, label(it)) }

private fun kind(schema: JsonObject): String? = when (val type = schema["type"]) {
    is JsonPrimitive -> type.contentOrNull
    // The older way to say that it may be null.
    is JsonArray -> type.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.singleOrNull { it != "null" }
    else -> null
}

private fun merged(shapes: List<JsonObject>, name: String): FieldType {
    val options = shapes.map(::options)
    val kinds = shapes.map(::kind)
    return when {
        shapes.isEmpty() -> FieldType.Json()
        options.all { it != null } -> FieldType.Text(options.flatMap { it.orEmpty() }.distinctBy { it.value })
        kinds.all { it == "string" || it == "integer" } -> FieldType.Text(orNumber = "integer" in kinds, multiline = LONG.containsMatchIn(name))
        else -> FieldType.OneOf(
            shapes.map {
                val field = schemaField(it, name, required = true)
                Field(name, variantLabel(field, it), field.type, field.help, required = true, secret = field.secret)
            },
        )
    }
}

private fun variantLabel(field: Field, schema: JsonObject): String {
    val fixed = (field.type as? FieldType.Group)?.fields.orEmpty().mapNotNull { child ->
        (child.type as? FieldType.Fixed)?.takeIf { it.value.let { value -> value is JsonPrimitive && value.isString } }?.let { label(it.value) }
    }
    return when {
        fixed.isNotEmpty() -> fixed.joinToString(" · ")
        field.type is FieldType.Group -> schema.text("title")?.takeIf { it != field.name } ?: "Objeto"
        field.type is FieldType.Items -> "Lista"
        field.type is FieldType.Text -> if (field.type.options.isEmpty()) "Texto" else field.type.options.joinToString(" o ") { it.label }
        field.type is FieldType.Number -> "Número"
        field.type == FieldType.Flag -> "Sí o no"
        else -> "JSON"
    }
}

private fun type(schema: JsonObject, name: String): FieldType {
    schema["const"]?.let { return FieldType.Fixed(it) }
    options(schema)?.let { return FieldType.Text(it) }
    return when (kind(schema)) {
        "string" -> FieldType.Text(
            length = (schema.int("minLength") ?: 0)..(schema.int("maxLength") ?: Int.MAX_VALUE),
            pattern = pattern(schema.text("pattern")),
            multiline = LONG.containsMatchIn(name),
            path = name == "path" || name.endsWith("_path") || name == "mountpoint",
        )
        "integer", "number" -> FieldType.Number(
            whole = kind(schema) == "integer",
            min = schema.double("minimum") ?: schema.double("exclusiveMinimum")?.let { if (kind(schema) == "integer") it + 1 else it },
            max = schema.double("maximum") ?: schema.double("exclusiveMaximum")?.let { if (kind(schema) == "integer") it - 1 else it },
        )
        "boolean" -> FieldType.Flag
        "object" -> {
            val properties = schema["properties"] as? JsonObject
            if (properties.isNullOrEmpty()) return FieldType.Json(FieldType.Json.Shape.Object)
            val order = schema.list("_attrs_order_")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val needed = schema.list("required")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            FieldType.Group(
                (order + properties.keys).distinct().mapNotNull { key ->
                    (properties[key] as? JsonObject)?.let { schemaField(it, key, key in needed || it.flag("_required_")) }
                },
            )
        }
        "array" -> {
            val item = when (val items = schema["items"]) {
                is JsonObject -> items
                is JsonArray -> items.singleOrNull() as? JsonObject
                else -> null
            }
            val field = item?.let { schemaField(it, name, required = true) }
            if (field == null || field.type is FieldType.Json) {
                FieldType.Json(FieldType.Json.Shape.List)
            } else {
                FieldType.Items(field, (schema.int("minItems") ?: 0)..(schema.int("maxItems") ?: Int.MAX_VALUE))
            }
        }
        else -> FieldType.Json()
    }
}

/** The groups of questions an app of the catalog asks, in order. */
fun appQuestions(schema: JsonObject): List<Pair<String, List<Field>>> {
    val questions = schema.list("questions").orEmpty().filterIsInstance<JsonObject>()
    val groups = schema.list("groups").orEmpty().mapNotNull { (it as? JsonObject)?.text("name") }
    val byGroup = questions.groupBy { it.text("group").orEmpty() }
    return (groups + byGroup.keys).distinct().mapNotNull { group -> byGroup[group]?.let { group to it.map(::questionField) } }
}

fun questionField(question: JsonObject): Field {
    val schema = question["schema"] as? JsonObject ?: JsonObject(emptyMap())
    val kind = schema.text("type")
    val name = question.text("variable").orEmpty()
    val options = schema.list("enum")?.mapNotNull { entry ->
        (entry as? JsonObject)?.let { Option(it["value"] ?: JsonNull, it.text("description") ?: label(it["value"] ?: JsonNull)) }
    }.orEmpty()
    val nothing = options.any { it.value == JsonNull }
    val type = when (kind) {
        "int" -> FieldType.Number(whole = true, schema.double("min"), schema.double("max"), options.filter { it.value != JsonNull })
        "boolean" -> FieldType.Flag
        "dict" -> FieldType.Group(schema.list("attrs").orEmpty().filterIsInstance<JsonObject>().map(::questionField))
        "list" -> (schema.list("items")?.firstOrNull() as? JsonObject)
            ?.let { FieldType.Items(questionField(it), (schema.int("min") ?: 0)..(schema.int("max") ?: Int.MAX_VALUE)) } ?: FieldType.Json()
        "string", "text", "path", "hostpath", "ipaddr", "uri" -> FieldType.Text(
            options = options.filter { it.value != JsonNull },
            length = (schema.int("min_length") ?: 0)..(schema.int("max_length") ?: Int.MAX_VALUE),
            // TrueNAS matches these from the start of the text.
            pattern = pattern(schema.text("valid_chars")?.let { "^(?:$it)" }) ?: FORMATS[kind]?.first,
            patternHelp = schema.text("valid_chars_error") ?: FORMATS[kind]?.second,
            multiline = kind == "text",
            path = kind == "hostpath",
        )
        else -> FieldType.Json()
    }
    return Field(
        name = name,
        label = question.text("label").orEmpty().ifBlank { readable(name) },
        type = type,
        help = question.text("description").orEmpty().trim(),
        // Groups and lists are always sent: the app's own files count on them.
        required = schema.flag("required") || type is FieldType.Group || type is FieldType.Items || type == FieldType.Flag,
        default = schema["default"],
        nullable = schema.flag("null") || nothing,
        hidden = schema.flag("hidden"),
        fixed = schema.flag("immutable"),
        secret = schema.flag("private"),
        showIf = schema.list("show_if").orEmpty().filterIsInstance<JsonArray>().filter { it.size == 3 }
            .map { Condition(label(it[0]), label(it[1]), it[2]) },
    )
}
