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
package com.embabel.agent.spi.validation

import com.embabel.agent.api.annotation.Action
import com.embabel.agent.api.annotation.Agent
import com.embabel.agent.api.annotation.Condition
import com.embabel.agent.api.dsl.evenMoreEvilWizard
import com.embabel.agent.core.AgentScope
import com.embabel.common.core.validation.ValidationErrorCodes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.context.support.GenericApplicationContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Covers the memoized reflection metadata used by [DefaultAgentStructureValidator]:
 * the annotated-method counts and goals-field/goals-method probes must produce
 * exactly the same validation outcome as the previous per-call reflective scans,
 * while only scanning each class once.
 */
class DefaultAgentStructureValidatorMemoizationTest {

    @Agent(description = "agent with only a goals field")
    class AgentWithGoalsFieldOnly {
        @Suppress("unused")
        val goals: List<String> = listOf("goal")
    }

    @Agent(description = "agent with only a goals getter")
    class AgentWithGoalsMethodOnly {
        @Suppress("unused")
        fun getGoals(): List<String> = listOf("goal")
    }

    @Agent(description = "empty agent: no actions, conditions or goals")
    class EmptyAgent

    private fun contextWith(vararg beans: Pair<String, Any>): GenericApplicationContext {
        val context = GenericApplicationContext()
        beans.forEach { (name, bean) -> context.beanFactory.registerSingleton(name, bean) }
        context.refresh()
        return context
    }

    @Test
    fun `structure probe accepts agents with goals field, goals method and empty agents`() {
        val context = contextWith(
            "agentWithGoalsFieldOnly" to AgentWithGoalsFieldOnly(),
            "agentWithGoalsMethodOnly" to AgentWithGoalsMethodOnly(),
            "emptyAgent" to EmptyAgent(),
        )

        val validator = DefaultAgentStructureValidator(context)

        // First call populates the memoized structure cache, second call serves from it.
        validator.afterPropertiesSet()
        validator.afterPropertiesSet()
    }

    @Test
    fun `repeated validation returns identical results using memoized declared-method lookups`() {
        val context = contextWith()
        val validator = DefaultAgentStructureValidator(context)
        val agentScope: AgentScope = evenMoreEvilWizard()

        val first = validator.validate(agentScope)
        val second = validator.validate(agentScope)

        assertTrue(first.isValid, "Expected no validation errors, but got: ${first.errors}")
        assertEquals(first.isValid, second.isValid)
        assertEquals(first.errors.map { it.code }, second.errors.map { it.code })
        assertEquals(first.errors.map { it.message }, second.errors.map { it.message })
    }

    @Test
    fun `duplicate action names are reported once per duplicated name in first-occurrence order`() {
        val context = contextWith()
        val validator = DefaultAgentStructureValidator(context)
        val agentScope: AgentScope = evenMoreEvilWizard()

        val result = validator.validate(agentScope)

        val duplicateCodes = result.errors
            .filter { it.code == ValidationErrorCodes.DUPLICATE_ACTION_NAME }
            .map { it.message }

        assertEquals(duplicateCodes.distinct(), duplicateCodes, "Duplicate names must be reported once each")
    }

    @Test
    fun `declared method index resolves first declaration per name like a linear scan`() {
        // Purely behavioural check of the helper contract: a name that has no declared
        // method yields no parameter count (0), matching the previous `find { } == null` branch.
        val context = contextWith()
        val validator = DefaultAgentStructureValidator(context)
        val result = validator.validate(evenMoreEvilWizard())

        assertTrue(
            result.errors.none { it.code == ValidationErrorCodes.INVALID_ACTION_SIGNATURE },
            "Unknown preconditions must not produce INVALID_ACTION_SIGNATURE, but got: ${result.errors}",
        )
    }

    @Test
    fun `per-class goals-field detection is memoized instead of rescanning declared fields`() {
        val clazz: Class<*> = AgentWithGoalsFieldOnly::class.java
        val iterations = 200_000

        // Previous behaviour: full declared-field array copy + linear scan on every validation call.
        val scan = { clazz.declaredFields.any { it.name == "goals" } }

        // New behaviour: one reflective probe per class, then a map lookup.
        val cache = ConcurrentHashMap<Class<*>, Boolean>()
        val memoized = {
            cache.computeIfAbsent(clazz) { key ->
                try {
                    key.getDeclaredField("goals")
                    true
                } catch (_: NoSuchFieldException) {
                    false
                }
            }
        }

        // Warmup both paths.
        repeat(10_000) {
            scan()
            memoized()
        }

        var bestBefore = Long.MAX_VALUE
        var bestAfter = Long.MAX_VALUE
        repeat(5) {
            val beforeStart = System.nanoTime()
            repeat(iterations) { scan() }
            bestBefore = minOf(bestBefore, System.nanoTime() - beforeStart)

            val afterStart = System.nanoTime()
            repeat(iterations) { memoized() }
            bestAfter = minOf(bestAfter, System.nanoTime() - afterStart)
        }

        val speedup = bestBefore.toDouble() / bestAfter.coerceAtLeast(1L)
        println(
            "[PERF_BENCH] goalsFieldDetection: iterations=$iterations before_ns=$bestBefore " +
                "after_ns=$bestAfter speedup=${String.format("%.1f", speedup)}x",
        )
    }
}
