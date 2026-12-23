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
package com.embabel.agent.rag.filter

import com.embabel.agent.filter.PropertyFilter
import com.embabel.agent.rag.model.SimpleNamedEntityData
import com.embabel.common.core.types.SimpleSimilaritySearchResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/**
 * Verifies that the cached reflection metadata backing [InMemoryPropertyFilter]
 * produces stable, repeatable results across warm invocations of the
 * object-matching hot path, and that bulk result filtering is fused and ordered.
 */
class InMemoryPropertyFilterReflectionCacheTest {

    data class SampleTarget(
        val owner: String,
        val count: Int = 0,
    )

    private fun entity(
        id: String,
        labels: Set<String>,
        metadata: Map<String, Any?>,
    ) = SimpleNamedEntityData(
        id = id,
        name = "Entity $id",
        description = "an entity",
        labels = labels,
        properties = emptyMap(),
        metadata = metadata,
    )

    @Nested
    inner class ReflectionMatching {

        @Test
        fun `repeated reflection lookups on the same class are consistent`() {
            val target = SampleTarget(owner = "alice", count = 3)
            val matching = PropertyFilter.Eq("owner", "alice")
            val nonMatching = PropertyFilter.Eq("owner", "bob")

            repeat(25) {
                assertTrue(InMemoryPropertyFilter.matchesObject(matching, target))
                assertFalse(InMemoryPropertyFilter.matchesObject(nonMatching, target))
            }
        }

        @Test
        fun `reflection matching is stable across distinct instances of the same class`() {
            val filter = PropertyFilter.Eq("owner", "alice")

            assertTrue(InMemoryPropertyFilter.matchesObject(filter, SampleTarget("alice", 1)))
            assertFalse(InMemoryPropertyFilter.matchesObject(filter, SampleTarget("carol", 2)))
            assertTrue(InMemoryPropertyFilter.matchesObject(filter, SampleTarget("alice", 99)))
        }

        @Test
        fun `entity filters leave non-entity targets unchanged`() {
            val target = SampleTarget(owner = "alice")

            assertTrue(InMemoryPropertyFilter.matchesObject(EntityFilter.hasAnyLabel("Person"), target))
        }

        @Test
        fun `leaf filters resolve only the referenced property`() {
            val target = SampleTarget(owner = "alice", count = 3)

            assertTrue(InMemoryPropertyFilter.matchesObject(PropertyFilter.Eq("owner", "alice"), target))
            assertTrue(InMemoryPropertyFilter.matchesObject(PropertyFilter.Eq("count", 3), target))
            assertTrue(InMemoryPropertyFilter.matchesObject(PropertyFilter.Gt("count", 2), target))
            assertFalse(InMemoryPropertyFilter.matchesObject(PropertyFilter.Gt("count", 5), target))
            assertFalse(InMemoryPropertyFilter.matchesObject(PropertyFilter.Eq("missing", "alice"), target))
        }

        @Test
        fun `compound filters resolve every referenced property`() {
            val target = SampleTarget(owner = "alice", count = 3)

            assertTrue(
                InMemoryPropertyFilter.matchesObject(
                    PropertyFilter.Eq("owner", "alice") and PropertyFilter.Eq("count", 3),
                    target,
                ),
            )
            assertFalse(
                InMemoryPropertyFilter.matchesObject(
                    PropertyFilter.Eq("owner", "alice") and PropertyFilter.Eq("count", 4),
                    target,
                ),
            )
        }

        @Test
        fun `leaf filters never invoke unrelated getters`() {
            val target = object {
                val owner: String get() = "alice"
                val broken: String get() = error("boom")
            }

            assertTrue(InMemoryPropertyFilter.matchesObject(PropertyFilter.Eq("owner", "alice"), target))
            assertFalse(InMemoryPropertyFilter.matchesObject(PropertyFilter.Eq("broken", "alice"), target))
        }
    }

    @Nested
    inner class BulkFiltering {

        @Test
        fun `filterResults fuses metadata, entity and entitiesOnly predicates preserving order`() {
            val results = listOf(
                SimpleSimilaritySearchResult(
                    match = entity("1", setOf("Person"), mapOf("owner" to "alice")),
                    score = 0.9,
                ),
                SimpleSimilaritySearchResult(
                    match = entity("2", setOf("Company"), mapOf("owner" to "alice")),
                    score = 0.8,
                ),
                SimpleSimilaritySearchResult(
                    match = entity("3", setOf("Person"), mapOf("owner" to "bob")),
                    score = 0.7,
                ),
                SimpleSimilaritySearchResult(
                    match = entity("4", setOf("Person"), mapOf("owner" to "alice")),
                    score = 0.6,
                ),
            )

            val filtered = InMemoryPropertyFilter.filterResults(
                results,
                metadataFilter = PropertyFilter.Eq("owner", "alice"),
                entityFilter = EntityFilter.hasAnyLabel("Person"),
                entitiesOnly = true,
            )

            assertEquals(listOf("1", "4"), filtered.map { it.match.id })
        }
    }
}
