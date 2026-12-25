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

import com.embabel.chat.AssistantMessage
import com.embabel.chat.AssistantMessageWithToolCalls
import com.embabel.chat.Message
import com.embabel.chat.SystemMessage
import com.embabel.chat.ToolResultMessage
import com.embabel.chat.UserMessage
import com.embabel.common.ai.model.TokenCountEstimator
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

/**
 * Observable compaction metrics reported by [EpochCompactingToolLoopTransformer].
 *
 * @property compactionsTriggered Number of epoch compaction events that have fired
 * @property messagesCompacted Cumulative number of non-checkpoint messages folded into epoch checkpoints
 * @property charsSaved Cumulative characters saved across compactions
 * @property currentEpoch Current epoch index (0 before first compaction, incremented by 1 per compaction)
 */
data class CompactionStats(
    val compactionsTriggered: Int = 0,
    val messagesCompacted: Int = 0,
    val charsSaved: Long = 0L,
    val currentEpoch: Int = 0,
)

/**
 * Input passed to a [CompactionSummarizer] when an epoch boundary is reached.
 *
 * @property epoch Target epoch number being created (1-based)
 * @property messagesToCompact Newly aged non-system, non-checkpoint messages being compacted
 * @property previousSummary Summary content from the prior epoch checkpoint, if any
 * @property iteration Current tool-loop iteration when compaction triggered
 */
data class CompactionRequest(
    val epoch: Int,
    val messagesToCompact: List<Message>,
    val previousSummary: String? = null,
    val iteration: Int = 0,
)

/**
 * Pluggable callback for summarizing compacted turns into an immutable epoch checkpoint.
 */
fun interface CompactionSummarizer {

    /**
     * Produce a concise text summary for [request].
     */
    fun summarize(request: CompactionRequest): String
}

/**
 * Deterministic zero-LLM [CompactionSummarizer] used by default and as a fallback
 * when a custom [CompactionSummarizer] fails or returns blank text.
 *
 * Formats a bounded epoch header, an optional carried-forward excerpt of the prior
 * epoch checkpoint, and compact one-line digests of each compacted message.
 *
 * @param maxSummaryChars Maximum character length of the produced checkpoint summary
 * @param maxSnippetChars Maximum character length per message digest snippet
 */
class DeterministicCompactionSummarizer @JvmOverloads constructor(
    private val maxSummaryChars: Int = DEFAULT_MAX_SUMMARY_CHARS,
    private val maxSnippetChars: Int = DEFAULT_MAX_SNIPPET_CHARS,
) : CompactionSummarizer {

    init {
        require(maxSummaryChars > 0) { "maxSummaryChars must be positive, got $maxSummaryChars" }
        require(maxSnippetChars > 0) { "maxSnippetChars must be positive, got $maxSnippetChars" }
    }

    override fun summarize(request: CompactionRequest): String {
        val header = "[Epoch ${request.epoch} Compaction Checkpoint | compacted=${request.messagesToCompact.size}]"
        val bodyLines = mutableListOf<String>()

        if (!request.previousSummary.isNullOrBlank()) {
            val carryBudget = (maxSummaryChars / 3).coerceAtLeast(minOf(maxSnippetChars, maxSummaryChars))
            val carried = collapseWhitespace(stripEpochHeader(request.previousSummary))
            if (carried.isNotEmpty()) {
                bodyLines.add("Prior: ${truncate(carried, carryBudget)}")
            }
        }

        request.messagesToCompact.forEach { message ->
            bodyLines.add(formatMessageDigest(message))
        }

        if (bodyLines.isEmpty()) {
            return truncate(header, maxSummaryChars)
        }

        val sb = StringBuilder(minOf(maxSummaryChars, header.length + 256))
        sb.append(truncate(header, maxSummaryChars))
        for (line in bodyLines) {
            val addition = "\n- $line"
            if (sb.length + addition.length <= maxSummaryChars) {
                sb.append(addition)
            } else {
                val remaining = maxSummaryChars - sb.length
                if (remaining > 6) {
                    sb.append(addition.take(remaining - 3)).append("...")
                }
                break
            }
        }
        return sb.toString()
    }

    private fun formatMessageDigest(message: Message): String =
        when (message) {
            is UserMessage -> "User: ${snippet(message.content)}"
            is AssistantMessageWithToolCalls -> {
                val callsSummary = message.toolCalls.joinToString(", ") { call ->
                    "${call.name}(${snippet(call.arguments, maxSnippetChars / 2)})"
                }
                if (message.content.isNotBlank()) {
                    "Assistant: ${snippet(message.content)} | calls=[$callsSummary]"
                } else {
                    "Assistant calls=[$callsSummary]"
                }
            }
            is ToolResultMessage -> "Tool[${message.toolName}]: ${snippet(message.content)}"
            is AssistantMessage -> "Assistant: ${snippet(message.content)}"
            is SystemMessage -> "System: ${snippet(message.content)}"
            else -> "${message.role.displayName}: ${snippet(message.content)}"
        }

    private fun snippet(text: String, limit: Int = maxSnippetChars): String {
        val collapsed = collapseWhitespace(text)
        if (collapsed.isEmpty()) return "(empty)"
        return truncate(collapsed, limit.coerceAtLeast(1))
    }

    private fun stripEpochHeader(summary: String): String {
        val trimmed = summary.trim()
        return if (trimmed.startsWith("[Epoch ") && trimmed.contains("]\n")) {
            trimmed.substringAfter("]\n").trim()
        } else {
            trimmed
        }
    }

    private fun collapseWhitespace(text: String): String =
        text.trim().replace(WHITESPACE_REGEX, " ")

    private fun truncate(text: String, maxLen: Int): String {
        if (text.length <= maxLen) return text
        return if (maxLen <= 3) text.take(maxLen) else text.take(maxLen - 3) + "..."
    }

    companion object {
        const val DEFAULT_MAX_SUMMARY_CHARS = 2_000
        const val DEFAULT_MAX_SNIPPET_CHARS = 160
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}

/**
 * KV-prefix-stable [ToolLoopTransformer] using epoch-based auto-compaction.
 *
 * Unlike [SlidingWindowTransformer], which evicts messages on every turn once the limit is reached
 * and invalidates the prompt KV-cache prefix on every turn, this transformer keeps message history
 * **strictly append-only within an epoch**:
 *
 * - Below the compaction watermark (`watermarkTokens` or optional `watermarkChars`), history is
 *   returned unchanged so every turn shares an identical leading prefix with prior turns.
 * - Once estimated history size hits the watermark and enough compactable non-system messages
 *   exist before the protected recent tail, older non-system turns (including any previous epoch
 *   checkpoint) are folded into **one** immutable epoch checkpoint [UserMessage] while preserving
 *   all [SystemMessage]s at the head and keeping every [AssistantMessageWithToolCalls] paired
 *   with all of its matching [ToolResultMessage]s.
 * - The resulting `[...systemMessages, epochCheckpoint, ...protectedTail]` becomes the immutable
 *   prefix for the new epoch, staying strictly append-only until the watermark is reached again.
 *
 * @param watermarkTokens Estimated token watermark that triggers epoch compaction (default 16,000)
 * @param protectedRecentMessages Minimum number of recent non-system messages kept verbatim in the tail (default 6)
 * @param watermarkChars Optional character watermark that also triggers epoch compaction when reached
 * @param minCompactableMessages Minimum non-checkpoint messages required before the tail to trigger compaction (default 1)
 * @param maxSummaryChars Maximum character length for the default deterministic summary (default 2,000)
 * @param tokenCountEstimator Estimator used when [BeforeLlmCallContext.tokenEstimate] is absent (default heuristic ~4 chars/token)
 * @param summarizer Optional pluggable summarizer; falls back to [DeterministicCompactionSummarizer] when null, throwing, or blank
 * @param logger Logger for compaction diagnostics
 */
class EpochCompactingToolLoopTransformer @JvmOverloads constructor(
    private val watermarkTokens: Int = DEFAULT_WATERMARK_TOKENS,
    private val protectedRecentMessages: Int = DEFAULT_PROTECTED_RECENT_MESSAGES,
    private val watermarkChars: Int? = null,
    private val minCompactableMessages: Int = DEFAULT_MIN_COMPACTABLE_MESSAGES,
    private val maxSummaryChars: Int = DeterministicCompactionSummarizer.DEFAULT_MAX_SUMMARY_CHARS,
    private val tokenCountEstimator: TokenCountEstimator<String> = TokenCountEstimator.heuristic(),
    private val summarizer: CompactionSummarizer? = null,
    private val logger: Logger = LoggerFactory.getLogger(EpochCompactingToolLoopTransformer::class.java),
) : ToolLoopTransformer {

    init {
        require(watermarkTokens > 0) { "watermarkTokens must be positive, got $watermarkTokens" }
        require(protectedRecentMessages >= 0) {
            "protectedRecentMessages must be non-negative, got $protectedRecentMessages"
        }
        if (watermarkChars != null) {
            require(watermarkChars > 0) { "watermarkChars must be positive, got $watermarkChars" }
        }
        require(minCompactableMessages >= 1) {
            "minCompactableMessages must be at least 1, got $minCompactableMessages"
        }
        require(maxSummaryChars > 0) { "maxSummaryChars must be positive, got $maxSummaryChars" }
    }

    private val defaultSummarizer = DeterministicCompactionSummarizer(maxSummaryChars = maxSummaryChars)
    private val statsRef = AtomicReference(CompactionStats())
    private val compactionLock = ReentrantLock()

    /**
     * Current immutable snapshot of compaction statistics.
     */
    val stats: CompactionStats
        get() = statsRef.get()

    /**
     * Reset observable compaction statistics back to epoch 0 defaults.
     */
    fun resetStats() {
        compactionLock.lock()
        try {
            statsRef.set(CompactionStats())
        } finally {
            compactionLock.unlock()
        }
    }

    override fun transformBeforeLlmCall(context: BeforeLlmCallContext): List<Message> =
        maybeCompact(
            history = context.history,
            iteration = context.iteration,
            contextTokenEstimate = context.tokenEstimate,
        )

    override fun transformAfterIteration(context: AfterIterationContext): List<Message> =
        maybeCompact(
            history = context.history,
            iteration = context.iteration,
            contextTokenEstimate = null,
        )

    private fun maybeCompact(
        history: List<Message>,
        iteration: Int,
        contextTokenEstimate: Int?,
    ): List<Message> {
        if (history.isEmpty()) return history

        if (!isWatermarkReached(history, contextTokenEstimate)) {
            return history
        }

        val systemMessages = history.filterIsInstance<SystemMessage>()
        val nonSystemMessages = history.filter { it !is SystemMessage }
        if (nonSystemMessages.isEmpty()) return history

        val splitIndex = findSafeSplitIndex(nonSystemMessages)
        if (splitIndex <= 0) return history

        val rawCompactable = nonSystemMessages.subList(0, splitIndex)
        val rawTail = nonSystemMessages.subList(splitIndex, nonSystemMessages.size)
        val (orphanTailPrefix, protectedTail) = partitionLeadingOrphanToolResults(rawTail)
        val compactable = rawCompactable + orphanTailPrefix

        val previousCheckpoint = compactable.lastOrNull(::isCheckpointMessage)
        val messagesToCompact = compactable.filterNot(::isCheckpointMessage)
        if (messagesToCompact.size < minCompactableMessages) {
            return history
        }

        val compactableChars = compactable.sumOf(::estimateMessageChars)

        compactionLock.lock()
        try {
            val current = statsRef.get()
            val nextEpoch = current.currentEpoch + 1
            val request = CompactionRequest(
                epoch = nextEpoch,
                messagesToCompact = messagesToCompact,
                previousSummary = previousCheckpoint?.content,
                iteration = iteration,
            )
            val summaryText = summarizeWithFallback(request)
            val checkpoint = UserMessage(
                content = summaryText,
                name = CHECKPOINT_MESSAGE_NAME,
            )
            val checkpointChars = estimateMessageChars(checkpoint)
            val saved = (compactableChars - checkpointChars).coerceAtLeast(0).toLong()

            statsRef.set(
                CompactionStats(
                    compactionsTriggered = current.compactionsTriggered + 1,
                    messagesCompacted = current.messagesCompacted + messagesToCompact.size,
                    charsSaved = current.charsSaved + saved,
                    currentEpoch = nextEpoch,
                )
            )

            logger.debug(
                "Compacted epoch {} (iteration={}): {} messages ({} chars) -> checkpoint ({} chars), saved {} chars, tail={} messages",
                nextEpoch,
                iteration,
                messagesToCompact.size,
                compactableChars,
                checkpointChars,
                saved,
                protectedTail.size,
            )

            return buildList(systemMessages.size + 1 + protectedTail.size) {
                addAll(systemMessages)
                add(checkpoint)
                addAll(protectedTail)
            }
        } finally {
            compactionLock.unlock()
        }
    }

    private fun isWatermarkReached(
        history: List<Message>,
        contextTokenEstimate: Int?,
    ): Boolean {
        val tokenEstimate = contextTokenEstimate ?: history.sumOf { message ->
            tokenCountEstimator.estimate(estimateMessageText(message))
        }
        if (tokenEstimate >= watermarkTokens) return true

        val charLimit = watermarkChars ?: return false
        val totalChars = history.sumOf(::estimateMessageChars)
        return totalChars >= charLimit
    }

    /**
     * Computes a split index in [nonSystemMessages] such that:
     * 1. At least [protectedRecentMessages] remain in the tail (when available).
     * 2. No [AssistantMessageWithToolCalls] is separated from its following [ToolResultMessage]s.
     * 3. No [ToolResultMessage] in the tail is orphaned from its parent [AssistantMessageWithToolCalls].
     */
    private fun findSafeSplitIndex(nonSystemMessages: List<Message>): Int {
        if (protectedRecentMessages == 0) {
            return nonSystemMessages.size
        }
        if (nonSystemMessages.size <= protectedRecentMessages) {
            return 0
        }

        val groupStarts = buildAtomicGroupStarts(nonSystemMessages)
        var splitIndex = nonSystemMessages.size
        for (g in groupStarts.indices.reversed()) {
            splitIndex = groupStarts[g]
            val tailCount = nonSystemMessages.size - splitIndex
            if (tailCount >= protectedRecentMessages) {
                break
            }
        }

        // Verify by toolCallId in case tool results are not strictly adjacent to their parent call.
        while (splitIndex > 0) {
            val tail = nonSystemMessages.subList(splitIndex, nonSystemMessages.size)
            val tailCallIds = tail.filterIsInstance<AssistantMessageWithToolCalls>()
                .flatMap { it.toolCalls }
                .mapTo(HashSet()) { it.id }

            val missingParentCallId = tail.filterIsInstance<ToolResultMessage>()
                .firstOrNull { it.toolCallId !in tailCallIds }
                ?.toolCallId
                ?: break

            val parentIndex = (splitIndex - 1 downTo 0).firstOrNull { idx ->
                val candidate = nonSystemMessages[idx]
                candidate is AssistantMessageWithToolCalls &&
                    candidate.toolCalls.any { it.id == missingParentCallId }
            } ?: break

            // Snap to the start of the group containing parentIndex.
            splitIndex = groupStarts.lastOrNull { it <= parentIndex } ?: parentIndex
        }

        return splitIndex
    }

    private fun buildAtomicGroupStarts(nonSystemMessages: List<Message>): List<Int> {
        val starts = mutableListOf<Int>()
        var i = 0
        while (i < nonSystemMessages.size) {
            starts.add(i)
            if (nonSystemMessages[i] is AssistantMessageWithToolCalls) {
                i++
                while (i < nonSystemMessages.size && nonSystemMessages[i] is ToolResultMessage) {
                    i++
                }
            } else {
                i++
            }
        }
        return starts
    }

    /**
     * Guards against malformed histories that already contain leading orphaned [ToolResultMessage]s
     * with no parent [AssistantMessageWithToolCalls] anywhere before them.
     */
    private fun partitionLeadingOrphanToolResults(tail: List<Message>): Pair<List<Message>, List<Message>> {
        val firstNonToolResult = tail.indexOfFirst { it !is ToolResultMessage }
        return when {
            firstNonToolResult == 0 -> emptyList<Message>() to tail
            firstNonToolResult < 0 -> tail to emptyList()
            else -> tail.subList(0, firstNonToolResult) to tail.subList(firstNonToolResult, tail.size)
        }
    }

    private fun summarizeWithFallback(request: CompactionRequest): String {
        val custom = summarizer ?: return defaultSummarizer.summarize(request)
        return try {
            val result = custom.summarize(request)
            if (result.isBlank()) {
                logger.warn(
                    "CompactionSummarizer returned blank summary for epoch {}; falling back to deterministic summary",
                    request.epoch,
                )
                defaultSummarizer.summarize(request)
            } else {
                result
            }
        } catch (e: Exception) {
            logger.warn(
                "CompactionSummarizer failed for epoch {} ({}); falling back to deterministic summary",
                request.epoch,
                e.message,
                e,
            )
            defaultSummarizer.summarize(request)
        }
    }

    private fun isCheckpointMessage(message: Message): Boolean =
        message is UserMessage && message.name == CHECKPOINT_MESSAGE_NAME

    private fun estimateMessageChars(message: Message): Int =
        when (message) {
            is AssistantMessageWithToolCalls ->
                message.content.length + message.toolCalls.sumOf { it.name.length + it.arguments.length }
            is ToolResultMessage ->
                message.toolName.length + message.content.length
            else ->
                message.content.length
        }

    private fun estimateMessageText(message: Message): String =
        when (message) {
            is AssistantMessageWithToolCalls -> if (message.toolCalls.isEmpty()) {
                message.content
            } else {
                buildString {
                    if (message.content.isNotEmpty()) {
                        append(message.content)
                        append('\n')
                    }
                    message.toolCalls.forEach { call ->
                        append(call.name)
                        append('(')
                        append(call.arguments)
                        append(")\n")
                    }
                }
            }
            is ToolResultMessage -> "${message.toolName}: ${message.content}"
            else -> message.content
        }

    companion object {
        const val DEFAULT_WATERMARK_TOKENS = 16_000
        const val DEFAULT_PROTECTED_RECENT_MESSAGES = 6
        const val DEFAULT_MIN_COMPACTABLE_MESSAGES = 1
        const val CHECKPOINT_MESSAGE_NAME = "epoch_compaction_checkpoint"
    }
}
