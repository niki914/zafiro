package com.niki914.zafiro.chat

import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

// WHY: default registry exposes a single unified screen tool surface rather than separate accessibility/launch tools.
class BuiltinToolTest {
    @Test
    fun defaultRegistry_offersOneScreenSurface() {
        assertEquals(
            listOf(
                "app_patch",
                "codemode",
                "edit",
                "execute_python",
                "find_installed_apps",
                "load_skill",
                "memory",
                "notify",
                "open",
                "py_meta_tools",
                "screen_operation",
                "screens",
                "screenshot",
                "shell",
                "ssh",
                "view_image",
                "write",
            ),
            BuiltinToolRegistry.default().all().map { it.name }.sorted(),
        )
    }

    @Test
    fun screenTools_areDefaultEnabled() {
        val registry = BuiltinToolRegistry.default()
        listOf("screen_operation", "screenshot", "open", "screens").forEach { name ->
            assertEquals(true, registry.find(name)?.defaultEnabled)
        }
    }

    @Test
    fun toolSchemas_areValidJsonSchema() {
        BuiltinToolRegistry.default().all().forEach { tool ->
            assertTrue("description not blank: ${tool.name}", tool.description.isNotBlank())
            assertSchemaParsable(tool.inputSchemaJson, tool.name)
        }
    }

    private fun assertSchemaParsable(schemaJson: String?, toolName: String) {
        assertNotNull("schema missing for $toolName", schemaJson)
        try {
            Json.parseToJsonElement(schemaJson!!).jsonObject
        } catch (e: SerializationException) {
            throw AssertionError("schema of $toolName is not JSON: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw AssertionError("schema of $toolName is not JSON: ${e.message}", e)
        }
    }
}
