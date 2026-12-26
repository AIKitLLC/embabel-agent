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
package com.embabel.agent.api.common.scope

import com.embabel.agent.api.annotation.Action
import com.embabel.agent.api.annotation.Agent
import com.embabel.agent.api.common.MulticastStuckHandler
import com.embabel.agent.api.common.StuckHandler
import com.embabel.agent.api.common.StuckHandlerResult
import com.embabel.agent.api.common.StuckHandlingResultCode
import com.embabel.agent.core.AgentProcess
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Behavioral equivalence tests for the single-pass implementation of
 * [AgentScopeBuilder.fromInstances], covering actions/goals/conditions
 * aggregation, goal dedup, stuck handler combination, error cases and a
 * deterministic performance micro-benchmark.
 */
class AgentScopeBuilderEquivalenceTest {

    @Agent(description = "First fixture agent")
    class FirstTestAgent {
        data class FirstGoal(val result: String)

        @Action(description = "First action")
        fun firstAction(): FirstGoal = FirstGoal("first")
    }

    @Agent(description = "Second fixture agent with stuck handler")
    class SecondTestAgent : StuckHandler {
        data class SecondGoal(val result: String)

        @Action(description = "Second action")
        fun secondAction(): SecondGoal = SecondGoal("second")

        override fun handleStuck(agentProcess: AgentProcess): StuckHandlerResult =
            StuckHandlerResult(
                message = "Handled",
                handler = this,
                code = StuckHandlingResultCode.REPLAN,
                agentProcess = agentProcess,
            )
    }

    @Agent(description = "Third fixture agent with stuck handler")
    class ThirdTestAgent : StuckHandler {
        data class ThirdGoal(val result: String)

        @Action(description = "Third action")
        fun thirdAction(): ThirdGoal = ThirdGoal("third")

        override fun handleStuck(agentProcess: AgentProcess): StuckHandlerResult =
            StuckHandlerResult(
                message = "Handled",
                handler = this,
                code = StuckHandlingResultCode.NO_RESOLUTION,
                agentProcess = agentProcess,
            )
    }

    @Test
    fun `fromInstances combines actions goals and conditions in encounter order`() {
        val first = FirstTestAgent()
        val second = SecondTestAgent()
        val singleFirst = AgentScopeBuilder.fromInstance(first).createAgentScope()
        val singleSecond = AgentScopeBuilder.fromInstance(second).createAgentScope()

        val combined = AgentScopeBuilder.fromInstances(first, second).createAgentScope()

        assertEquals("combined-scope", combined.name)
        assertEquals("Combined scope from 2 instances", combined.description)
        assertEquals(
            singleFirst.actions.map { it.name } + singleSecond.actions.map { it.name },
            combined.actions.map { it.name },
            "Actions must be flattened preserving encounter order",
        )
        assertEquals(
            (singleFirst.goals.map { it.name } + singleSecond.goals.map { it.name }).distinct(),
            combined.goals.map { it.name },
            "Goal encounter order must match the previous flatMap+toSet ordering",
        )
        assertEquals(
            (singleFirst.conditions.map { it.name } + singleSecond.conditions.map { it.name }).distinct(),
            combined.conditions.map { it.name },
        )
    }

    @Test
    fun `fromInstances preserves a single stuck handler by identity`() {
        val second = SecondTestAgent()
        val combined = AgentScopeBuilder.fromInstances(FirstTestAgent(), second).createAgentScope()

        assertSame(second, combined.stuckHandler)
    }

    @Test
    fun `fromInstances multicasts multiple stuck handlers`() {
        val combined = AgentScopeBuilder.fromInstances(SecondTestAgent(), ThirdTestAgent()).createAgentScope()

        assertTrue(
            combined.stuckHandler is MulticastStuckHandler,
            "Multiple stuck handlers must be combined into a MulticastStuckHandler",
        )
    }

    @Test
    fun `fromInstances with no stuck handlers yields null`() {
        val combined = AgentScopeBuilder.fromInstances(FirstTestAgent(), FirstTestAgent()).createAgentScope()

        assertNull(combined.stuckHandler)
    }

    @Test
    fun `fromInstances deduplicates repeated goals and conditions by name`() {
        val first = FirstTestAgent()
        val single = AgentScopeBuilder.fromInstance(first).createAgentScope()
        val combined = AgentScopeBuilder.fromInstances(first, first).createAgentScope()

        assertEquals(
            single.goals.map { it.name }.distinct(),
            combined.goals.map { it.name }.distinct(),
        )
        assertEquals(
            single.conditions.map { it.name }.distinct(),
            combined.conditions.map { it.name }.distinct(),
        )
        assertEquals(
            single.actions.size * 2,
            combined.actions.size,
            "Actions are concatenated, not deduplicated",
        )
    }

    @Test
    fun `fromInstances rejects instances without agent metadata`() {
        val ex = assertFailsWith<IllegalArgumentException> {
            AgentScopeBuilder.fromInstances(FirstTestAgent(), "not an agent").createAgentScope()
        }
        assertTrue(ex.message!!.contains("does not have agent metadata"))
    }

    @Test
    fun `fromInstances with no instances creates an empty combined scope`() {
        val combined = AgentScopeBuilder.fromInstances().createAgentScope()

        assertEquals("combined-scope", combined.name)
        assertEquals("Combined scope from 0 instances", combined.description)
        assertTrue(combined.actions.isEmpty())
        assertTrue(combined.goals.isEmpty())
        assertTrue(combined.conditions.isEmpty())
        assertNull(combined.stuckHandler)
    }

    @Test
    fun `PERF_BENCH goal and condition flattening baseline vs single pass`() {
        val scope = AgentScopeBuilder.fromInstance(SecondTestAgent()).createAgentScope()
        val scopes = List(32) { scope }

        // Baseline: eager flattening via flatMap creating intermediate lists,
        // then copying goals/conditions into sets.
        fun baseline(): Int {
            val actions = scopes.flatMap { it.actions }
            val goals = scopes.flatMap { it.goals }.toSet()
            val conditions = scopes.flatMap { it.conditions }.toSet()
            return actions.size + goals.size + conditions.size
        }

        // Optimized: single-pass fused accumulation into a list and linked sets.
        fun optimized(): Int {
            val actions = ArrayList<Any>()
            val goals = LinkedHashSet<Any>()
            val conditions = LinkedHashSet<Any>()
            for (s in scopes) {
                actions.addAll(s.actions)
                goals.addAll(s.goals)
                conditions.addAll(s.conditions)
            }
            return actions.size + goals.size + conditions.size
        }

        var checksum = 0
        repeat(2_000) { checksum += baseline() + optimized() }

        val iterations = 10_000
        val startBaseline = System.nanoTime()
        repeat(iterations) { checksum += baseline() }
        val baselineNs = System.nanoTime() - startBaseline

        val startOptimized = System.nanoTime()
        repeat(iterations) { checksum += optimized() }
        val optimizedNs = System.nanoTime() - startOptimized

        assertEquals(baseline(), optimized())
        val speedup = baselineNs.toDouble() / optimizedNs.coerceAtLeast(1L)
        println(
            "[PERF_BENCH] scope-flatten: before_ns=$baselineNs after_ns=$optimizedNs " +
                "speedup=${"%.2f".format(speedup)}x checksum=$checksum",
        )
    }
}
