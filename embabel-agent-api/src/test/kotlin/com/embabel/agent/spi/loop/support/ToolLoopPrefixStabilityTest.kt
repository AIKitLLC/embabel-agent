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
import com.embabel.agent.api.tool.callback.BeforeLlmCallContext
import com.embabel.agent.api.tool.callback.ToolLoopTransformer
import com.embabel.agent.api.tool.config.ToolLoopConfiguration.ParallelModeProperties
import com.embabel.agent.spi.loop.LlmMessageResponse
import com.embabel.agent.spi.loop.LlmMessageSender
import com.embabel.agent.spi.loop.MockLlmMessageSender
import com.embabel.agent.spi.loop.MockTool
import com.embabel.agent.spi.loop.RetryWithFeedbackPolicy
import com.embabel.agent.spi.loop.ToolInjectionContext
import com.embabel.agent.spi.loop.ToolInjectionResult
import com.embabel.agent.spi.loop.ToolInjectionStrategy
import com.embabel.agent.spi.support.ExecutorAsyncer
import com.embabel.chat.AssistantMessage
import com.embabel.chat.AssistantMessageWithToolCalls
import com.embabel.chat.Message
import com.embabel.chat.ToolCall
import com.embabel.chat.UserMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Duration
import java.util.concurrent.Executors

/** Verifies canonical tool ordering and KV-prefix stability guards in [DefaultToolLoop] and [ParallelToolLoop]. */
class ToolLoopPrefixStabilityTest {

    private val objectMapper = jacksonObjectMapper()

    @Nested
    inner class CanonicalToolOrdering {

        @Test
        fun `DefaultToolLoop emits identical canonical tool order regardless of initial permutation and deduplicates names`() {
            val alpha = MockTool("alpha", "Alpha") { Tool.Result.text("a") }
            val alphaDup = MockTool("alpha", "Duplicate Alpha") { Tool.Result.text("dup") }
            val beta = MockTool("beta", "Beta") { Tool.Result.text("b") }
            val gamma = MockTool("gamma", "Gamma") { Tool.Result.text("c") }

            val seenOrders = mutableListOf<List<String>>()
            val seenDescriptions = mutableListOf<List<String>>()

            val permutations = listOf(
                listOf(gamma, alpha, beta, alphaDup),
                listOf(beta, gamma, alpha),
                listOf(alpha, beta, gamma),
            )

            for (tools in permutations) {
                val sender = LlmMessageSender { _, passedTools ->
                    seenOrders.add(passedTools.map { it.definition.name })
                    seenDescriptions.add(passedTools.map { it.definition.description })
                    MockLlmMessageSender.textResponse("done")
                }
                DefaultToolLoop(
                    llmMessageSender = sender,
                    objectMapper = objectMapper,
                ).execute(
                    initialMessages = listOf(UserMessage("hi")),
                    initialTools = tools,
                    outputParser = { it },
                )
            }

            assertEquals(
                listOf(
                    listOf("alpha", "beta", "gamma"),
                    listOf("alpha", "beta", "gamma"),
                    listOf("alpha", "beta", "gamma"),
                ),
                seenOrders,
            )
            assertEquals(
                listOf(
                    listOf("Alpha", "Beta", "Gamma"),
                    listOf("Alpha", "Beta", "Gamma"),
                    listOf("Alpha", "Beta", "Gamma"),
                ),
                seenDescriptions,
            )
        }

        @Test
        fun `mid-loop tool injection keeps existing prefix unbroken and sorts appended additions`() {
            val midTool = MockTool("mid_tool", "Mid") { Tool.Result.text("{}") }
            val zzzTool = MockTool("zzz_tool", "Zzz") { Tool.Result.text("{}") }
            val aaaInjected = MockTool("aaa_injected", "AAA") { Tool.Result.text("a") }
            val mmmInjected = MockTool("mmm_injected", "MMM") { Tool.Result.text("m") }

            val strategy = object : ToolInjectionStrategy {
                override fun evaluate(context: ToolInjectionContext): ToolInjectionResult =
                    if (context.iterationCount == 1) {
                        // Return unsorted additions; aaa_injected sorts before mid_tool alphabetically,
                        // so prefix-preserving injection must keep [mid_tool, zzz_tool] first.
                        ToolInjectionResult.add(listOf(mmmInjected, aaaInjected))
                    } else {
                        ToolInjectionResult.noChange()
                    }
            }

            val toolOrdersByTurn = mutableListOf<List<String>>()
            var turn = 0
            val sender = LlmMessageSender { _, tools ->
                turn++
                toolOrdersByTurn.add(tools.map { it.definition.name })
                if (turn == 1) {
                    MockLlmMessageSender.toolCallResponse("c1", "mid_tool", "{}")
                } else {
                    MockLlmMessageSender.textResponse("ok")
                }
            }

            DefaultToolLoop(
                llmMessageSender = sender,
                objectMapper = objectMapper,
                injectionStrategy = strategy,
            ).execute(
                initialMessages = listOf(UserMessage("go")),
                initialTools = listOf(zzzTool, midTool),
                outputParser = { it },
            )

            assertEquals(
                listOf(
                    listOf("mid_tool", "zzz_tool"),
                    listOf("mid_tool", "zzz_tool", "aaa_injected", "mmm_injected"),
                ),
                toolOrdersByTurn,
            )
        }

        @Test
        fun `ParallelToolLoop canonicalizes initial tools and preserves prefix across parallel batches`() {
            val executor = Executors.newFixedThreadPool(2)
            try {
                val asyncer = ExecutorAsyncer(executor)
                val parallelConfig = ParallelModeProperties(
                    perToolTimeout = Duration.ofSeconds(5),
                    batchTimeout = Duration.ofSeconds(10),
                )
                val zTool = MockTool("z_tool", "Z") { Tool.Result.text("{}") }
                val mTool = MockTool("m_tool", "M") { Tool.Result.text("{}") }
                val bInjected = MockTool("b_injected", "B") { Tool.Result.text("{}") }
                val aInjected = MockTool("a_injected", "A") { Tool.Result.text("{}") }

                val strategy = object : ToolInjectionStrategy {
                    override fun evaluate(context: ToolInjectionContext): ToolInjectionResult =
                        if (context.iterationCount == 1) {
                            ToolInjectionResult.add(listOf(bInjected, aInjected))
                        } else {
                            ToolInjectionResult.noChange()
                        }
                }

                val toolOrdersByTurn = mutableListOf<List<String>>()
                var turn = 0
                val sender = LlmMessageSender { _, tools ->
                    turn++
                    toolOrdersByTurn.add(tools.map { it.definition.name })
                    if (turn == 1) {
                        LlmMessageResponse(
                            message = AssistantMessageWithToolCalls(
                                content = " ",
                                toolCalls = listOf(
                                    ToolCall("1", "z_tool", "{}"),
                                    ToolCall("2", "m_tool", "{}"),
                                ),
                            ),
                            textContent = "",
                        )
                    } else {
                        MockLlmMessageSender.textResponse("done")
                    }
                }

                ParallelToolLoop(
                    llmMessageSender = sender,
                    objectMapper = objectMapper,
                    injectionStrategy = strategy,
                    maxIterations = 5,
                    toolDecorator = null,
                    asyncer = asyncer,
                    parallelConfig = parallelConfig,
                ).execute(
                    initialMessages = listOf(UserMessage("run")),
                    initialTools = listOf(zTool, mTool),
                    outputParser = { it },
                )

                assertEquals(
                    listOf(
                        listOf("m_tool", "z_tool"),
                        listOf("m_tool", "z_tool", "a_injected", "b_injected"),
                    ),
                    toolOrdersByTurn,
                )
            } finally {
                executor.shutdownNow()
            }
        }
    }

    @Nested
    inner class PrefixGuardInvariants {

        @Test
        fun `guard repairs unexpected tool permutation and detects schema mutation`() {
            val logger = LoggerFactory.getLogger(ToolLoopPrefixStabilityTest::class.java)
            val guard = PrefixStabilityGuard(logger)

            var dynamicSchema = """{"type":"object","properties":{"q":{"type":"string"}}}"""
            val toolA = object : Tool {
                override val definition = object : Tool.Definition {
                    override val name = "a_tool"
                    override val description = "A"
                    override val inputSchema = object : Tool.InputSchema {
                        override fun toJsonSchema() = dynamicSchema
                        override val parameters = emptyList<Tool.Parameter>()
                    }
                }

                override fun call(input: String) = Tool.Result.text("a")
            }
            val toolB = MockTool("b_tool", "B") { Tool.Result.text("b") }
            val toolC = MockTool("c_tool", "C") { Tool.Result.text("c") }

            val available = mutableListOf<Tool>(toolA, toolB)
            guard.recordAndVerifyBeforeCall(
                messages = listOf(UserMessage("hi")),
                tools = available.toList(),
                hasTransformers = false,
            )

            // Simulate an unexpected permutation + newly injected tool placed at front + schema mutation.
            dynamicSchema = """{"type":"object","properties":{"q":{"type":"integer"}}}"""
            available.clear()
            available.addAll(listOf(toolC, toolB, toolA))

            guard.guardToolPrefix(available, removedNamesSinceLastCall = emptySet())
            assertEquals(listOf("a_tool", "b_tool", "c_tool"), available.map { it.definition.name })
            assertEquals(1, guard.toolPrefixRepairs)

            guard.recordAndVerifyBeforeCall(
                messages = listOf(UserMessage("hi"), AssistantMessage("next")),
                tools = available.toList(),
                hasTransformers = false,
            )
            assertEquals(1, guard.toolSchemaMutations)
            assertEquals(0, guard.unexpectedMessagePrefixBreaks)
        }

        @Test
        fun `guard distinguishes unexpected message prefix breaks from transformer compaction`() {
            val logger = LoggerFactory.getLogger(ToolLoopPrefixStabilityTest::class.java)
            val guard = PrefixStabilityGuard(logger)
            val msg1 = UserMessage("u1")
            val msg2 = AssistantMessage("a1")

            guard.recordAndVerifyBeforeCall(
                messages = listOf(msg1, msg2),
                tools = emptyList(),
                hasTransformers = false,
            )

            // Transformer-driven compaction (hasTransformers = true) should not count as unexpected break.
            guard.recordAndVerifyBeforeCall(
                messages = listOf(UserMessage("compacted-checkpoint")),
                tools = emptyList(),
                hasTransformers = true,
            )
            assertEquals(0, guard.unexpectedMessagePrefixBreaks)

            // Prefix rewrite without a transformer is flagged.
            guard.recordAndVerifyBeforeCall(
                messages = listOf(UserMessage("rewritten")),
                tools = emptyList(),
                hasTransformers = false,
            )
            assertEquals(1, guard.unexpectedMessagePrefixBreaks)
        }

        @Test
        fun `empty-response nudge keeps prior message prefix intact`() {
            val capturedHistories = mutableListOf<List<Message>>()
            var calls = 0
            val sender = LlmMessageSender { messages, _ ->
                calls++
                capturedHistories.add(messages)
                when (calls) {
                    1 -> MockLlmMessageSender.blankResponse()
                    else -> MockLlmMessageSender.textResponse("final")
                }
            }

            val result = DefaultToolLoop(
                llmMessageSender = sender,
                objectMapper = objectMapper,
                emptyResponsePolicy = RetryWithFeedbackPolicy(maxRetries = 1),
            ).execute(
                initialMessages = listOf(UserMessage("go")),
                initialTools = emptyList(),
                outputParser = { it },
            )

            assertEquals("final", result.result)
            assertEquals(2, capturedHistories.size)
            assertEquals(capturedHistories[0], capturedHistories[1].take(capturedHistories[0].size))
        }

        @Test
        fun `transformer compaction still works cleanly inside DefaultToolLoop`() {
            val checkpointTransformer = object : ToolLoopTransformer {
                override fun transformBeforeLlmCall(context: BeforeLlmCallContext): List<Message> =
                    if (context.iteration == 2) {
                        listOf(UserMessage("checkpoint"))
                    } else {
                        context.history
                    }
            }
            val tool = MockTool("step", "Step") { Tool.Result.text("ok") }
            val seenHistories = mutableListOf<List<Message>>()
            var turn = 0
            val sender = LlmMessageSender { messages, _ ->
                turn++
                seenHistories.add(messages)
                if (turn == 1) {
                    MockLlmMessageSender.toolCallResponse("1", "step", "{}")
                } else {
                    MockLlmMessageSender.textResponse("done")
                }
            }

            val result = DefaultToolLoop(
                llmMessageSender = sender,
                objectMapper = objectMapper,
                toolLoopTransformers = listOf(checkpointTransformer),
            ).execute(
                initialMessages = listOf(UserMessage("start")),
                initialTools = listOf(tool),
                outputParser = { it },
            )

            assertEquals("done", result.result)
            assertEquals(listOf("checkpoint"), seenHistories[1].map { it.content })
        }
    }
}
