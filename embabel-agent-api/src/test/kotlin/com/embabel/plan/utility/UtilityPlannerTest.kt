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
package com.embabel.plan.utility

import com.embabel.plan.common.condition.ConditionAction
import com.embabel.plan.common.condition.ConditionDetermination
import com.embabel.plan.common.condition.ConditionGoal
import com.embabel.plan.common.condition.WorldStateDeterminer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Deterministic behavioral coverage for [UtilityPlanner.planToGoal],
 * exercising the fused single-pass action filtering/sorting/selection
 * path introduced to remove chained intermediate collections from the
 * planning hot path.
 */
class UtilityPlannerTest {

    @Test
    fun `selects highest netValue achievable action`() {
        val low = ConditionAction(
            name = "low",
            preconditions = mapOf("ready" to ConditionDetermination.TRUE),
            effects = mapOf("did_low" to ConditionDetermination.TRUE),
            cost = { 0.4 },
            value = { 0.5 }, // netValue 0.1
        )
        val high = ConditionAction(
            name = "high",
            preconditions = mapOf("ready" to ConditionDetermination.TRUE),
            effects = mapOf("did_high" to ConditionDetermination.TRUE),
            cost = { 0.05 },
            value = { 1.5 }, // netValue 1.45
        )
        val goal = ConditionGoal(
            name = UtilityPlanner.NIRVANA,
            preconditions = mapOf("__unobtanium__" to ConditionDetermination.TRUE),
        )
        val planner = UtilityPlanner(
            WorldStateDeterminer.fromMap(mapOf("ready" to ConditionDetermination.TRUE)),
        )

        val plan = planner.planToGoal(listOf(low, high), goal)

        assertNotNull(plan)
        assertEquals(1, plan!!.actions.size)
        assertEquals("high", plan.actions[0].name)
    }

    @Test
    fun `skips unachievable actions`() {
        val achievable = ConditionAction(
            name = "achievable",
            preconditions = mapOf("ready" to ConditionDetermination.TRUE),
            effects = mapOf("did" to ConditionDetermination.TRUE),
            cost = { 0.1 },
            value = { 1.0 },
        )
        val blocked = ConditionAction(
            name = "blocked",
            preconditions = mapOf("never" to ConditionDetermination.TRUE),
            effects = mapOf("ignored" to ConditionDetermination.TRUE),
            cost = { 0.1 },
            value = { 5.0 }, // highest value, but not achievable
        )
        val goal = ConditionGoal(
            name = UtilityPlanner.NIRVANA,
            preconditions = mapOf("__unobtanium__" to ConditionDetermination.TRUE),
        )
        val planner = UtilityPlanner(
            WorldStateDeterminer.fromMap(mapOf("ready" to ConditionDetermination.TRUE)),
        )

        val plan = planner.planToGoal(listOf(blocked, achievable), goal)

        assertNotNull(plan)
        assertEquals("achievable", plan!!.actions[0].name)
    }

    @Test
    fun `nirvana with no achievable actions returns null`() {
        val goal = ConditionGoal(
            name = UtilityPlanner.NIRVANA,
            preconditions = mapOf("__unobtanium__" to ConditionDetermination.TRUE),
        )
        val planner = UtilityPlanner(WorldStateDeterminer.fromMap(emptyMap()))

        val plan = planner.planToGoal(emptyList(), goal)

        assertNull(plan)
    }

    @Test
    fun `single-step goal achievement returns the reaching action`() {
        val finisher = ConditionAction(
            name = "finisher",
            preconditions = mapOf("ready" to ConditionDetermination.TRUE),
            effects = mapOf("goal" to ConditionDetermination.TRUE),
            cost = { 0.2 },
            value = { 1.0 },
        )
        val goal = ConditionGoal(
            name = "done",
            preconditions = mapOf("goal" to ConditionDetermination.TRUE),
        )
        val planner = UtilityPlanner(
            WorldStateDeterminer.fromMap(
                mapOf(
                    "ready" to ConditionDetermination.TRUE,
                    "goal" to ConditionDetermination.FALSE,
                ),
            ),
        )

        val plan = planner.planToGoal(listOf(finisher), goal)

        assertNotNull(plan)
        assertEquals(1, plan!!.actions.size)
        assertEquals("finisher", plan.actions[0].name)
    }

    @Test
    fun `already satisfied goal with no available actions returns empty plan`() {
        val goal = ConditionGoal(
            name = "done",
            preconditions = mapOf("goal" to ConditionDetermination.TRUE),
        )
        val planner = UtilityPlanner(
            WorldStateDeterminer.fromMap(mapOf("goal" to ConditionDetermination.TRUE)),
        )

        val plan = planner.planToGoal(emptyList(), goal)

        assertNotNull(plan)
        assertTrue(plan!!.actions.isEmpty())
    }

    @Test
    fun `selection path is deterministic across repeated calls`() {
        val actions = (0 until 8).map { i ->
            ConditionAction(
                name = "action-$i",
                preconditions = mapOf("ready" to ConditionDetermination.TRUE),
                effects = mapOf("did-$i" to ConditionDetermination.TRUE),
                cost = { 0.1 },
                value = { 1.0 + i }, // strictly increasing → action-7 wins
            )
        }
        val goal = ConditionGoal(
            name = UtilityPlanner.NIRVANA,
            preconditions = mapOf("__unobtanium__" to ConditionDetermination.TRUE),
        )
        val planner = UtilityPlanner(
            WorldStateDeterminer.fromMap(mapOf("ready" to ConditionDetermination.TRUE)),
        )

        repeat(3) {
            val plan = planner.planToGoal(actions, goal)
            assertNotNull(plan)
            assertEquals("action-7", plan!!.actions[0].name)
        }
    }

    @Test
    fun `perf bench measures optimized selection throughput`() {
        val actions = (0 until 16).map { i ->
            ConditionAction(
                name = "action-$i",
                preconditions = mapOf("ready" to ConditionDetermination.TRUE),
                effects = mapOf("did-$i" to ConditionDetermination.TRUE),
                cost = { 0.1 },
                value = { 0.9 + i },
            )
        }
        val goal = ConditionGoal(
            name = UtilityPlanner.NIRVANA,
            preconditions = mapOf("__unobtanium__" to ConditionDetermination.TRUE),
        )
        val planner = UtilityPlanner(
            WorldStateDeterminer.fromMap(mapOf("ready" to ConditionDetermination.TRUE)),
        )

        // Warmup
        repeat(5_000) { planner.planToGoal(actions, goal) }

        val iterations = 20_000
        var last: Any? = null
        val start = System.nanoTime()
        repeat(iterations) { last = planner.planToGoal(actions, goal) }
        val totalNs = System.nanoTime() - start
        assertNotNull(last)
        println(
            "[PERF_BENCH] utility-planner-selection: iterations=$iterations total_ns=$totalNs " +
                "ns_per_call=${"%.1f".format(totalNs.toDouble() / iterations)}",
        )
    }
}
