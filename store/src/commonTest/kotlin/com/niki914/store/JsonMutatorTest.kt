package com.niki914.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class JsonMutatorTest {

    private fun root(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun blankJsonCreatesNestedObject() {
        val result = root(JsonMutator.mutate("   ", "mcp.servers", "[]"))

        assertEquals(0, result["mcp"]!!.jsonObject["servers"]!!.jsonArray.size)
    }

    @Test
    fun invalidJsonFallsBackToEmptyObject() {
        val result = root(JsonMutator.mutate("not-json", "enabled", "true"))

        assertEquals(true, result["enabled"]!!.jsonPrimitive.booleanOrNull)
    }

    @Test
    fun writesArrayValue() {
        val result = root(JsonMutator.mutate("{}", "values.array", """[1,"two"]"""))

        assertEquals("""[1,"two"]""", result["values"]!!.jsonObject["array"].toString())
    }

    @Test
    fun writesObjectValue() {
        val result = root(JsonMutator.mutate("{}", "values.object", """{"name":"nexus"}"""))

        assertEquals("nexus", result["values"]!!.jsonObject["object"]!!.jsonObject["name"]!!.jsonPrimitive.contentOrNull)
    }

    @Test
    fun writesBooleanNumberAndStringValues() {
        var json = "{}"
        json = JsonMutator.mutate(json, "values.boolean", "false")
        json = JsonMutator.mutate(json, "values.number", "42")
        json = JsonMutator.mutate(json, "values.string", """"hello"""")

        val values = root(json)["values"]!!.jsonObject
        assertEquals(false, values["boolean"]!!.jsonPrimitive.booleanOrNull)
        assertEquals(42, values["number"]!!.jsonPrimitive.intOrNull)
        assertEquals("hello", values["string"]!!.jsonPrimitive.contentOrNull)
    }

    @Test
    fun blankPathThrows() {
        assertFailsWith<IllegalArgumentException> {
            JsonMutator.mutate("{}", " .  . ", "true")
        }
    }

    @Test
    fun invalidValueJsonWritesRawString() {
        val result = root(JsonMutator.mutate("{}", "headers.Authorization", "Bearer token"))

        assertEquals("Bearer token", result["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.contentOrNull)
    }

    @Test
    fun nullValueWritesJsonNull() {
        val result = root(JsonMutator.mutate("{}", "optional.value", "null"))

        assertNull(result["optional"]!!.jsonObject["value"]!!.jsonPrimitive.contentOrNull)
        assertEquals("null", result["optional"]!!.jsonObject["value"].toString())
    }
}
