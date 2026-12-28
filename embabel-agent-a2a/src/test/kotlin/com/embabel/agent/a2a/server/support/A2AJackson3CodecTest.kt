/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.embabel.agent.a2a.server.support

import com.embabel.common.util.EmbabelObjectMapperHolder
import io.a2a.spec.SendStreamingMessageResponse
import io.a2a.spec.TaskState
import io.a2a.spec.TaskStatus
import io.a2a.spec.TaskStatusUpdateEvent
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

/**
 * Verifies the Jackson 3 JSON tree handling used by the A2A support package:
 * request ids are parsed with [USE_BIG_DECIMAL_FOR_FLOATS], converted to strings
 * for the A2A SDK, and echoed back on the wire exactly as the client sent them.
 */
class A2AJackson3CodecTest {

    private val holder = EmbabelObjectMapperHolder.createDefault()
    private val mapper = holder.get()

    private fun statusEvent(): TaskStatusUpdateEvent =
        TaskStatusUpdateEvent.Builder()
            .taskId("task-1")
            .contextId("ctx-1")
            .status(TaskStatus(TaskState.WORKING))
            .build()

    private fun numericNode(value: String): JsonNode =
        mapper.reader().with(USE_BIG_DECIMAL_FOR_FLOATS).readTree(value)

    private fun sentEvent(requestId: Any?): JsonNode {
        val streamingHandler = A2AStreamingHandler(holder, TaskStateManager())
        val emitter = streamingHandler.createStream("stream-1", requestId)
        val capture = SseCapture(emitter)
        streamingHandler.sendStreamEvent("stream-1", statusEvent())
        streamingHandler.closeStream("stream-1")
        return capture.events().single()
    }

    @Test
    fun `idAcceptedBySdk passes Jackson 3 nodes as strings to the A2A SDK`() {
        val numeric = numericNode("1700000000000.123456789")
        val text = mapper.readTree("\"req-1\"")

        assertEquals("1700000000000.123456789", idAcceptedBySdk(numeric))
        assertEquals("req-1", idAcceptedBySdk(text))
        assertEquals(42, idAcceptedBySdk(42))
        assertNull(idAcceptedBySdk(null))
    }

    @Test
    fun `streaming events echo a Jackson 3 numeric id as a number`() {
        val id = "1700000000000.123456789"

        val event = sentEvent(numericNode(id))

        assertEquals("2.0", event.path("jsonrpc").asString())
        assertTrue(event.path("id").isNumber, "Numeric id must stay a JSON number: $event")
        assertEquals(id, event.path("id").toString())
        assertEquals("working", event.path("result").path("status").path("state").asString())
    }

    @Test
    fun `streaming events echo string, int and null ids unchanged`() {
        assertEquals(42, sentEvent(42).path("id").asInt())
        assertEquals("req-1", sentEvent("req-1").path("id").asString())

        val nullEvent = sentEvent(null)
        assertTrue(!nullEvent.has("id") || nullEvent.path("id").isNull, "Unexpected null id: $nullEvent")
        assertEquals("working", nullEvent.path("result").path("status").path("state").asString())
    }

    private fun echoIdAsJson(id: JsonNode): String {
        val json = mapper.writeValueAsString(
            SendStreamingMessageResponse("2.0", idAcceptedBySdk(id), statusEvent(), null)
        )
        val tree = mapper.readTree(json) as ObjectNode
        tree.set("id", id)
        return mapper.writeValueAsString(tree)
    }

    @Test
    fun `json tree round trip keeps big decimal ids and null values`() {
        val numeric = numericNode("1700000000000.123456789")
        // warmup
        repeat(100) { echoIdAsJson(numeric) }
        val start = System.nanoTime()
        repeat(500) { echoIdAsJson(numeric) }
        val elapsedUs = (System.nanoTime() - start) / 1_000
        println("[JAVA_BENCH] jackson3-event-id-echo x500: ${elapsedUs} us")

        val echoed = numericNode(echoIdAsJson(numeric))
        assertTrue(echoed.path("id").isNumber)
        assertEquals("1700000000000.123456789", echoed.path("id").toString())

        val tree = numericNode("""{"id":1700000000000.123456789,"v":null}""")
        assertTrue(tree.path("id").isNumber)
        assertEquals("1700000000000.123456789", tree.path("id").toString())
        assertTrue(tree.path("v").isNull)
    }
}
