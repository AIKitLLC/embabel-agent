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
package com.embabel.agent.spi.loop.support

import com.embabel.agent.api.tool.Tool
import com.embabel.agent.api.tool.ToolCallContext
import com.embabel.agent.api.tool.callback.AfterToolCallContext
import com.embabel.agent.api.tool.callback.BeforeToolCallContext
import com.embabel.agent.api.tool.callback.ToolCallInspector
import com.embabel.agent.spi.loop.MockTool
import com.embabel.agent.spi.loop.ToolCallResult
import com.embabel.agent.spi.loop.ToolInjectionContext
import com.embabel.agent.spi.loop.ToolInjectionResult
import com.embabel.agent.spi.loop.ToolInjectionStrategy
import com.embabel.chat.ToolCall
import com.embabel.chat.UserMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper

class ToolExecutionSupportTest {

    @Test
    fun `executeTool returns content and publishes callbacks`() {
        val callbacks = mutableListOf<String>()
        val inspector = object : ToolCallInspector {
            override fun beforeToolCall(context: BeforeToolCallContext) {
                callbacks += "before:${context.toolCall.name}"
            }

            override fun afterToolCall(context: AfterToolCallContext) {
                callbacks += "after:${context.resultAsString}"
            }
        }
        val tool = MockTool("lookup", "Lookup") { Tool.Result.text("found") }

        val executed = executeTool(
            tool = tool,
            toolCall = ToolCall("call-1", "lookup", "{}"),
            toolCallContext = ToolCallContext.EMPTY,
            toolCallInspectors = listOf(inspector),
        )

        assertTrue(executed.result is Tool.Result.Text)
        assertEquals("found", executed.content)
        assertEquals(listOf("before:lookup", "after:found"), callbacks)
    }

    @Test
    fun `applyToolInjection shares decoration deduplication removal and JSON context semantics`() {
        val existing = MockTool("existing", "Existing") { Tool.Result.text("existing") }
        val removed = MockTool("removed", "Removed") { Tool.Result.text("removed") }
        val added = MockTool("added", "Added") { Tool.Result.text("added") }
        val decorated = MockTool("added", "Decorated") { Tool.Result.text("decorated") }
        val available = mutableListOf<Tool>(existing, removed)
        val injectedTools = mutableListOf<Tool>()
        val removedTools = mutableListOf<Tool>()
        var evaluatedContext: ToolInjectionContext? = null
        val strategy = object : ToolInjectionStrategy {
            override fun evaluate(context: ToolInjectionContext): ToolInjectionResult {
                evaluatedContext = context
                return ToolInjectionResult(
                    toolsToAdd = listOf(existing, added),
                    toolsToRemove = listOf(removed),
                )
            }
        }

        applyToolInjection(
            toolCall = ToolCall("call-1", "source", "{\"input\":true}"),
            resultContent = "{\"answer\":42}",
            conversationHistory = listOf(UserMessage("question")),
            availableTools = available,
            iteration = 3,
            injectionStrategy = strategy,
            objectMapper = jacksonObjectMapper(),
            toolDecorator = { if (it.definition.name == "added") decorated else it },
            injectedTools = injectedTools,
            removedTools = removedTools,
        )

        assertEquals(listOf("existing", "added"), available.map { it.definition.name })
        assertTrue(decorated === available.last())
        assertEquals(listOf(decorated), injectedTools)
        assertEquals(listOf(removed), removedTools)
        assertEquals(3, evaluatedContext?.iterationCount)
        assertEquals("source", evaluatedContext?.lastToolCall?.toolName)
        assertTrue(evaluatedContext?.lastToolCall?.resultObject is Map<*, *>)
    }

    /**
     * An exclusive unfold returns the loop's own tool list as toolsToRemove.
     * The removed tools must still be recorded after that list is emptied.
     */
    @Test
    fun `applyToolInjection records removed tools when toolsToRemove is the live tool list`() {
        val facade = MockTool("facade", "Facade") { Tool.Result.text("facade") }
        val sibling = MockTool("sibling", "Sibling") { Tool.Result.text("sibling") }
        val inner = MockTool("inner", "Inner") { Tool.Result.text("inner") }
        val available = mutableListOf<Tool>(facade, sibling)
        val removedTools = mutableListOf<Tool>()
        val strategy = object : ToolInjectionStrategy {
            override fun evaluate(context: ToolInjectionContext): ToolInjectionResult =
                ToolInjectionResult(toolsToAdd = listOf(inner), toolsToRemove = context.currentTools)
        }

        applyToolInjection(
            toolCall = ToolCall("call-1", "facade", "{}"),
            resultContent = "ok",
            conversationHistory = listOf(UserMessage("question")),
            availableTools = available,
            iteration = 1,
            injectionStrategy = strategy,
            objectMapper = jacksonObjectMapper(),
            toolDecorator = null,
            removedTools = removedTools,
        )

        assertEquals(listOf("inner"), available.map { it.definition.name })
        assertEquals(listOf("facade", "sibling"), removedTools.map { it.definition.name })
    }

    @Test
    fun `applyToolInjection filters existing and duplicate additions while decorating every candidate`() {
        val existing = MockTool("existing", "Existing") { Tool.Result.text("existing") }
        val firstDuplicate = MockTool("dup", "First") { Tool.Result.text("first") }
        val secondDuplicate = MockTool("dup", "Second") { Tool.Result.text("second") }
        val zeta = MockTool("zeta", "Zeta") { Tool.Result.text("zeta") }
        val alpha = MockTool("alpha", "Alpha") { Tool.Result.text("alpha") }
        val available = mutableListOf<Tool>(existing)
        val injectedTools = mutableListOf<Tool>()
        var decoratorCalls = 0
        val strategy = object : ToolInjectionStrategy {
            override fun evaluate(context: ToolInjectionContext): ToolInjectionResult =
                ToolInjectionResult(
                    toolsToAdd = listOf(zeta, existing, firstDuplicate, alpha, secondDuplicate),
                )
        }

        applyToolInjection(
            toolCall = ToolCall("call-1", "source", "{}"),
            resultContent = "ok",
            conversationHistory = listOf(UserMessage("question")),
            availableTools = available,
            iteration = 2,
            injectionStrategy = strategy,
            objectMapper = jacksonObjectMapper(),
            toolDecorator = { candidate ->
                decoratorCalls++
                candidate
            },
            injectedTools = injectedTools,
        )

        // Existing tool kept first, new tools appended in canonical order, duplicate dropped.
        assertEquals(listOf("existing", "alpha", "dup", "zeta"), available.map { it.definition.name })
        // First occurrence of a duplicate wins.
        assertEquals("First", available.first { it.definition.name == "dup" }.definition.description)
        // Decorator is applied to every candidate, matching the previous eager pipeline.
        assertEquals(5, decoratorCalls)
        // injectedTools keeps encounter order (unsorted), as before.
        assertEquals(listOf("zeta", "dup", "alpha"), injectedTools.map { it.definition.name })
    }

    @Test
    fun `applyToolInjection removal deduplicates names and keeps encounter order in log`() {
        val k0 = MockTool("k0", "K0") { Tool.Result.text("k0") }
        val k1 = MockTool("k1", "K1") { Tool.Result.text("k1") }
        val keeper = MockTool("keeper", "Keeper") { Tool.Result.text("keeper") }
        val available = mutableListOf<Tool>(k0, k1, keeper)
        val removedTools = mutableListOf<Tool>()
        val strategy = object : ToolInjectionStrategy {
            override fun evaluate(context: ToolInjectionContext): ToolInjectionResult =
                ToolInjectionResult(toolsToRemove = listOf(k0, k1, k0))
        }

        applyToolInjection(
            toolCall = ToolCall("call-1", "source", "{}"),
            resultContent = "ok",
            conversationHistory = listOf(UserMessage("question")),
            availableTools = available,
            iteration = 1,
            injectionStrategy = strategy,
            objectMapper = jacksonObjectMapper(),
            toolDecorator = null,
            removedTools = removedTools,
        )

        assertEquals(listOf("keeper"), available.map { it.definition.name })
        assertEquals(listOf("k0", "k1", "k0"), removedTools.map { it.definition.name })
    }

    @Test
    fun `applyToolInjection hot path avoids intermediate name collections`() {
        val strategyToolsToRemove = listOf(MockTool("base-0", "Base 0") { Tool.Result.text("base") })
        val strategyToolsToAdd = (20 until 30).map {
            MockTool("added-$it", "Added $it") { Tool.Result.text("added") }
        }
        val strategy = object : ToolInjectionStrategy {
            override fun evaluate(context: ToolInjectionContext): ToolInjectionResult =
                ToolInjectionResult(toolsToAdd = strategyToolsToAdd, toolsToRemove = strategyToolsToRemove)
        }
        val mapper = jacksonObjectMapper()

        fun freshTools(): MutableList<Tool> =
            (0 until 20).map { MockTool("base-$it", "Base $it") { Tool.Result.text("base") } }
                .toMutableList()

        // Reference implementation using the previous chained collection allocations.
        fun legacyApply(available: MutableList<Tool>) {
            val injection = strategy.evaluate(
                ToolInjectionContext(
                    conversationHistory = emptyList(),
                    currentTools = available,
                    lastToolCall = ToolCallResult(
                        toolName = "t",
                        toolInput = "{}",
                        result = "{}",
                        resultObject = null,
                    ),
                    iterationCount = 1,
                ),
            )
            if (!injection.hasChanges()) return
            val toolsToRemove = injection.toolsToRemove.toList()
            val removedNames = HashSet<String>()
            for (tool in toolsToRemove) removedNames.add(tool.definition.name)
            available.removeIf { it.definition.name in removedNames }
            val existingNames = HashSet<String>()
            for (tool in available) existingNames.add(tool.definition.name)
            val seenNames = HashSet<String>()
            val additions = ArrayList<Tool>()
            for (tool in injection.toolsToAdd) {
                val name = tool.definition.name
                if (name !in existingNames && seenNames.add(name)) additions.add(tool)
            }
            available.addAll(additions.sortedBy { it.definition.name })
        }

        val warmup = 1_000
        val iterations = 2_000
        repeat(warmup) {
            applyToolInjection(
                ToolCall("c", "t", "{}"), "{}", emptyList(), freshTools(), 1, strategy, mapper, null,
            )
        }
        repeat(warmup) { legacyApply(freshTools()) }

        var legacyNanos = 0L
        var optimizedNanos = 0L
        var lastLegacy: List<Tool> = emptyList()
        var lastOptimized: List<Tool> = emptyList()
        for (i in 0 until iterations) {
            val legacyTools = freshTools()
            val legacyStart = System.nanoTime()
            legacyApply(legacyTools)
            legacyNanos += System.nanoTime() - legacyStart
            lastLegacy = legacyTools

            val optimizedTools = freshTools()
            val optimizedStart = System.nanoTime()
            applyToolInjection(
                ToolCall("c", "t", "{}"),
                "{}",
                emptyList(),
                optimizedTools,
                1,
                strategy,
                mapper,
                null,
            )
            optimizedNanos += System.nanoTime() - optimizedStart
            lastOptimized = optimizedTools
        }

        assertEquals(
            lastLegacy.map { it.definition.name },
            lastOptimized.map { it.definition.name },
        )
        assertEquals(
            lastLegacy.map { it.definition.description },
            lastOptimized.map { it.definition.description },
        )
        val speedup = legacyNanos.toDouble() / optimizedNanos.coerceAtLeast(1L)
        println(
            "[PERF_BENCH] applyToolInjection: before_ns=$legacyNanos after_ns=$optimizedNanos " +
                "speedup=${String.format(java.util.Locale.ROOT, "%.2f", speedup)}x",
        )
    }
}
