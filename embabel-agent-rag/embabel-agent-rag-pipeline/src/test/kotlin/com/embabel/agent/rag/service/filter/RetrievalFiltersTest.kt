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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private class AlphaEntity

private class BetaEntity

/**
 * Deterministic tests for the filter hot path: label derivation for
 * TypedEntitySearch and hint lookup for RagRequestRefinement.
 */
class RetrievalFiltersTest {

    @Test
    fun `typed entity search derives labels from simple names`() {
        val search = TypedEntitySearch(listOf(AlphaEntity::class.java, BetaEntity::class.java))

        assertEquals(setOf("AlphaEntity", "BetaEntity"), search.labels)
        assertEquals(listOf(AlphaEntity::class.java, BetaEntity::class.java), search.entities)
        assertFalse(search.generateQueries)
    }

    @Test
    fun `typed entity search deduplicates repeated entity types`() {
        val search = TypedEntitySearch(AlphaEntity::class.java, AlphaEntity::class.java)

        assertEquals(setOf("AlphaEntity"), search.labels)
        assertEquals(1, search.labels.size)
        assertEquals(listOf(AlphaEntity::class.java, AlphaEntity::class.java), search.entities)
    }

    @Test
    fun `typed entity search with no entities has empty labels`() {
        val search = TypedEntitySearch(emptyList())

        assertTrue(search.labels.isEmpty())
        assertTrue(search.entities.isEmpty())
    }

    @Test
    fun `typed entity search propagates generateQueries flag`() {
        val search = TypedEntitySearch(listOf(AlphaEntity::class.java), generateQueries = true)

        assertTrue(search.generateQueries)
        assertEquals(setOf("AlphaEntity"), search.labels)
    }

    @Test
    fun `entity search with explicit labels preserves them`() {
        val search = EntitySearch(labels = setOf("Custom"))

        assertEquals(setOf("Custom"), search.labels)
        assertFalse(search.generateQueries)
    }

    @Test
    fun `content element search companions are stable`() {
        assertTrue(ContentElementSearch.NONE.types.isEmpty())
        assertNotNull(ContentElementSearch.CHUNKS_ONLY.types.firstOrNull())
    }

    @Test
    fun `hint lookup returns null when no hints present`() {
        val request = com.embabel.agent.rag.service.RagRequest("query")

        assertNull(request.hintOfType<AlphaHint>())
        assertNull(request.hintOfType(AlphaHint::class.java))
    }

    @Test
    fun `hint lookup skips non-matching hints and returns the first match`() {
        val alpha = AlphaHint()
        val request = com.embabel.agent.rag.service.RagRequest("query")
            .withHint(BetaHint())
            .withHint(alpha)

        assertEquals(alpha, request.hintOfType<AlphaHint>())
        assertEquals(alpha, request.hintOfType(AlphaHint::class.java))
    }

    @Test
    fun `hint lookup returns null when only non-matching hints exist`() {
        val request = com.embabel.agent.rag.service.RagRequest("query")
            .withHint(BetaHint())

        assertNull(request.hintOfType<AlphaHint>())
        assertNotNull(request.hintOfType<BetaHint>())
    }
}

private class AlphaHint : com.embabel.agent.rag.service.hint.RagHint

private class BetaHint : com.embabel.agent.rag.service.hint.RagHint
