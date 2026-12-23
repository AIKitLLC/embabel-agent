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
package com.embabel.agent.rag.service.filter

import com.embabel.agent.rag.service.RagRequest
import com.embabel.agent.rag.service.hint.DesiredMaxLatency
import com.embabel.agent.rag.service.hint.HyDE
import com.embabel.agent.rag.service.hint.ResultCompression
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration

/**
 * Verifies the behavior of the filter hot paths: [TypedEntitySearch] label derivation
 * and [RagRequestRefinement.hintOfType] lookup.
 */
@Suppress("DEPRECATION")
class RetrievalFiltersTest {

    @Test
    fun `TypedEntitySearch derives simpleName labels preserving order without duplicates`() {
        val search = TypedEntitySearch(
            String::class.java,
            Integer::class.java,
            String::class.java,
        )

        assertEquals(listOf("String", "Integer"), search.labels.toList())
        assertEquals(setOf("String", "Integer"), search.labels)
        assertEquals(2, search.labels.size)
    }

    @Test
    fun `TypedEntitySearch honors generateQueries flag`() {
        val defaulted = TypedEntitySearch(listOf(String::class.java))
        val generating = TypedEntitySearch(listOf(String::class.java), generateQueries = true)

        assertFalse(defaulted.generateQueries)
        assertTrue(generating.generateQueries)
        assertEquals(setOf("String"), defaulted.labels)
        assertEquals(setOf("String"), generating.labels)
    }

    @Test
    fun `TypedEntitySearch with no entities has no labels`() {
        val search = TypedEntitySearch(emptyList())

        assertTrue(search.labels.isEmpty())
        assertFalse(search.generateQueries)
    }

    @Test
    fun `hintOfType returns first matching hint`() {
        val request = RagRequest(
            query = "query",
            hints = listOf(
                ResultCompression(enabled = false),
                DesiredMaxLatency(Duration.ofSeconds(3)),
                DesiredMaxLatency(Duration.ofSeconds(9)),
            ),
        )

        val latency = request.hintOfType<DesiredMaxLatency>()

        assertNotNull(latency)
        assertEquals(Duration.ofSeconds(3), latency!!.duration)
    }

    @Test
    fun `hintOfType returns null when no hint of the requested type is present`() {
        val request = RagRequest(
            query = "query",
            hints = listOf(ResultCompression(enabled = true)),
        )

        assertNull(request.hintOfType<HyDE>())
        assertNull(request.hintOfType(DesiredMaxLatency::class.java))
    }

    @Test
    fun `hintOfType works on refinements with no hints`() {
        val request = RagRequest(query = "query")

        assertNull(request.hintOfType<ResultCompression>())
        assertTrue(request.hints.isEmpty())
    }

    @Test
    fun `hintOfType class overload returns matching hint instance`() {
        val request = RagRequest(
            query = "query",
            hints = listOf(ResultCompression(enabled = false)),
        )

        val found = request.hintOfType(ResultCompression::class.java)

        assertNotNull(found)
        assertFalse(found!!.enabled)
    }
}
