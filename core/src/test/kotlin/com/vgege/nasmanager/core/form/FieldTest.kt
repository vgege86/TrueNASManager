package com.vgege.nasmanager.core.form

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldTest {
    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun schema(text: String, name: String = "x", required: Boolean = false) = schemaField(json(text).jsonObject, name, required)
    private fun wrong(field: Field, value: String) = field.problems(json(value)).isNotEmpty()

    @Test
    fun `null among the types only makes it optional`() {
        listOf("""{"anyOf": [{"type": "integer", "minimum": 5}, {"type": "null"}]}""", """{"type": ["integer", "null"], "minimum": 5}""").forEach {
            val field = schema(it)
            assertTrue(field.nullable)
            assertTrue(field.type is FieldType.Number)
        }
        assertTrue(wrong(schema("""{"anyOf": [{"type": "integer", "minimum": 5}, {"type": "null"}]}"""), "4"))
    }

    @Test
    fun `shapes are told apart by their fixed values`() {
        val field = schema(
            """{"oneOf": [
                {"type": "object", "properties": {"type": {"const": "S3", "type": "string"}, "key": {"type": "string"}}, "required": ["type", "key"]},
                {"type": "object", "properties": {"type": {"const": "FTP", "type": "string"}, "host": {"type": "string"}}, "required": ["type", "host"]}]}""",
            required = true,
        )
        val type = field.type as FieldType.OneOf
        assertEquals(listOf("S3", "FTP"), type.variants.map { it.label })
        assertEquals(1, type.variantOf(json("""{"type": "FTP", "host": "a"}""")))
        assertEquals(json("""{"type": "S3"}"""), field.initial())
        assertTrue(wrong(field, """{"type": "FTP"}"""))
        assertEquals(json("""{"type": "FTP", "host": "a"}"""), field.clean(field.load(json("""{"type": "FTP", "host": "a"}"""))))
        assertEquals(-1, type.variantOf(json("""{"type": "SMB"}""")))
    }

    @Test
    fun `numbers are checked while they are still text`() {
        val field = schema("""{"type": "integer", "minimum": 1, "maximum": 65535}""", required = true)
        listOf("\"\"", "\"a\"", "\"1.5\"", "\"0\"", "\"70000\"").forEach { assertTrue(it, wrong(field, it)) }
        assertEquals(JsonPrimitive(80L), field.clean(field.typed("80")))
        assertNull(field.typed(""))
        val either = schema("""{"anyOf": [{"type": "integer"}, {"type": "string"}]}""")
        assertEquals(JsonPrimitive(5L), either.clean(JsonPrimitive("5")))
        assertEquals(JsonPrimitive("a"), either.clean(JsonPrimitive("a")))
    }

    @Test
    fun `what cannot be described is written as JSON`() {
        val field = schema("""{"type": "object", "additionalProperties": true}""")
        val loaded = field.load(json("""{"a": 1}"""))
        assertEquals(json("""{"a": 1}"""), field.clean(loaded))
        assertTrue(field.problems(JsonPrimitive("{")).isNotEmpty())
        assertTrue(field.problems(JsonPrimitive("[]")).isNotEmpty())
        assertTrue(schema("""{"type": "array", "items": [{}]}""").problems(JsonPrimitive("{}")).isNotEmpty())
    }

    @Test
    fun `clearing what had a value says so to the NAS`() {
        val group = schema(
            """{"type": "object", "properties": {"a": {"anyOf": [{"type": "string"}, {"type": "null"}]}, "b": {"type": "string"},
                "c": {"type": "array", "items": {"type": "string"}}, "d": {"type": "boolean"}}}""",
        )
        val before = group.load(json("""{"a": "1", "b": "2", "c": ["3"], "d": true, "other": 5}""")) as JsonObject
        val sent = group.changes(before, JsonObject(emptyMap()))
        assertEquals(json("""{"a": null, "b": "", "c": []}"""), sent)
        assertEquals(JsonObject(emptyMap()), group.changes(before, before))
    }

    @Test
    fun `a hidden secret is never sent back`() {
        val group = schema("""{"type": "object", "properties": {"password": {"type": "string"}}}""")
        assertTrue((group.type as FieldType.Group).fields.single().secret)
        assertTrue(wrong(group, """{"password": "$REDACTED"}"""))
        assertFalse(wrong(group, """{"password": "abc"}"""))
    }

    @Test
    fun `parameters go by position`() {
        val fields = listOf(
            schema("""{"type": "integer"}""", "id", required = true), schema("""{"type": "object", "properties": {"a": {"type": "string"}}}""", "options"),
            schema("""{"anyOf": [{"type": "string"}, {"type": "null"}]}""", "reason"), schema("""{"type": "boolean"}""", "force"),
        )
        assertEquals(json("""[1, {}]"""), JsonArray(fields.arguments(listOf(JsonPrimitive(1), JsonObject(emptyMap()), null, null))))
        assertEquals(json("""[1, {}, null, true]"""), JsonArray(fields.arguments(listOf(JsonPrimitive(1), null, null, JsonPrimitive(true)))))
        assertEquals(json("""[1]"""), JsonArray(fields.arguments(listOf(JsonPrimitive(1), null, null, null))))
    }

    @Test
    fun `questions depend on others at their level`() {
        val question = { condition: String ->
            questionField(json("""{"variable": "a", "label": "A", "schema": {"type": "string", "show_if": [$condition]}}""").jsonObject)
        }
        val siblings = json("""{"type": "x", "on": true}""").jsonObject
        assertTrue(question("""["type", "=", "x"], ["on", "=", true]""").visible(siblings))
        assertFalse(question("""["type", "=", "x"], ["on", "=", false]""").visible(siblings))
        assertTrue(question("""["type", "!=", "y"]""").visible(siblings))
        assertFalse(question("""["none", "!=", null]""").visible(siblings))
        assertEquals(JsonNull, questionField(json("""{"variable": "a", "schema": {"type": "int", "null": true, "required": true}}""").jsonObject).clean(null))
    }
}
