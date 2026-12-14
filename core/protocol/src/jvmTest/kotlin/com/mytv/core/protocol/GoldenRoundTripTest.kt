package com.mytv.core.protocol

import com.mytv.core.model.SupervisorState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GoldenRoundTripTest {
    private fun golden(name: String): String {
        val stream = javaClass.getResourceAsStream("/golden/$name.json")
        assertNotNull(stream, "missing golden resource: $name.json")
        return stream.bufferedReader().use { it.readText() }
    }

    @Test
    fun stateGoldenRoundTrips() {
        val dto = ProtocolJson.strict.decodeFromString<AppStateDto>(golden("state"))
        val encoded = ProtocolJson.strict.encodeToString(dto)
        val again = ProtocolJson.strict.decodeFromString<AppStateDto>(encoded)
        assertEquals(dto, again)
        assertEquals(1, dto.schemaVersion)
        assertEquals(SupervisorState.STABLE, dto.supervisor.state)
    }

    @Test
    fun uiTreeGoldenRoundTrips() {
        val dto = ProtocolJson.strict.decodeFromString<UiTreeDto>(golden("ui-tree"))
        val encoded = ProtocolJson.strict.encodeToString(dto)
        val again = ProtocolJson.strict.decodeFromString<UiTreeDto>(encoded)
        assertEquals(dto, again)
        assertEquals(2, dto.nodes.size)
        assertTrue(dto.nodes.any { it.focused })
    }

    @Test
    fun eventGoldenRoundTrips() {
        val dto = ProtocolJson.strict.decodeFromString<EventDto>(golden("event"))
        val encoded = ProtocolJson.strict.encodeToString(dto)
        val again = ProtocolJson.strict.decodeFromString<EventDto>(encoded)
        assertEquals(dto, again)
        assertEquals(EventLevel.WARN, dto.level)
        assertEquals("position_stalled", dto.cause)
    }

    @Test
    fun diagnosticsGoldenRoundTrips() {
        val dto = ProtocolJson.strict.decodeFromString<DiagnosticsManifestDto>(golden("diagnostics"))
        val encoded = ProtocolJson.strict.encodeToString(dto)
        val again = ProtocolJson.strict.decodeFromString<DiagnosticsManifestDto>(encoded)
        assertEquals(dto, again)
        assertEquals(2, dto.files.size)
    }

    @Test
    fun pluginsGoldenRoundTrips() {
        val dto = ProtocolJson.strict.decodeFromString<PluginListDto>(golden("plugins"))
        val encoded = ProtocolJson.strict.encodeToString(dto)
        val again = ProtocolJson.strict.decodeFromString<PluginListDto>(encoded)
        assertEquals(dto, again)
        assertEquals(PluginRuntimeState.DISABLED, dto.plugins[1].state)
    }

    @Test
    fun actionGoldenRoundTrips() {
        val request = ProtocolJson.strict.decodeFromString<ActionRequestDto>(golden("action-request"))
        assertEquals(ActionName.KEY, request.action)
        val response = ProtocolJson.strict.decodeFromString<ActionResponseDto>(golden("action-response"))
        assertTrue(response.ok)
        val encoded = ProtocolJson.strict.encodeToString(response)
        val again = ProtocolJson.strict.decodeFromString<ActionResponseDto>(encoded)
        assertEquals(response, again)
    }

    @Test
    fun schemasExistAndDeclareIds() {
        val dir = File("schema")
        assertTrue(dir.isDirectory, "schema dir not found at ${dir.absolutePath}")
        val expected =
            listOf(
                "state",
                "ui-tree",
                "actions",
                "events",
                "diagnostics",
                "plugins",
                "live-supervisor-events",
            )
        expected.forEach { name ->
            val file = File(dir, "$name.schema.json")
            assertTrue(file.isFile, "missing schema: ${file.name}")
            val text = file.readText()
            assertTrue(text.contains("\"\$id\""), "${file.name} missing \$id")
            assertTrue(text.contains("\"title\""), "${file.name} missing title")
            assertTrue(text.contains("\"description\""), "${file.name} missing description")
        }
        assertTrue(File("openapi.yaml").isFile, "missing openapi.yaml")
    }
}
