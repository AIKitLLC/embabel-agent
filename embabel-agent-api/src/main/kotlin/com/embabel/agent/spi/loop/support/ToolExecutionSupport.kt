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
import com.embabel.agent.spi.loop.ToolCallResult
import com.embabel.agent.spi.loop.ToolInjectionContext
import com.embabel.agent.spi.loop.ToolInjectionStrategy
import com.embabel.chat.AssistantMessageWithToolCalls
import com.embabel.chat.Message
import com.embabel.chat.MessageRole
import com.embabel.chat.ToolCall
import com.embabel.chat.ToolResultMessage
import org.slf4j.Logger
import tools.jackson.databind.ObjectMapper

/** Result of provider-independent tool execution. */
internal data class ExecutedToolCall(
    val result: Tool.Result,
    val content: String,
)

/** Execute a tool and publish its before and after inspection callbacks. */
internal fun executeTool(
    tool: Tool,
    toolCall: ToolCall,
    toolCallContext: ToolCallContext,
    toolCallInspectors: List<ToolCallInspector>,
): ExecutedToolCall {
    toolCallInspectors.notifyBeforeToolCall(BeforeToolCallContext(toolCall))
    val started = System.currentTimeMillis()
    val result = tool.call(toolCall.arguments, toolCallContext)
    val content = when (result) {
        is Tool.Result.Text -> result.content
        is Tool.Result.WithArtifact -> result.content
        is Tool.Result.Error -> "Error: ${result.message}"
    }
    toolCallInspectors.notifyAfterToolCall(
        AfterToolCallContext(
            toolCall = toolCall,
            result = result,
            resultAsString = content,
            durationMs = System.currentTimeMillis() - started,
        )
    )
    return ExecutedToolCall(result, content)
}

/**
 * Evaluate and apply dynamic tool changes after a tool call.
 *
 * Centralizing decoration, deduplication, and tracking keeps injection semantics
 * consistent for every tool-loop implementation.
 */
internal fun applyToolInjection(
    toolCall: ToolCall,
    resultContent: String,
    conversationHistory: List<Message>,
    availableTools: MutableList<Tool>,
    iteration: Int,
    injectionStrategy: ToolInjectionStrategy,
    objectMapper: ObjectMapper,
    toolDecorator: ((Tool) -> Tool)?,
    injectedTools: MutableList<Tool>? = null,
    removedTools: MutableList<Tool>? = null,
    logger: Logger? = null,
) {
    val injection = injectionStrategy.evaluate(
        ToolInjectionContext(
            conversationHistory = conversationHistory,
            currentTools = availableTools,
            lastToolCall = ToolCallResult(
                toolName = toolCall.name,
                toolInput = toolCall.arguments,
                result = resultContent,
                resultObject = deserializeToolResult(resultContent, objectMapper, logger),
            ),
            iterationCount = iteration,
        )
    )
    if (!injection.hasChanges()) return

    val toolsToRemove = injection.toolsToRemove
    if (toolsToRemove.isNotEmpty()) {
        // Copy first: a strategy may return the loop's own tool list (an exclusive unfold does),
        // and removeIf below would empty it.
        val removedToolsCopy = toolsToRemove.toList()
        // Single pass with pre-sized set: avoids the intermediate name list on the hot path
        // while preserving encounter order for the log message.
        val removedNames = LinkedHashSet<String>(removedToolsCopy.size * 2 + 1)
        for (tool in removedToolsCopy) {
            removedNames.add(tool.definition.name)
        }
        availableTools.removeIf { it.definition.name in removedNames }
        removedTools?.addAll(removedToolsCopy)
        logger?.info(
            "Strategy removed {} tools after {}: {}",
            removedToolsCopy.size,
            toolCall.name,
            removedNames,
        )
    }

    // Single pass with pre-sized set instead of map{}.toSet() intermediate collections.
    val existingNames = HashSet<String>(availableTools.size * 2 + 1)
    for (tool in availableTools) {
        existingNames.add(tool.definition.name)
    }
    val toolsToAdd = injection.toolsToAdd
    var additions: List<Tool> = emptyList()
    var additionNames: List<String> = emptyList()
    if (toolsToAdd.isNotEmpty()) {
        // Fused decorate/filter/deduplicate: one allocation for the result, no lazy sequence
        // wrapper or intermediate lists. Keeps first-seen decorated tool per name.
        val seenNames = HashSet<String>(toolsToAdd.size * 2 + 1)
        val added = ArrayList<Tool>(toolsToAdd.size)
        val addedNames = ArrayList<String>(toolsToAdd.size)
        for (tool in toolsToAdd) {
            val decorated = toolDecorator?.invoke(tool) ?: tool
            val name = decorated.definition.name
            if (name !in existingNames && seenNames.add(name)) {
                added.add(decorated)
                addedNames.add(name)
            }
        }
        additions = added
        additionNames = addedNames
    }
    if (toolsToAdd.isNotEmpty() && additions.isEmpty()) {
        logger?.debug(
            "All {} tools already present after {}, skipping",
            toolsToAdd.size,
            toolCall.name,
        )
    }
    if (additions.isNotEmpty()) {
        // Sort additions deterministically while appending after existing tools so the KV-prefix stays intact.
        availableTools.addAll(additions.sortedBy { it.definition.name })
        injectedTools?.addAll(additions)
        logger?.info(
            "Strategy injected {} tools after {}: {}",
            additions.size,
            toolCall.name,
            additionNames,
        )
    }
}

private fun deserializeToolResult(
    content: String,
    objectMapper: ObjectMapper,
    logger: Logger?,
): Any? {
    val trimmed = content.trimStart()
    if (!trimmed.startsWith('{') && !trimmed.startsWith('[')) return null
    return try {
        objectMapper.readValue(content, Any::class.java)
    } catch (e: Exception) {
        logger?.debug("Could not deserialize tool result as JSON: {}", e.message)
        null
    }
}

/**
 * Deduplicates tools by [Tool.Definition.name] (preserving the first occurrence) and sorts them
 * canonically by name so identical tool sets always serialize in identical order for KV-prefix caching.
 */
internal fun canonicalizeTools(tools: List<Tool>): MutableList<Tool> =
    tools.distinctBy { it.definition.name }
        .sortedBy { it.definition.name }
        .toMutableList()

internal data class ToolDefinitionSnapshot(
    val name: String,
    val description: String,
    val inputSchemaJson: String,
) {
    companion object {
        fun from(tool: Tool): ToolDefinitionSnapshot = ToolDefinitionSnapshot(
            name = tool.definition.name,
            description = tool.definition.description,
            inputSchemaJson = tool.definition.inputSchema.toJsonSchema(),
        )
    }
}

internal data class MessagePrefixSnapshot(
    val role: MessageRole,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
) {
    companion object {
        fun from(message: Message): MessagePrefixSnapshot = MessagePrefixSnapshot(
            role = message.role,
            content = message.content,
            toolCalls = (message as? AssistantMessageWithToolCalls)?.toolCalls ?: emptyList(),
            toolCallId = (message as? ToolResultMessage)?.toolCallId,
            toolName = (message as? ToolResultMessage)?.toolName,
        )
    }
}

/**
 * Guards KV-prefix stability across iterations of a tool loop.
 *
 * - Enforces that surviving tools keep their exact prior prefix order (with any newly injected
 *   tools placed strictly after them in canonical order).
 * - Detects and warns if a surviving tool's definition/schema mutates mid-loop.
 * - Detects message-prefix breaks between iterations (distinguishing expected transformer
 *   compaction from unexpected history mutation).
 */
internal class PrefixStabilityGuard(
    private val logger: Logger,
) {
    private var previousTools: List<ToolDefinitionSnapshot> = emptyList()
    private var previousMessages: List<MessagePrefixSnapshot> = emptyList()

    var toolPrefixRepairs: Int = 0
        private set
    var toolSchemaMutations: Int = 0
        private set
    var unexpectedMessagePrefixBreaks: Int = 0
        private set

    fun guardToolPrefix(
        availableTools: MutableList<Tool>,
        removedNamesSinceLastCall: Set<String>,
    ) {
        if (previousTools.isEmpty()) return

        val expectedSurvivingNames = previousTools
            .map { it.name }
            .filter { it !in removedNamesSinceLastCall }
        val expectedSurvivingSet = expectedSurvivingNames.toSet()

        val currentByName = linkedMapOf<String, Tool>()
        for (tool in availableTools) {
            currentByName.putIfAbsent(tool.definition.name, tool)
        }

        val currentNames = availableTools.map { it.definition.name }
        val actualSurvivingNames = currentNames.filter { it in expectedSurvivingSet }
        val expectedPrefixLength = expectedSurvivingNames.size
        val survivingArePrefix = currentNames.size >= expectedPrefixLength &&
            currentNames.subList(0, expectedPrefixLength) == expectedSurvivingNames

        if (!survivingArePrefix && actualSurvivingNames.toSet() == expectedSurvivingSet) {
            toolPrefixRepairs++
            logger.warn(
                "Tool prefix order changed mid-loop without removal (expected prefix {}, was {}); restoring prefix order to preserve KV cache",
                expectedSurvivingNames,
                currentNames,
            )
            val reordered = mutableListOf<Tool>()
            for (name in expectedSurvivingNames) {
                currentByName[name]?.let { reordered.add(it) }
            }
            availableTools
                .asSequence()
                .filter { it.definition.name !in expectedSurvivingSet }
                .distinctBy { it.definition.name }
                .sortedBy { it.definition.name }
                .forEach { reordered.add(it) }
            availableTools.clear()
            availableTools.addAll(reordered)
        }
    }

    fun recordAndVerifyBeforeCall(
        messages: List<Message>,
        tools: List<Tool>,
        hasTransformers: Boolean,
    ) {
        val currentSnapshots = tools.map { ToolDefinitionSnapshot.from(it) }

        if (previousTools.isNotEmpty()) {
            val previousByName = previousTools.associateBy { it.name }
            for (snapshot in currentSnapshots) {
                val prev = previousByName[snapshot.name] ?: continue
                if (prev != snapshot) {
                    toolSchemaMutations++
                    logger.warn(
                        "Tool '{}' definition or input schema changed mid-loop, which invalidates provider KV prefix cache",
                        snapshot.name,
                    )
                }
            }
        }

        val messageSnapshots = messages.map { MessagePrefixSnapshot.from(it) }
        if (previousMessages.isNotEmpty()) {
            val prefixIntact = messageSnapshots.size >= previousMessages.size &&
                previousMessages.indices.all { i -> messageSnapshots[i] == previousMessages[i] }
            if (!prefixIntact) {
                if (hasTransformers) {
                    logger.debug(
                        "Message prefix changed before LLM call (previous={}, current={}) via ToolLoopTransformer",
                        previousMessages.size,
                        messageSnapshots.size,
                    )
                } else {
                    unexpectedMessagePrefixBreaks++
                    logger.warn(
                        "Message prefix changed mid-loop without ToolLoopTransformer (previous={}, current={}); KV cache invalidated",
                        previousMessages.size,
                        messageSnapshots.size,
                    )
                }
            }
        }

        previousTools = currentSnapshots
        previousMessages = messageSnapshots
    }
}
