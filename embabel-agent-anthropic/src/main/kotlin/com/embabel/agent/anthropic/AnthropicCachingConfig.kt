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
package com.embabel.agent.anthropic

import com.embabel.chat.MessageRole
import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.ai.model.spi.InternalExtensionApi
import org.springframework.ai.anthropic.AnthropicCacheTtl

/**
 * Extension key for Anthropic caching configuration in LlmOptions.extensions.
 */
const val ANTHROPIC_CACHING_EXTENSION = "anthropic.caching"

/**
 * Configuration for Anthropic prompt caching.
 *
 * Anthropic's prompt caching feature allows you to cache large prompt contexts
 * (system prompts, tool definitions, conversation history) to reduce costs and latency.
 *
 * Key points:
 * - Cache TTL can be 5 minutes (default) or 1 hour (premium, 2x base input cost)
 * - Cache reads cost 10% of regular input tokens
 * - Cache writes have a 25% premium for 5-minute TTL or higher for 1-hour TTL
 * - Minimum cacheable content: 1024 tokens (4096 for newer models like Claude Sonnet 4.5)
 *
 * See: https://docs.anthropic.com/en/docs/build-with-claude/prompt-caching
 *
 * @param systemPrompt Cache the system prompt. Recommended for long system prompts
 *                     that don't change between requests.
 * @param tools Cache tool definitions. Recommended when using many tools or tools
 *              with large schemas.
 * @param conversationHistory Cache conversation history. Useful for long multi-turn
 *                            conversations where earlier context is reused.
 * @param messageTypeMinContentLengths Minimum content length (in characters) required
 *                                     for each message type to be eligible for caching.
 *                                     Messages shorter than this won't be cached.
 * @param messageTypeTtls Cache TTL (Time-To-Live) per message type.
 *                        Defaults to FIVE_MINUTES if not specified.
 * @param cacheToolResults Place a cache breakpoint on the latest tool result block in multi-turn
 *                         tool loops so prior tool outputs stay cached.
 * @param multiBlockSystemCaching Split multi-part system prompts into separate blocks and cache
 *                                all but the last (dynamic) block.
 * @param defaultTtl Default TTL applied to all message types when not overridden in
 *                   [messageTypeTtls] or [toolResultTtl].
 * @param toolResultMinContentLength Minimum content length for tool result messages
 *                                   (`MessageType.TOOL`) when [cacheToolResults] is enabled.
 * @param toolResultTtl Cache TTL for tool result messages (`MessageType.TOOL`).
 */
data class AnthropicCachingConfig(
    var systemPrompt: Boolean = false,
    var tools: Boolean = false,
    var conversationHistory: Boolean = false,
    var messageTypeMinContentLengths: MutableMap<MessageRole, Int> = mutableMapOf(),
    var messageTypeTtls: MutableMap<MessageRole, AnthropicCacheTtl> = mutableMapOf(),
    var cacheToolResults: Boolean = false,
    var multiBlockSystemCaching: Boolean = false,
    var defaultTtl: AnthropicCacheTtl? = null,
    var toolResultMinContentLength: Int? = null,
    var toolResultTtl: AnthropicCacheTtl? = null,
) {
    /**
     * Set minimum content length for a message type to be eligible for caching.
     */
    fun messageTypeMinContentLength(type: MessageRole, minLength: Int): AnthropicCachingConfig {
        messageTypeMinContentLengths[type] = minLength
        return this
    }

    /**
     * Set cache TTL for a message type.
     */
    fun messageTypeTtl(type: MessageRole, ttl: AnthropicCacheTtl): AnthropicCachingConfig {
        messageTypeTtls[type] = ttl
        return this
    }

    /**
     * Enable or disable caching breakpoints on the latest tool result message in tool loops.
     */
    @JvmOverloads
    fun cacheToolResults(enabled: Boolean = true): AnthropicCachingConfig {
        cacheToolResults = enabled
        return this
    }

    /**
     * Enable or disable multi-block system prompt caching.
     */
    @JvmOverloads
    fun multiBlockSystemCaching(enabled: Boolean = true): AnthropicCachingConfig {
        multiBlockSystemCaching = enabled
        return this
    }

    /**
     * Set a fallback cache TTL for all message types not explicitly overridden.
     */
    fun defaultTtl(ttl: AnthropicCacheTtl): AnthropicCachingConfig {
        defaultTtl = ttl
        return this
    }

    /**
     * Set minimum content length for tool result messages (`MessageType.TOOL`).
     */
    fun toolResultMinContentLength(minLength: Int): AnthropicCachingConfig {
        toolResultMinContentLength = minLength
        return this
    }

    /**
     * Set cache TTL for tool result messages (`MessageType.TOOL`).
     */
    fun toolResultTtl(ttl: AnthropicCacheTtl): AnthropicCachingConfig {
        toolResultTtl = ttl
        return this
    }

    companion object {
        /**
         * Recommended agentic/tool-loop auto-breakpoint preset: caches system prompt,
         * tool definitions, conversation history, tool results, and multi-block system prefixes.
         */
        @JvmStatic
        @JvmOverloads
        fun auto(ttl: AnthropicCacheTtl? = null): AnthropicCachingConfig = AnthropicCachingConfig(
            systemPrompt = true,
            tools = true,
            conversationHistory = true,
            cacheToolResults = true,
            multiBlockSystemCaching = true,
            defaultTtl = ttl,
        )
    }
}

/**
 * Add Anthropic caching configuration to LlmOptions.
 *
 * This extension function is only available when the embabel-agent-anthropic
 * module is on the classpath.
 *
 * Example:
 * ```kotlin
 * val options = LlmOptions()
 *     .withAnthropicCaching(
 *         systemPrompt = true,
 *         tools = true
 *     )
 * ```
 *
 * @param config The caching configuration
 * @return New LlmOptions with Anthropic caching configured
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.withAnthropicCaching(config: AnthropicCachingConfig): LlmOptions {
    return withExtension(ANTHROPIC_CACHING_EXTENSION, config)
}

/**
 * Add Anthropic caching configuration to LlmOptions using named parameters.
 *
 * Example:
 * ```kotlin
 * val options = LlmOptions()
 *     .withAnthropicCaching(
 *         systemPrompt = true,
 *         tools = true,
 *         conversationHistory = false
 *     )
 * ```
 *
 * @param systemPrompt Cache the system prompt
 * @param tools Cache tool definitions
 * @param conversationHistory Cache conversation history
 * @return New LlmOptions with Anthropic caching configured
 */
fun LlmOptions.withAnthropicCaching(
    systemPrompt: Boolean = false,
    tools: Boolean = false,
    conversationHistory: Boolean = false,
): LlmOptions {
    return withAnthropicCaching(
        AnthropicCachingConfig(
            systemPrompt = systemPrompt,
            tools = tools,
            conversationHistory = conversationHistory,
        ),
    )
}

/**
 * Enable Anthropic auto-breakpoint prompt caching preset (system prompt, tools,
 * conversation history, tool results, and multi-block system caching).
 */
@JvmOverloads
fun LlmOptions.withAnthropicAutoCaching(ttl: AnthropicCacheTtl? = null): LlmOptions =
    withAnthropicCaching(AnthropicCachingConfig.auto(ttl))

/**
 * Get Anthropic caching configuration from LlmOptions.
 *
 * @return The caching configuration, or null if not configured
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.getAnthropicCaching(): AnthropicCachingConfig? {
    return getExtension(ANTHROPIC_CACHING_EXTENSION)
}
