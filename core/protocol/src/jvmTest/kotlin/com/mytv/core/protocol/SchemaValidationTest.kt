package com.mytv.core.protocol

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.networknt.schema.JsonSchema
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SchemaValidationTest {
    private val mapper = ObjectMapper()
    private val factory: JsonSchemaFactory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7)

    private fun golden(name: String): String {
        val stream = javaClass.getResourceAsStream("/golden/$name.json")
        assertNotNull(stream, "missing golden resource: $name.json")
        return stream.bufferedReader().use { it.readText() }
    }

    private fun schema(name: String): JsonSchema {
        val file = File("schema/$name.schema.json")
        assertTrue(file.isFile, "schema file not found: ${file.absolutePath}")
        return factory.getSchema(mapper.readTree(file))
    }

    private fun assertValid(
        schemaName: String,
        payload: JsonNode,
        label: String,
    ) {
        val messages = schema(schemaName).validate(payload)
        assertTrue(messages.isEmpty(), "$label violated $schemaName: $messages")
    }

    @Test
    fun stateGoldenMatchesSchema() {
        assertValid("state", mapper.readTree(golden("state")), "state")
    }

    @Test
    fun uiTreeGoldenMatchesSchema() {
        assertValid("ui-tree", mapper.readTree(golden("ui-tree")), "ui-tree")
    }

    @Test
    fun eventGoldenMatchesSchema() {
        assertValid("events", mapper.readTree(golden("event")), "event")
    }

    @Test
    fun diagnosticsGoldenMatchesSchema() {
        assertValid("diagnostics", mapper.readTree(golden("diagnostics")), "diagnostics")
    }

    @Test
    fun pluginsGoldenMatchesSchema() {
        assertValid("plugins", mapper.readTree(golden("plugins")), "plugins")
    }

    @Test
    fun actionGoldensMatchSchema() {
        val wrapper = mapper.createObjectNode()
        wrapper.set<JsonNode>("request", mapper.readTree(golden("action-request")))
        wrapper.set<JsonNode>("response", mapper.readTree(golden("action-response")))
        assertValid("actions", wrapper, "actions")
    }

    @Test
    fun stateWithUnknownFieldIsRejected() {
        val node = mapper.readTree(golden("state")) as ObjectNode
        node.put("unexpectedField", "x")
        val messages = schema("state").validate(node)
        assertTrue(messages.isNotEmpty(), "schema must reject unknown top-level fields")
    }
}
