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

import com.embabel.agent.core.ToolConsumer
import com.embabel.agent.core.ToolGroupRequirement
import com.embabel.agent.spi.support.RegistryToolGroupResolver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ToolNamingStrategyTest {

    @Test
    fun `LEGACY_NAME_ONLY preserves tool name regardless of owner`() {
        assertEquals("search", ToolNamingStrategy.LEGACY_NAME_ONLY.nameFor("AgentA", "search"))
        assertEquals("search", ToolNamingStrategy.LEGACY_NAME_ONLY.nameFor("com.acme.AgentA", "search"))
        assertEquals("search", ToolNamingStrategy.LEGACY_NAME_ONLY.nameFor(null, "search"))
    }

    @Test
    fun `FULLY_QUALIFIED qualifies owner readably without hex encoding`() {
        assertEquals("AgentA-search", ToolNamingStrategy.FULLY_QUALIFIED.nameFor("AgentA", "search"))
        assertEquals(
            "com_acme_SearchAgent-search",
            ToolNamingStrategy.FULLY_QUALIFIED.nameFor("com.acme.SearchAgent", "search"),
        )
        assertEquals("search", ToolNamingStrategy.FULLY_QUALIFIED.nameFor(null, "search"))
        assertEquals("search", ToolNamingStrategy.FULLY_QUALIFIED.nameFor("   ", "search"))
    }

    @Test
    fun `nameFor fails fast on invalid characters or length over 64`() {
        assertThrows(IllegalArgumentException::class.java) {
            ToolNamingStrategy.FULLY_QUALIFIED.nameFor("AgentA", "bad.tool")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ToolNamingStrategy.LEGACY_NAME_ONLY.nameFor("AgentA", "bad tool")
        }

        val exact64 = "a".repeat(ToolNamingStrategy.MAX_NAME_LENGTH)
        assertEquals(exact64, ToolNamingStrategy.LEGACY_NAME_ONLY.nameFor(null, exact64))

        val tooLong = "a".repeat(ToolNamingStrategy.MAX_NAME_LENGTH + 1)
        assertThrows(IllegalArgumentException::class.java) {
            ToolNamingStrategy.LEGACY_NAME_ONLY.nameFor(null, tooLong)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ToolNamingStrategy.FULLY_QUALIFIED.nameFor("VeryLongOwnerName".repeat(4), "search")
        }
    }

    @Test
    fun `ToolNamingOptions resolves explicit backward-compatibility mappings with deterministic precedence`() {
        val options = ToolNamingOptions(
            strategy = ToolNamingStrategy.FULLY_QUALIFIED,
            nameMappings = mapOf(
                "AgentA-search" to "legacy_search_v1",
                "search" to "fallback_search",
            ),
        )
        assertEquals(
            "legacy_search_v1",
            options.resolveMappedName(computedName = "AgentA-search", legacyName = "myapp_AgentA_search", bareName = "search"),
        )
        assertEquals(
            "fallback_search",
            options.resolveMappedName(computedName = "AgentB-search", legacyName = "myapp_AgentB_search", bareName = "search"),
        )
    }

    @Test
    fun `applyNaming supports FQN, explicit mappings, and safe backward-compatible legacy aliases`() {
        val searchTool = Tool.of(name = "search", description = "Search docs") { Tool.Result.text("found:$it") }
        val fetchTool = Tool.of(name = "fetch", description = "Fetch doc") { Tool.Result.text("fetched:$it") }

        val options = ToolNamingOptions(
            strategy = ToolNamingStrategy.FULLY_QUALIFIED,
            publishLegacyAliases = true,
            nameMappings = mapOf("AgentA-fetch" to "pinned_fetch"),
        )

        val named = ToolNamingStrategy.applyNaming(listOf(searchTool, fetchTool), ownerName = "AgentA", options = options)
        val byName = named.associateBy { it.definition.name }

        assertEquals(
            setOf("AgentA-search", "pinned_fetch", "search", "fetch"),
            byName.keys,
        )
        assertEquals(Tool.Result.text("found:q"), byName.getValue("AgentA-search").call("q"))
        assertEquals(Tool.Result.text("found:q"), byName.getValue("search").call("q"))
        assertEquals(Tool.Result.text("fetched:1"), byName.getValue("pinned_fetch").call("1"))
        assertEquals(Tool.Result.text("fetched:1"), byName.getValue("fetch").call("1"))
    }

    @Test
    fun `applyNaming fails fast on duplicate mapped primary names`() {
        val t1 = Tool.of(name = "alpha", description = "A") { Tool.Result.text("a") }
        val t2 = Tool.of(name = "beta", description = "B") { Tool.Result.text("b") }
        val colliding = ToolNamingOptions(
            strategy = ToolNamingStrategy.FULLY_QUALIFIED,
            nameMappings = mapOf(
                "AgentA-alpha" to "same_target",
                "AgentA-beta" to "same_target",
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            ToolNamingStrategy.applyNaming(listOf(t1, t2), ownerName = "AgentA", options = colliding)
        }
    }

    @Test
    fun `ToolConsumer resolveTools overload applies FQN and backward aliases without changing LlmInteraction`() {
        val searchTool = Tool.of(name = "search", description = "Search") { Tool.Result.text("ok") }
        val consumer = object : ToolConsumer {
            override val name: String = "testConsumer"
            override val tools: List<Tool> = listOf(searchTool)
            override val toolGroups: Set<ToolGroupRequirement> = emptySet()
        }
        val resolver = RegistryToolGroupResolver(name = "noop", toolGroups = emptyList())

        val defaultResolved = ToolConsumer.resolveTools(consumer, resolver)
        assertEquals(listOf("search"), defaultResolved.map { it.definition.name })

        val fqnWithAlias = ToolConsumer.resolveTools(
            toolConsumer = consumer,
            toolGroupResolver = resolver,
            toolNamingOptions = ToolNamingOptions(
                strategy = ToolNamingStrategy.FULLY_QUALIFIED,
                publishLegacyAliases = true,
            ),
            ownerName = "com.acme.ResearchAgent",
        )
        assertEquals(
            listOf("com_acme_ResearchAgent-search", "search"),
            fqnWithAlias.map { it.definition.name },
        )
        assertTrue(fqnWithAlias.all { it.call("{}") == Tool.Result.text("ok") })
    }
}
