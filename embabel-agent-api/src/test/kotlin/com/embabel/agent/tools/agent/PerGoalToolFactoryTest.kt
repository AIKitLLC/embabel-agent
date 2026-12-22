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
package com.embabel.agent.tools.agent

import com.embabel.agent.api.common.autonomy.Autonomy
import com.embabel.agent.api.dsl.evenMoreEvilWizard
import com.embabel.agent.api.dsl.evenMoreEvilWizardWithStructuredInput
import com.embabel.agent.api.dsl.exportedEvenMoreEvilWizard
import com.embabel.agent.api.dsl.userInputToFrogOrPersonBranch
import com.embabel.agent.test.integration.IntegrationTestUtils
import com.embabel.agent.test.integration.RandomRanker
import com.embabel.agent.test.integration.forAutonomyTesting
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test


class PerGoalToolFactoryTest {

    @Test
    fun `platformTools includes HITL tools with expected names`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        agentPlatform.deploy(exportedEvenMoreEvilWizard())
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val factory = PerGoalToolFactory(autonomy, "testApp")

        val platformToolNames = factory.platformTools.map { it.definition.name }
        assertTrue(
            platformToolNames.contains(CONFIRMATION_TOOL_NAME),
            "Platform tools should include '$CONFIRMATION_TOOL_NAME': $platformToolNames"
        )
        assertTrue(
            platformToolNames.contains(FORM_SUBMISSION_TOOL_NAME),
            "Platform tools should include '$FORM_SUBMISSION_TOOL_NAME': $platformToolNames"
        )
        assertEquals(2, factory.platformTools.size, "Should have exactly 2 platform tools")
    }

    @Test
    fun `allTools includes both goal tools and platform tools`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        agentPlatform.deploy(exportedEvenMoreEvilWizard())
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val factory = PerGoalToolFactory(autonomy, "testApp")

        val allTools = factory.allTools(remoteOnly = false, listeners = emptyList())
        val allToolNames = allTools.map { it.definition.name }

        // Should contain goal tools
        assertTrue(allToolNames.any { !it.startsWith("_") && it != FORM_SUBMISSION_TOOL_NAME },
            "Should contain at least one goal tool")
        // Should also contain platform tools
        assertTrue(allToolNames.contains(CONFIRMATION_TOOL_NAME),
            "allTools should include '$CONFIRMATION_TOOL_NAME'")
        assertTrue(allToolNames.contains(FORM_SUBMISSION_TOOL_NAME),
            "allTools should include '$FORM_SUBMISSION_TOOL_NAME'")
    }

    @Test
    fun `test local export by default`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        agentPlatform.deploy(evenMoreEvilWizard())
        agentPlatform.deploy(userInputToFrogOrPersonBranch())
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val provider = PerGoalToolFactory(autonomy, "testApp")

        val tools = provider.allTools(remoteOnly = false, listeners = emptyList())
        assertEquals(
            3, tools.size,
            "Should not have 1 tool with no export defined: have ${tools.map { it.definition.name }}"
        )
    }

    @Test
    fun `test no remote export by default`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        agentPlatform.deploy(evenMoreEvilWizard())
        agentPlatform.deploy(userInputToFrogOrPersonBranch())
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val provider = PerGoalToolFactory(autonomy, "testApp")

        val tools = provider.allTools(remoteOnly = true, listeners = emptyList())
        assertEquals(
            0,
            tools.size,
            "Should not have any tools with no export defined: ${tools.map { it.definition.name }}"
        )
    }

    @Test
    fun `test explicit remote export`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        agentPlatform.deploy(exportedEvenMoreEvilWizard())
        agentPlatform.deploy(userInputToFrogOrPersonBranch())
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val provider = PerGoalToolFactory(autonomy, "testApp")

        val tools = provider.allTools(remoteOnly = true, listeners = emptyList())
        assertEquals(
            3,
            tools.size,
            "Should have tools with export defined: ${tools.map { it.definition.name }}"
        )
    }

    @Test
    fun `test user input function per goal`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        agentPlatform.deploy(exportedEvenMoreEvilWizard())
        agentPlatform.deploy(userInputToFrogOrPersonBranch())
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val provider = PerGoalToolFactory(autonomy, "testApp")

        val tools = provider.allTools(remoteOnly = false, listeners = emptyList())

        assertNotNull(tools)
        assertEquals(
            autonomy.agentPlatform.goals.size + 1,
            tools.size,
            "Should have one tool per goal plus continue"
        )

        for (tool in tools) {
            assertFalse(
                tool.definition.inputSchema.toJsonSchema().contains("timestamp"),
                "Tool should not have timestamp in input schema: ${tool.definition.inputSchema.toJsonSchema()}"
            )
            val toolDefinition = tool.definition
            if (tool.definition.name
                    .contains(FORM_SUBMISSION_TOOL_NAME) || tool.definition.name
                    .contains(CONFIRMATION_TOOL_NAME)
            ) {
                // This is a special case
                break
            }
            val goal = autonomy.agentPlatform.goals.find { tool.definition.name.contains(it.name) }
            assertNotNull(
                goal,
                "Tool should correspond to a platform goal: Offending tool: $tool"
            )
            assertNotNull(tool.definition.inputSchema.toJsonSchema(), "Should have generated schema")
        }
    }

    @Test
    fun `test structured input type function for goal`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        agentPlatform.deploy(evenMoreEvilWizardWithStructuredInput())
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val provider = PerGoalToolFactory(autonomy, "testApp")
        val tools = provider.allTools(remoteOnly = false, listeners = emptyList())

        assertNotNull(tools)
        assertEquals(
            2 + 1, // 2 functions for the goal + 1 continuation
            tools.size,
            "Should have 2 tools for the one goal plus continuation: Have ${tools.map { it.definition.name }}"
        )

        // Tools should have distinct names
        val toolNames = tools.map { it.definition.name }
        assertEquals(
            toolNames.toSet().size,
            toolNames.size,
            "Tools should have distinct names: $toolNames"
        )

        for (tool in tools) {
            if (tool.definition.name
                    .contains(FORM_SUBMISSION_TOOL_NAME) || tool.definition.name
                    .contains(CONFIRMATION_TOOL_NAME)
            ) {
                // This is a special case
                break
            }

            assertFalse(
                tool.definition.inputSchema.toJsonSchema().contains("timestamp"),
                "Tool should not have timestamp in input schema: ${tool.definition.inputSchema.toJsonSchema()}"
            )
            val toolDefinition = tool.definition
            val goalName = toolDefinition.name
            val goal = autonomy.agentPlatform.goals.find { toolDefinition.name.contains(it.name) }
            assertNotNull(
                goal,
                "Tool should correspond to a platform goal: $goalName, Offending tool: ${tool.definition.name}",
            )
            assertNotNull(tool.definition.inputSchema.toJsonSchema(), "Should have generated schema")
        }
    }

    private data class OrderInput(val id: String)

    private data class SearchResult(val summary: String)

    @Test
    fun `FULLY_QUALIFIED publishes distinct tools for two agents sharing a goal name and multi-input discriminators`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        val agentA = com.embabel.agent.api.dsl.agent("AgentA", description = "A") {
            goal(
                name = "com.acme.AgentA.search",
                description = "Search A",
                satisfiedBy = SearchResult::class,
                export = com.embabel.agent.core.Export(
                    remote = true,
                    startingInputTypes = setOf(
                        com.embabel.agent.domain.io.UserInput::class.java,
                        OrderInput::class.java,
                    ),
                ),
            )
        }
        val agentB = com.embabel.agent.api.dsl.agent("AgentB", description = "B") {
            goal(
                name = "com.acme.AgentB.search",
                description = "Search B",
                satisfiedBy = SearchResult::class,
                export = com.embabel.agent.core.Export(
                    remote = true,
                    startingInputTypes = setOf(com.embabel.agent.domain.io.UserInput::class.java),
                ),
            )
        }
        agentPlatform.deploy(agentA)
        agentPlatform.deploy(agentB)
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val factory = PerGoalToolFactory(
            autonomy = autonomy,
            applicationName = "myapp",
            toolNamingStrategy = com.embabel.agent.api.tool.ToolNamingStrategy.FULLY_QUALIFIED,
        )

        val names = factory.goalTools(remoteOnly = true, listeners = emptyList()).map { it.definition.name }.toSet()
        assertEquals(
            setOf("AgentA-search-UserInput", "AgentA-search-OrderInput", "AgentB-search"),
            names,
        )
    }

    @Test
    fun `FULLY_QUALIFIED supports backward nameMappings and safe unambiguous publishLegacyAliases`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        val agentA = com.embabel.agent.api.dsl.agent("AgentA", description = "A") {
            goal(
                name = "done",
                description = "Done A",
                satisfiedBy = SearchResult::class,
                export = com.embabel.agent.core.Export(
                    remote = true,
                    startingInputTypes = setOf(com.embabel.agent.domain.io.UserInput::class.java),
                ),
            )
        }
        val agentB = com.embabel.agent.api.dsl.agent("AgentB", description = "B") {
            goal(
                name = "done",
                description = "Done B",
                satisfiedBy = SearchResult::class,
                export = com.embabel.agent.core.Export(
                    remote = true,
                    startingInputTypes = setOf(com.embabel.agent.domain.io.UserInput::class.java),
                ),
            )
        }
        val solo = com.embabel.agent.api.dsl.agent("SoloAgent", description = "Solo") {
            goal(
                name = "uniqueGoal",
                description = "Unique goal",
                satisfiedBy = SearchResult::class,
                export = com.embabel.agent.core.Export(
                    remote = true,
                    startingInputTypes = setOf(com.embabel.agent.domain.io.UserInput::class.java),
                ),
            )
        }
        agentPlatform.deploy(agentA)
        agentPlatform.deploy(agentB)
        agentPlatform.deploy(solo)
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val options = com.embabel.agent.api.tool.ToolNamingOptions(
            strategy = com.embabel.agent.api.tool.ToolNamingStrategy.FULLY_QUALIFIED,
            publishLegacyAliases = true,
            nameMappings = mapOf("AgentA-done" to "legacy_agent_a_done"),
        )
        val factory = PerGoalToolFactory(
            autonomy = autonomy,
            applicationName = "myapp",
            toolNamingOptions = options,
        )

        val names = factory.goalTools(remoteOnly = true, listeners = emptyList()).map { it.definition.name }.toSet()
        assertEquals(
            setOf("legacy_agent_a_done", "AgentB-done", "SoloAgent-uniqueGoal", "myapp_uniqueGoal"),
            names,
            "Ambiguous myapp_done alias must be skipped while unambiguous myapp_uniqueGoal alias and mapped legacy_agent_a_done are published",
        )
    }

    @Test
    fun `FULLY_QUALIFIED fails fast on colliding explicit export names`() {
        val agentPlatform = IntegrationTestUtils.dummyAgentPlatform()
        val agentA = com.embabel.agent.api.dsl.agent("AgentA", description = "A") {
            goal(
                name = "goalA",
                description = "A",
                satisfiedBy = SearchResult::class,
                export = com.embabel.agent.core.Export(
                    name = "shared_export",
                    remote = true,
                    startingInputTypes = setOf(com.embabel.agent.domain.io.UserInput::class.java),
                ),
            )
        }
        val agentB = com.embabel.agent.api.dsl.agent("AgentB", description = "B") {
            goal(
                name = "goalB",
                description = "B",
                satisfiedBy = SearchResult::class,
                export = com.embabel.agent.core.Export(
                    name = "shared_export",
                    remote = true,
                    startingInputTypes = setOf(com.embabel.agent.domain.io.UserInput::class.java),
                ),
            )
        }
        agentPlatform.deploy(agentA)
        agentPlatform.deploy(agentB)
        val autonomy = Autonomy(agentPlatform, RandomRanker(), forAutonomyTesting())

        val factory = PerGoalToolFactory(
            autonomy = autonomy,
            applicationName = "myapp",
            toolNamingStrategy = com.embabel.agent.api.tool.ToolNamingStrategy.FULLY_QUALIFIED,
        )

        assertThrows(IllegalArgumentException::class.java) {
            factory.goalTools(remoteOnly = true, listeners = emptyList())
        }
    }

}
