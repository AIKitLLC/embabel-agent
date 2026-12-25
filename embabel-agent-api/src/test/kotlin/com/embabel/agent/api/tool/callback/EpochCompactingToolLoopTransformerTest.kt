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
package com.embabel.agent.api.tool.callback

import com.embabel.agent.api.tool.Tool
import com.embabel.agent.spi.loop.LlmMessageResponse
import com.embabel.agent.spi.loop.LlmMessageSender
import com.embabel.agent.spi.loop.MockTool
import com.embabel.agent.spi.loop.support.DefaultToolLoop
import com.embabel.chat.AssistantMessage
import com.embabel.chat.AssistantMessageWithToolCalls
import com.embabel.chat.Message
import com.embabel.chat.SystemMessage
import com.embabel.chat.ToolCall
import com.embabel.chat.ToolResultMessage
import com.embabel.chat.UserMessage
import com.embabel.common.ai.model.TokenCountEstimator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Verifies KV-prefix stability, tool-call pairing preservation, summarizer fallback, and stats accounting for [EpochCompactingToolLoopTransformer].
 */
class EpochCompactingToolLoopTransformerTest {

    private val charEstimator: TokenCountEstimator<String> = TokenCountEstimator { it.length }

    private fun beforeContext(
        history: List<Message>,
        iteration: Int = 1,
        tokenEstimate: Int? = null,
    ) = BeforeLlmCallContext(
        history = history,
        iteration = iteration,
        tools = emptyList(),
        tokenEstimate = tokenEstimate,
    )

    private fun afterIterationContext(
        history: List<Message>,
        iteration: Int = 1,
    ) = AfterIterationContext(
        history = history,
        iteration = iteration,
        toolCallsInIteration = emptyList(),
    )

    @Nested
    inner class EpochPrefixStabilityTest {

        @Test
        fun `returns empty history unchanged`() {
            val transformer = EpochCompactingToolLoopTransformer(watermarkTokens = 100)

            val result = transformer.transformBeforeLlmCall(beforeContext(emptyList()))

            assertTrue(result.isEmpty())
            assertEquals(CompactionStats(), transformer.stats)
        }

        @Test
        fun `returns history unchanged when below token watermark`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 200,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
            )
            val history = listOf(
                SystemMessage("sys"),
                UserMessage("hello"),
                AssistantMessage("world"),
            )

            val result = transformer.transformBeforeLlmCall(beforeContext(history))

            assertSame(history, result)
            assertEquals(0, transformer.stats.compactionsTriggered)
            assertEquals(0, transformer.stats.currentEpoch)
        }

        @Test
        fun `returns history unchanged when below char watermark`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 10_000,
                watermarkChars = 200,
                protectedRecentMessages = 2,
            )
            val history = listOf(
                SystemMessage("sys"),
                UserMessage("short question"),
                AssistantMessage("short answer"),
            )

            val result = transformer.transformBeforeLlmCall(beforeContext(history))

            assertSame(history, result)
            assertEquals(0, transformer.stats.compactionsTriggered)
        }

        @Test
        fun `maintains strictly append-only prefix within each epoch unlike SlidingWindowTransformer`() {
            val epochTransformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 180,
                protectedRecentMessages = 2,
                maxSummaryChars = 80,
                tokenCountEstimator = charEstimator,
            )
            val slidingTransformer = SlidingWindowTransformer(maxMessages = 4)

            val sys = SystemMessage("system")
            val turn1User = UserMessage("u1:" + "a".repeat(60))
            val turn1Assistant = AssistantMessage("a1:" + "b".repeat(60))
            val turn2User = UserMessage("u2:" + "c".repeat(25))
            val turn2Assistant = AssistantMessage("a2:" + "d".repeat(25))

            // Epoch 0: under watermark -> append-only
            val step1 = epochTransformer.transformBeforeLlmCall(beforeContext(listOf(sys, turn1User), iteration = 1))
            val step2 = epochTransformer.transformBeforeLlmCall(
                beforeContext(step1 + listOf(turn1Assistant, turn2User), iteration = 2)
            )
            assertEquals(listOf(sys, turn1User), step2.subList(0, 2))
            assertSame(sys, step2[0])
            assertSame(turn1User, step2[1])
            assertEquals(0, epochTransformer.stats.currentEpoch)

            // Trigger compaction into Epoch 1
            val step3 = epochTransformer.transformBeforeLlmCall(
                beforeContext(step2 + listOf(turn2Assistant), iteration = 3)
            )
            assertEquals(1, epochTransformer.stats.currentEpoch)
            assertEquals(4, step3.size) // sys + checkpoint + turn2User + turn2Assistant
            val epoch1Checkpoint = step3[1]

            // Subsequent turns in Epoch 1 stay strictly append-only with zero prefix invalidation
            val turn3User = UserMessage("u3")
            val step4 = epochTransformer.transformBeforeLlmCall(beforeContext(step3 + turn3User, iteration = 4))
            val turn3Assistant = AssistantMessage("a3")
            val step5 = epochTransformer.transformBeforeLlmCall(beforeContext(step4 + turn3Assistant, iteration = 5))

            assertEquals(1, epochTransformer.stats.currentEpoch)
            assertSame(sys, step5[0])
            assertSame(epoch1Checkpoint, step5[1])
            assertSame(turn2User, step5[2])
            assertSame(turn2Assistant, step5[3])
            assertSame(turn3User, step5[4])
            assertSame(turn3Assistant, step5[5])

            // Contrast: SlidingWindowTransformer shifts non-system prefix on every turn past maxMessages
            var slidingHistory = listOf<Message>(sys, turn1User, turn1Assistant, turn2User, turn2Assistant)
            slidingHistory = slidingTransformer.transformBeforeLlmCall(beforeContext(slidingHistory, iteration = 3))
            val afterTurn3 = slidingTransformer.transformBeforeLlmCall(beforeContext(slidingHistory + turn3User, iteration = 4))
            val afterTurn4 = slidingTransformer.transformBeforeLlmCall(beforeContext(afterTurn3 + turn3Assistant, iteration = 5))
            assertNotEquals(slidingHistory[1], afterTurn3[1])
            assertNotEquals(afterTurn3[1], afterTurn4[1])
        }

        @Test
        fun `does not re-compact when only existing checkpoint precedes oversized protected tail`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 100,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
            )

            val sys = SystemMessage("sys")
            val oldUser = UserMessage("x".repeat(80))
            val recentCall = AssistantMessageWithToolCalls("", listOf(ToolCall("c1", "fetch", "{}")))
            val recentResult = ToolResultMessage("c1", "fetch", "r".repeat(120))

            // First call compacts oldUser into Epoch 1 checkpoint; tail alone is still > watermarkTokens
            val epoch1History = transformer.transformBeforeLlmCall(
                beforeContext(listOf(sys, oldUser, recentCall, recentResult), iteration = 1)
            )
            assertEquals(1, transformer.stats.currentEpoch)
            assertEquals(1, transformer.stats.compactionsTriggered)

            // Next call sees [sys, checkpoint, recentCall, recentResult] which is still > 100,
            // but there are zero non-checkpoint compactable messages before the protected tail.
            val nextHistory = transformer.transformBeforeLlmCall(beforeContext(epoch1History, iteration = 2))
            assertSame(epoch1History, nextHistory)
            assertEquals(1, transformer.stats.currentEpoch)
            assertEquals(1, transformer.stats.compactionsTriggered)
        }

        @Test
        fun `uses context tokenEstimate when provided in BeforeLlmCallContext`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 5_000,
                protectedRecentMessages = 1,
                tokenCountEstimator = charEstimator,
            )
            val history = listOf(
                SystemMessage("sys"),
                UserMessage("tiny1"),
                AssistantMessage("tiny2"),
                UserMessage("tiny3"),
            )

            val result = transformer.transformBeforeLlmCall(
                beforeContext(history, iteration = 1, tokenEstimate = 6_000)
            )

            assertEquals(1, transformer.stats.compactionsTriggered)
            assertEquals(3, result.size)
            assertEquals("tiny3", result.last().content)
        }
    }

    @Nested
    inner class CompactionAndGroupingTest {

        @Test
        fun `compacts older turns into one epoch checkpoint while preserving SystemMessages at head`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 100,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
            )
            val sys1 = SystemMessage("primary system")
            val sys2 = SystemMessage("secondary system")
            val u1 = UserMessage("u1:" + "a".repeat(50))
            val a1 = AssistantMessage("a1:" + "b".repeat(50))
            val u2 = UserMessage("recent question")
            val a2 = AssistantMessage("recent answer")

            val result = transformer.transformBeforeLlmCall(
                beforeContext(listOf(sys1, u1, sys2, a1, u2, a2))
            )

            assertEquals(5, result.size)
            assertSame(sys1, result[0])
            assertSame(sys2, result[1])
            val checkpoint = result[2] as UserMessage
            assertEquals(EpochCompactingToolLoopTransformer.CHECKPOINT_MESSAGE_NAME, checkpoint.name)
            assertTrue(checkpoint.content.startsWith("[Epoch 1 Compaction Checkpoint"))
            assertSame(u2, result[3])
            assertSame(a2, result[4])
        }

        @Test
        fun `never orphans ToolResultMessages when boundary falls inside multi-tool group`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 100,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
            )
            val sys = SystemMessage("sys")
            val u1 = UserMessage("older prompt " + "x".repeat(60))
            val awc1 = AssistantMessageWithToolCalls(
                content = "",
                toolCalls = listOf(ToolCall("c1", "tool_a", "{}"), ToolCall("c2", "tool_b", "{}")),
            )
            val tr1 = ToolResultMessage("c1", "tool_a", "res1")
            val tr2 = ToolResultMessage("c2", "tool_b", "res2")
            val awc2 = AssistantMessageWithToolCalls(
                content = "",
                toolCalls = listOf(ToolCall("c3", "tool_c", "{}"), ToolCall("c4", "tool_d", "{}")),
            )
            val tr3 = ToolResultMessage("c3", "tool_c", "res3")
            val tr4 = ToolResultMessage("c4", "tool_d", "res4")

            val result = transformer.transformBeforeLlmCall(
                beforeContext(listOf(sys, u1, awc1, tr1, tr2, awc2, tr3, tr4))
            )

            // Tail wanted 2 messages (tr3, tr4), so group boundary snaps backward to awc2.
            assertEquals(listOf(sys, result[1], awc2, tr3, tr4), result)
            val nonSystem = result.filter { it !is SystemMessage }
            assertFalse(nonSystem.any { it is ToolResultMessage } && nonSystem.none { it is AssistantMessageWithToolCalls })
            assertValidToolPairing(result)
        }

        @Test
        fun `never splits non-adjacent AssistantMessageWithToolCalls from its ToolResultMessage`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 80,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
            )
            val sys = SystemMessage("sys")
            val u1 = UserMessage("initial " + "p".repeat(60))
            val awc1 = AssistantMessageWithToolCalls("", listOf(ToolCall("call_x", "lookup", "{}")))
            val note = AssistantMessage("intermediate note")
            val tr1 = ToolResultMessage("call_x", "lookup", "lookup result")

            val result = transformer.transformBeforeLlmCall(
                beforeContext(listOf(sys, u1, awc1, note, tr1))
            )

            assertValidToolPairing(result)
            assertTrue(result.contains(awc1))
            assertTrue(result.contains(tr1))
            assertEquals(5, result.size) // sys, checkpoint, awc1, note, tr1
        }

        @Test
        fun `handles multiple epochs sequentially with single checkpoint replacement`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 160,
                protectedRecentMessages = 2,
                maxSummaryChars = 250,
                tokenCountEstimator = charEstimator,
            )
            val sys = SystemMessage("system")
            val epoch1Messages = listOf(
                sys,
                UserMessage("u1 " + "a".repeat(80)),
                AssistantMessage("a1 " + "b".repeat(80)),
                UserMessage("u2"),
                AssistantMessage("a2"),
            )

            val afterEpoch1 = transformer.transformBeforeLlmCall(beforeContext(epoch1Messages, iteration = 1))
            assertEquals(1, transformer.stats.currentEpoch)
            assertEquals(4, afterEpoch1.size) // sys, checkpoint1, u2, a2

            // Grow history in epoch 1 until watermark hits again
            val epoch2Input = afterEpoch1 + listOf(
                UserMessage("u3 " + "c".repeat(80)),
                AssistantMessage("a3 " + "d".repeat(80)),
                UserMessage("u4"),
                AssistantMessage("a4"),
            )
            val afterEpoch2 = transformer.transformBeforeLlmCall(beforeContext(epoch2Input, iteration = 2))

            assertEquals(2, transformer.stats.currentEpoch)
            assertEquals(4, afterEpoch2.size) // sys, checkpoint2, u4, a4
            val checkpoints = afterEpoch2.filterIsInstance<UserMessage>()
                .filter { it.name == EpochCompactingToolLoopTransformer.CHECKPOINT_MESSAGE_NAME }
            assertEquals(1, checkpoints.size)
            assertTrue(checkpoints[0].content.startsWith("[Epoch 2 Compaction Checkpoint"))
            assertTrue(checkpoints[0].content.contains("Prior:"))
            assertEquals("u4", afterEpoch2[2].content)
            assertEquals("a4", afterEpoch2[3].content)
        }

        @Test
        fun `compacts in transformAfterIteration when history crosses watermark`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 100,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
            )
            val history = listOf(
                SystemMessage("sys"),
                UserMessage("x".repeat(90)),
                AssistantMessageWithToolCalls("", listOf(ToolCall("c1", "t", "{}"))),
                ToolResultMessage("c1", "t", "ok"),
            )

            val result = transformer.transformAfterIteration(afterIterationContext(history, iteration = 1))

            assertEquals(1, transformer.stats.compactionsTriggered)
            assertEquals(4, result.size)
            assertEquals(EpochCompactingToolLoopTransformer.CHECKPOINT_MESSAGE_NAME, (result[1] as UserMessage).name)
            assertValidToolPairing(result)
        }

        @Test
        fun `supports protectedRecentMessages equal to zero`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 50,
                protectedRecentMessages = 0,
                tokenCountEstimator = charEstimator,
            )
            val history = listOf(
                SystemMessage("sys"),
                UserMessage("a".repeat(30)),
                AssistantMessage("b".repeat(30)),
            )

            val result = transformer.transformBeforeLlmCall(beforeContext(history))

            assertEquals(2, result.size)
            assertTrue(result[0] is SystemMessage)
            assertEquals(EpochCompactingToolLoopTransformer.CHECKPOINT_MESSAGE_NAME, (result[1] as UserMessage).name)
        }

        @Test
        fun `absorbs leading orphaned ToolResultMessages from malformed tail into checkpoint`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 40,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
            )
            val history = listOf(
                SystemMessage("sys"),
                UserMessage("u1 " + "x".repeat(40)),
                ToolResultMessage("orphan_id", "broken_tool", "orphan output"),
                UserMessage("valid tail"),
            )

            val result = transformer.transformBeforeLlmCall(beforeContext(history))

            assertValidToolPairing(result)
            assertEquals(3, result.size)
            assertEquals("valid tail", result.last().content)
            assertTrue((result[1] as UserMessage).content.contains("broken_tool"))
        }
    }

    @Nested
    inner class SummarizerAndStatsTest {

        @Test
        fun `uses deterministic zero-LLM summary fallback by default within maxSummaryChars`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkChars = 150,
                protectedRecentMessages = 1,
                maxSummaryChars = 140,
            )
            val history = listOf(
                SystemMessage("sys"),
                UserMessage("Search for " + "very-long-query-".repeat(10)),
                AssistantMessageWithToolCalls(
                    content = "Calling search",
                    toolCalls = listOf(ToolCall("c1", "web_search", """{"q":"embabel"}""")),
                ),
                ToolResultMessage("c1", "web_search", "large result ".repeat(30)),
                UserMessage("tail"),
            )

            val result = transformer.transformBeforeLlmCall(beforeContext(history))
            val checkpoint = result[1] as UserMessage

            assertTrue(checkpoint.content.length <= 140)
            assertTrue(checkpoint.content.startsWith("[Epoch 1 Compaction Checkpoint | compacted=3]"))
            assertTrue(checkpoint.content.contains("User:"))
        }

        @Test
        fun `invokes pluggable CompactionSummarizer with epoch and non-checkpoint messages`() {
            val capturedRequests = mutableListOf<CompactionRequest>()
            val customSummarizer = CompactionSummarizer { req ->
                capturedRequests.add(req)
                "CUSTOM_EPOCH_${req.epoch}: ${req.messagesToCompact.size} msgs, prior=${req.previousSummary != null}"
            }
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 80,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
                summarizer = customSummarizer,
            )

            val sys = SystemMessage("sys")
            val firstResult = transformer.transformBeforeLlmCall(
                beforeContext(
                    listOf(
                        sys,
                        UserMessage("u1 " + "a".repeat(60)),
                        AssistantMessage("a1 " + "b".repeat(60)),
                        UserMessage("tail1"),
                        AssistantMessage("tail2"),
                    ),
                    iteration = 2,
                )
            )
            val secondResult = transformer.transformBeforeLlmCall(
                beforeContext(
                    firstResult + listOf(
                        UserMessage("u2 " + "c".repeat(60)),
                        AssistantMessage("a2 " + "d".repeat(60)),
                        UserMessage("tail3"),
                        AssistantMessage("tail4"),
                    ),
                    iteration = 5,
                )
            )

            assertEquals(2, capturedRequests.size)
            assertEquals(1, capturedRequests[0].epoch)
            assertEquals(2, capturedRequests[0].iteration)
            assertNull(capturedRequests[0].previousSummary)
            assertEquals(2, capturedRequests[0].messagesToCompact.size)

            assertEquals(2, capturedRequests[1].epoch)
            assertEquals(5, capturedRequests[1].iteration)
            assertEquals("CUSTOM_EPOCH_1: 2 msgs, prior=false", capturedRequests[1].previousSummary)
            assertEquals(4, capturedRequests[1].messagesToCompact.size) // tail1, tail2, u2, a2 (excludes checkpoint1)
            assertEquals("CUSTOM_EPOCH_2: 4 msgs, prior=true", secondResult[1].content)
        }

        @Test
        fun `falls back to deterministic summary when custom CompactionSummarizer throws`() {
            val failingSummarizer = CompactionSummarizer {
                throw IllegalStateException("summarizer unavailable")
            }
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 60,
                protectedRecentMessages = 1,
                tokenCountEstimator = charEstimator,
                summarizer = failingSummarizer,
            )

            val result = transformer.transformBeforeLlmCall(
                beforeContext(
                    listOf(
                        UserMessage("first message " + "x".repeat(60)),
                        AssistantMessage("second message"),
                        UserMessage("recent"),
                    )
                )
            )

            val checkpoint = result[0] as UserMessage
            assertEquals(EpochCompactingToolLoopTransformer.CHECKPOINT_MESSAGE_NAME, checkpoint.name)
            assertTrue(checkpoint.content.startsWith("[Epoch 1 Compaction Checkpoint"))
            assertEquals(1, transformer.stats.compactionsTriggered)
        }

        @Test
        fun `falls back to deterministic summary when custom CompactionSummarizer returns blank`() {
            val blankSummarizer = CompactionSummarizer { "   \n  " }
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 60,
                protectedRecentMessages = 1,
                tokenCountEstimator = charEstimator,
                summarizer = blankSummarizer,
            )

            val result = transformer.transformBeforeLlmCall(
                beforeContext(
                    listOf(
                        UserMessage("first message " + "x".repeat(60)),
                        UserMessage("recent"),
                    )
                )
            )

            val checkpoint = result[0] as UserMessage
            assertTrue(checkpoint.content.startsWith("[Epoch 1 Compaction Checkpoint"))
        }

        @Test
        fun `updates CompactionStats accurately across compactions and resets cleanly`() {
            val customSummarizer = CompactionSummarizer { "summary-${it.epoch}" }
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 90,
                protectedRecentMessages = 2,
                tokenCountEstimator = charEstimator,
                summarizer = customSummarizer,
            )

            val u1 = UserMessage("a".repeat(50))
            val a1 = AssistantMessage("b".repeat(50))
            val t1 = UserMessage("c".repeat(10))
            val t2 = AssistantMessage("d".repeat(10))

            val after1 = transformer.transformBeforeLlmCall(beforeContext(listOf(u1, a1, t1, t2)))
            // Compacted: u1 (50) + a1 (50) = 100 chars -> "summary-1" (9 chars), saved = 91
            assertEquals(1, transformer.stats.compactionsTriggered)
            assertEquals(2, transformer.stats.messagesCompacted)
            assertEquals(91L, transformer.stats.charsSaved)
            assertEquals(1, transformer.stats.currentEpoch)

            val u2 = UserMessage("e".repeat(45))
            val a2 = AssistantMessage("f".repeat(45))
            val t3 = UserMessage("g".repeat(10))
            val t4 = AssistantMessage("h".repeat(10))

            transformer.transformBeforeLlmCall(beforeContext(after1 + listOf(u2, a2, t3, t4)))
            // Compacted: checkpoint1 (9) + t1 (10) + t2 (10) + u2 (45) + a2 (45) = 119 chars -> "summary-2" (9 chars), saved += 110
            assertEquals(2, transformer.stats.compactionsTriggered)
            assertEquals(6, transformer.stats.messagesCompacted) // 2 + 4 non-checkpoint messages
            assertEquals(201L, transformer.stats.charsSaved)
            assertEquals(2, transformer.stats.currentEpoch)

            transformer.resetStats()
            assertEquals(CompactionStats(), transformer.stats)
        }

        @Test
        fun `rejects invalid constructor arguments`() {
            assertThrows(IllegalArgumentException::class.java) {
                EpochCompactingToolLoopTransformer(watermarkTokens = 0)
            }
            assertThrows(IllegalArgumentException::class.java) {
                EpochCompactingToolLoopTransformer(protectedRecentMessages = -1)
            }
            assertThrows(IllegalArgumentException::class.java) {
                EpochCompactingToolLoopTransformer(watermarkChars = 0)
            }
            assertThrows(IllegalArgumentException::class.java) {
                EpochCompactingToolLoopTransformer(minCompactableMessages = 0)
            }
            assertThrows(IllegalArgumentException::class.java) {
                EpochCompactingToolLoopTransformer(maxSummaryChars = 0)
            }
        }
    }

    @Nested
    inner class ConcurrentCompactionWithVirtualThreadsTest {

        @Test
        fun `concurrent compaction via virtual threads preserves epoch and stats accounting`() {
            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 10,
                protectedRecentMessages = 1,
                maxSummaryChars = 40,
                tokenCountEstimator = charEstimator,
            )
            val history = listOf(
                SystemMessage("sys"),
                UserMessage("a".repeat(50)),
                AssistantMessage("b".repeat(10)),
            )
            val concurrency = 64

            val results = runConcurrently(concurrency) { index ->
                transformer.transformBeforeLlmCall(beforeContext(history, iteration = index))
            }

            results.forEach { result ->
                assertEquals(3, result.size)
                assertTrue(result[0] is SystemMessage)
                val checkpoint = result[1] as UserMessage
                assertTrue(checkpoint.content.isNotBlank())
                assertTrue(result[2] is AssistantMessage)
            }
            assertEquals(concurrency, transformer.stats.compactionsTriggered)
            assertEquals(concurrency, transformer.stats.messagesCompacted)
            assertEquals(concurrency, transformer.stats.currentEpoch)
            assertTrue(transformer.stats.charsSaved > 0L)
            println(
                "[JAVA_BENCH] epochCompaction.virtualThreads: concurrency=$concurrency, " +
                    "compactions=${transformer.stats.compactionsTriggered}, epoch=${transformer.stats.currentEpoch}"
            )
        }
    }

    @Nested
    inner class DefaultToolLoopIntegrationTest {

        @Test
        fun `executes multi-iteration DefaultToolLoop with epoch-stable prefixes and valid tool pairing`() {
            val objectMapper = jacksonObjectMapper()
            val recordedCalls = mutableListOf<List<Message>>()
            val epochsObservedByCall = mutableListOf<Int>()

            val transformer = EpochCompactingToolLoopTransformer(
                watermarkTokens = 260,
                protectedRecentMessages = 2,
                maxSummaryChars = 90,
                tokenCountEstimator = charEstimator,
            )

            val tool = MockTool(
                name = "read_chunk",
                description = "Reads a chunk of data",
                onCall = { Tool.Result.text("chunk_payload_" + "Z".repeat(70)) },
            )

            var callIndex = 0
            val sender = object : LlmMessageSender {
                override fun call(messages: List<Message>, tools: List<Tool>): LlmMessageResponse {
                    recordedCalls.add(messages.toList())
                    epochsObservedByCall.add(transformer.stats.currentEpoch)
                    callIndex++
                    return if (callIndex <= 5) {
                        LlmMessageResponse(
                            message = AssistantMessageWithToolCalls(
                                content = "step $callIndex",
                                toolCalls = listOf(ToolCall("call_$callIndex", "read_chunk", """{"i":$callIndex}""")),
                            ),
                            textContent = "step $callIndex",
                        )
                    } else {
                        LlmMessageResponse(
                            message = AssistantMessage("All done"),
                            textContent = "All done",
                        )
                    }
                }
            }

            val loop = DefaultToolLoop(
                llmMessageSender = sender,
                objectMapper = objectMapper,
                toolLoopTransformers = listOf(transformer),
            )

            val result = loop.execute(
                initialMessages = listOf(
                    SystemMessage("You are a concise assistant."),
                    UserMessage("Read 5 chunks and summarize."),
                ),
                initialTools = listOf(tool),
                outputParser = { it },
            )

            assertEquals("All done", result.rawResponseText)
            assertEquals(6, recordedCalls.size)
            assertTrue(transformer.stats.compactionsTriggered >= 1)
            assertTrue(transformer.stats.messagesCompacted > 0)
            assertTrue(transformer.stats.charsSaved > 0L)

            // Every call sent to the LLM must preserve system prompt at head and valid tool pairing
            recordedCalls.forEach { callMessages ->
                assertTrue(callMessages.first() is SystemMessage)
                assertValidToolPairing(callMessages)
            }

            // Within each epoch (same epoch index across consecutive LLM calls), history is strictly append-only
            for (i in 1 until recordedCalls.size) {
                if (epochsObservedByCall[i] == epochsObservedByCall[i - 1]) {
                    val prev = recordedCalls[i - 1]
                    val curr = recordedCalls[i]
                    assertTrue(
                        curr.size >= prev.size,
                        "Expected append-only growth within epoch ${epochsObservedByCall[i]}, prev=${prev.size}, curr=${curr.size}",
                    )
                    for (j in prev.indices) {
                        assertSame(
                            prev[j],
                            curr[j],
                            "Prefix element $j changed within epoch ${epochsObservedByCall[i]}",
                        )
                    }
                }
            }
        }
    }

    private fun <T> runConcurrently(n: Int, task: (Int) -> T): List<T> {
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        return try {
            val futures = (0 until n).map { i -> executor.submit(Callable { task(i) }) }
            futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            executor.close()
        }
    }

    private fun assertValidToolPairing(messages: List<Message>) {
        val seenToolCallIds = mutableSetOf<String>()
        var foundNonSystem = false
        for (msg in messages) {
            if (msg is SystemMessage) {
                assertFalse(foundNonSystem, "SystemMessage must remain at the head")
                continue
            }
            foundNonSystem = true
            when (msg) {
                is AssistantMessageWithToolCalls -> msg.toolCalls.forEach { seenToolCallIds.add(it.id) }
                is ToolResultMessage -> assertTrue(
                    msg.toolCallId in seenToolCallIds,
                    "Orphaned ToolResultMessage for toolCallId=${msg.toolCallId} in $messages",
                )
            }
        }
    }
}
