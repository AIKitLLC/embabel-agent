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
package com.embabel.agent.a2a.server

import com.embabel.agent.core.AgentPlatform
import com.embabel.agent.core.Goal
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies the goal filtering hot path used to build agent card skills.
 */
class EmbabelServerGoalsAgentCardHandlerTest {

    private fun goal(name: String) = Goal(
        name = name,
        description = "Goal $name",
        outputType = null,
    )

    private fun handler(
        goals: Set<Goal>,
        goalFilter: GoalFilter,
    ): EmbabelServerGoalsAgentCardHandler {
        val agentPlatform = mockk<AgentPlatform>(relaxed = true)
        every { agentPlatform.name } returns "test-platform"
        every { agentPlatform.description } returns "Test platform"
        every { agentPlatform.goals } returns goals
        return EmbabelServerGoalsAgentCardHandler(
            agentPlatform = agentPlatform,
            a2ARequestHandler = mockk(relaxed = true),
            goalFilter = goalFilter,
        )
    }

    @Test
    fun `filters goals preserving iteration order`() {
        val goals = linkedSetOf(goal("alpha"), goal("beta"), goal("gamma"), goal("delta"))

        val card = handler(goals) { it.name.startsWith("a") || it.name == "gamma" }
            .agentCard("http", "localhost", 8080)

        assertEquals(
            listOf("test-platform_goal_alpha", "test-platform_goal_gamma"),
            card.skills.map { it.id },
        )
        assertEquals(listOf("alpha", "gamma"), card.skills.map { it.name })
    }

    @Test
    fun `returns no skills when no goal matches the filter`() {
        val card = handler(linkedSetOf(goal("alpha"))) { false }
            .agentCard("http", "localhost", 8080)

        assertTrue(card.skills.isEmpty())
    }

    @Test
    fun `exposes every goal when filter accepts all`() {
        val goals = linkedSetOf(goal("alpha"), goal("beta"))

        val card = handler(goals) { true }
            .agentCard("http", "localhost", 8080)

        assertEquals(listOf("alpha", "beta"), card.skills.map { it.name })
    }
}
