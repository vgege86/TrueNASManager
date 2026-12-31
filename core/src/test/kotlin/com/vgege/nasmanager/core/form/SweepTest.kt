package com.vgege.nasmanager.core.form

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Fills in every form found in the folder named by FORMS_DIR, too large to be kept here: `methods-*.json`, with the
 * schemas of the methods by name, and `apps-*.json`, with the questions of the apps by name. What would be sent is left
 * in `filled-*.json`, for TrueNAS's own code to validate.
 */
class SweepTest {
    private val folder = System.getenv("FORMS_DIR")?.let(::File)

    private fun files(prefix: String): List<File> {
        assumeTrue("FORMS_DIR is not set", folder != null)
        return folder!!.listFiles { file -> file.name.startsWith(prefix) }!!.toList()
    }

    /** Fills in what [Field.problems] asks for, as little as possible. */
    private fun fill(field: Field, value: JsonElement?): JsonElement? {
        if (value == null && field.problems(null).isEmpty()) return null
        return when (val type = field.type) {
            is FieldType.Text -> if (field.problems(value).isEmpty()) value else type.options.firstOrNull()?.value ?: JsonPrimitive(
                SAMPLES.firstOrNull { field.problems(JsonPrimitive(it)).isEmpty() } ?: error("No sample for ${field.name}: ${type.pattern} ${type.length}"),
            )
            is FieldType.Number -> if (field.problems(value).isEmpty()) value else type.options.firstOrNull()?.value ?: JsonPrimitive((type.min ?: 1.0).toLong())
            is FieldType.Group -> {
                val group = (value ?: field.start()) as JsonObject
                type.fields.fold(group) { filled, child ->
                    if (!child.visible(filled)) return@fold filled
                    fill(child, filled[child.name])?.let { JsonObject(filled + (child.name to it)) } ?: filled
                }
            }
            is FieldType.Items -> {
                val list = (value as? JsonArray).orEmpty().mapNotNull { fill(type.item, it) }
                JsonArray(list + List(maxOf(0, type.size.first - list.size)) { fill(type.item, type.newItem())!! })
            }
            is FieldType.OneOf -> type.variants[maxOf(0, type.variantOf(value))].let { fill(it, value ?: it.start()) }
            is FieldType.Fixed, FieldType.Flag -> value ?: field.start()
            is FieldType.Json -> value ?: JsonPrimitive(if (type.shape == FieldType.Json.Shape.List) "[]" else "{}")
        }
    }

    private fun finish(field: Field, value: JsonElement?): JsonElement? {
        val filled = fill(field, value)
        assertEquals(emptyList<String>(), field.problems(filled).map { "${it.path}: ${it.message}" })
        return field.clean(filled)
    }

    @Test
    fun `every method can be filled in`() = files("methods-").forEach { file ->
        val filled = Json.parseToJsonElement(file.readText()).jsonObject.mapValues { (name, parameters) ->
            try {
                val fields = parameters.jsonArray.map { schemaField(it.jsonObject) }
                val values = fields.zip(fields.start()) { field, value -> fill(field, value) }
                assertEquals(emptyList<String>(), fields.zip(values) { field, value -> field.problems(value).map { it.path + ": " + it.message } }.flatten())
                JsonArray(fields.arguments(values))
            } catch (e: Throwable) {
                throw AssertionError("${file.name}: $name", e)
            }
        }
        File(folder, "filled-" + file.name).writeText(JsonObject(filled).toString())
    }

    @Test
    fun `every app can be filled in and edited`() = files("apps-").forEach { file ->
        val filled = Json.parseToJsonElement(file.readText()).jsonObject.mapValues { (name, schema) ->
            try {
                val fields = appQuestions(schema.jsonObject).flatMap { it.second }
                val root = Field("values", "values", FieldType.Group(fields), required = true)
                val sent = finish(root, root.initial())
                // What was sent reads back as the same.
                assertEquals(sent, root.clean(root.load(sent)))
                sent!!
            } catch (e: Throwable) {
                throw AssertionError("${file.name}: $name", e)
            }
        }
        File(folder, "filled-" + file.name).writeText(JsonObject(filled).toString())
    }

    private companion object {
        /** One for each of the formats that some app demands. */
        val SAMPLES = listOf(
            "abc", "ab", "abc1", "/mnt/tank/abc", "10.0.0.1", "10.0.0.1/24", "abcdefgh12345678", "abc@example.com", "https://example.com", "1",
            "00:11:22:33:44:55", "/dev/sr0", "/dev/sg0", "/dev/ipmi0", "abc.onion", "abc.b32.i2p", "abc.wld", ".abc", "12:30", "wss://example.com",
            "sk-" + "a".repeat(32), "bst_abc", "/config/abc", "base64:" + "a".repeat(43) + "=", "a".repeat(43) + "=", "4" + "a".repeat(94),
            List(8) { "AB12" }.joinToString("-"),
        ) + listOf(5, 8, 12, 16, 20, 24, 32, 36, 44, 50, 64, 86).map { "a".repeat(it) }
    }
}
