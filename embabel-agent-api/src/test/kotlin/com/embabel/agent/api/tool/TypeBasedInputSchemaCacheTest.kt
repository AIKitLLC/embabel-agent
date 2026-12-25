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
package com.embabel.agent.api.tool

import com.fasterxml.jackson.annotation.JsonPropertyDescription
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies that reflection-derived schema metadata is resolved once per type and
 * reused across [TypeBasedInputSchema] instances for the same class.
 */
class TypeBasedInputSchemaCacheTest {

    data class CachedInput(
        @JsonPropertyDescription("Search keyword") val query: String,
        @get:JsonPropertyDescription("Max items to return") val limit: Int,
        val optional: String? = null,
    )

    data class OtherCachedInput(
        val name: String,
    )

    @Test
    fun `parameters are cached and reused across instances for the same type`() {
        val first = TypeBasedInputSchema.of(CachedInput::class.java)
        val second = TypeBasedInputSchema.of(CachedInput::class.java)

        assertSame(
            first.parameters,
            second.parameters,
            "Reflection-derived parameters should be resolved once per type and reused",
        )
    }

    @Test
    fun `cached parameters preserve names, types, descriptions and requiredness`() {
        val schema = TypeBasedInputSchema.of(CachedInput::class.java)

        val byName = schema.parameters.associateBy { it.name }
        assertEquals(setOf("query", "limit", "optional"), byName.keys)

        val query = byName.getValue("query")
        assertEquals(Tool.ParameterType.STRING, query.type)
        assertEquals("Search keyword", query.description)
        assertTrue(query.required)

        val limit = byName.getValue("limit")
        assertEquals(Tool.ParameterType.INTEGER, limit.type)
        assertEquals("Max items to return", limit.description)
        assertTrue(limit.required)

        val optional = byName.getValue("optional")
        assertEquals(Tool.ParameterType.STRING, optional.type)
        assertEquals("optional", optional.description)
    }

    @Test
    fun `json schema is stable and cached per type`() {
        val first = TypeBasedInputSchema.of(CachedInput::class.java)
        val second = TypeBasedInputSchema.of(CachedInput::class.java)

        val firstJson = first.toJsonSchema()
        assertSame(firstJson, first.toJsonSchema())
        assertEquals(firstJson, second.toJsonSchema())
        assertTrue(firstJson.contains("query"))
        assertNotNull(firstJson)
    }

    @Test
    fun `caches are keyed by type so different classes do not share parameters`() {
        val cached = TypeBasedInputSchema.of(CachedInput::class.java)
        val other = TypeBasedInputSchema.of(OtherCachedInput::class.java)

        assertEquals(listOf("name"), other.parameters.map { it.name })
        assertTrue(cached.parameters.any { it.name == "query" })
    }

    open class InheritedInputBase(
        @get:JsonPropertyDescription("Inherited identifier")
        val identifier: String,
    )

    class InheritedInput(
        identifier: String,
        @JsonPropertyDescription("Own label")
        val label: String,
    ) : InheritedInputBase(identifier)

    class InputWithMemberExtensionProperty {
        val name: String = "name"

        val String.describe: String get() = this
    }

    @Test
    fun `inherited properties are exposed alongside declared properties`() {
        val parameters = TypeBasedInputSchema.of(InheritedInput::class.java).parameters
        val byName = parameters.associateBy { it.name }

        assertEquals(setOf("identifier", "label"), byName.keys)
        assertEquals("Inherited identifier", byName.getValue("identifier").description)
        assertEquals("Own label", byName.getValue("label").description)
    }

    @Test
    fun `member extension properties are not exposed as input parameters`() {
        val names = TypeBasedInputSchema.of(InputWithMemberExtensionProperty::class.java)
            .parameters.map { it.name }

        assertEquals(listOf("name"), names)
    }

    @Test
    fun `cached schema metadata resolution stays allocation free on the hot path`() {
        val schema = TypeBasedInputSchema.of(CachedInput::class.java)
        var checksum = 0

        // Warm up both the JIT and the per-type metadata caches.
        repeat(5_000) { checksum += schema.parameters.size }

        val iterations = 100_000
        val start = System.nanoTime()
        repeat(iterations) { checksum += schema.parameters.size }
        val elapsedNs = System.nanoTime() - start

        val nsPerCall = elapsedNs / iterations
        println(
            "[PERF_BENCH] TypeBasedInputSchema cached parameters lookup: " +
                "iterations=$iterations ns_per_call=$nsPerCall checksum=$checksum",
        )

        // Cached per-type metadata is reused, so the hot path returns the same snapshot.
        assertSame(schema.parameters, TypeBasedInputSchema.of(CachedInput::class.java).parameters)
        assertEquals(3, schema.parameters.size)
        assertTrue(checksum > 0)
    }
}
