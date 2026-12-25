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
@file:JvmName("OpenAiPromptCache")

package com.embabel.agent.openai

import com.embabel.agent.config.models.openai.OpenAiResponsesOptions
import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.ai.model.PromptCacheRetention
import com.embabel.common.ai.model.getPromptCache
import com.embabel.common.ai.model.spi.InternalExtensionApi
import org.springframework.ai.openai.OpenAiChatOptions

private const val OPENAI_PROMPT_CACHE_KEY_EXTENSION = "openai.promptCacheKey"
private const val OPENAI_PROMPT_CACHE_RETENTION_EXTENSION = "openai.promptCacheRetention"

/**
 * Prompt cache retention policy supported by OpenAI Chat Completions and Responses APIs.
 */
enum class OpenAiPromptCacheRetention(
    /** Wire value expected by OpenAI's `prompt_cache_retention` field. */
    val value: String,
) {
    IN_MEMORY("in_memory"),
    HOURS_24("24h"),
}

/**
 * Set the OpenAI `prompt_cache_key` on [LlmOptions] to improve cache routing affinity
 * for requests sharing a common prefix.
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.withOpenAiPromptCacheKey(key: String): LlmOptions {
    require(key.isNotBlank()) { "OpenAI prompt cache key must not be blank" }
    return withExtension(OPENAI_PROMPT_CACHE_KEY_EXTENSION, key)
}

/**
 * Return the OpenAI `prompt_cache_key` configured on [LlmOptions], or null if unset.
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.getOpenAiPromptCacheKey(): String? =
    getExtension(OPENAI_PROMPT_CACHE_KEY_EXTENSION)

/**
 * Set the OpenAI `prompt_cache_retention` policy on [LlmOptions].
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.withOpenAiPromptCacheRetention(retention: OpenAiPromptCacheRetention): LlmOptions =
    withExtension(OPENAI_PROMPT_CACHE_RETENTION_EXTENSION, retention)

/**
 * Return the OpenAI [OpenAiPromptCacheRetention] configured on [LlmOptions], or null if unset.
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.getOpenAiPromptCacheRetention(): OpenAiPromptCacheRetention? =
    getExtension(OPENAI_PROMPT_CACHE_RETENTION_EXTENSION)

/**
 * Configure OpenAI prompt cache key and/or retention on [LlmOptions].
 */
@JvmOverloads
fun LlmOptions.withOpenAiPromptCaching(
    key: String? = null,
    retention: OpenAiPromptCacheRetention? = null,
): LlmOptions {
    var updated = this
    key?.let { updated = updated.withOpenAiPromptCacheKey(it) }
    retention?.let { updated = updated.withOpenAiPromptCacheRetention(it) }
    return updated
}

/**
 * Applies OpenAI prompt cache settings from [LlmOptions] (OpenAI-specific extensions first,
 * falling back to portable [com.embabel.common.ai.model.PromptCacheConfig] when enabled).
 * Leaves [OpenAiChatOptions] untouched when no prompt cache options are set.
 */
internal fun applyOpenAiPromptCaching(
    builder: OpenAiChatOptions.Builder,
    options: LlmOptions,
) {
    val portable = options.getPromptCache()?.takeIf { it.enabled }
    val key = options.getOpenAiPromptCacheKey()
        ?: portable?.key?.takeIf { it.isNotBlank() }
    val retention = options.getOpenAiPromptCacheRetention()
        ?: portable?.retention?.toOpenAiRetention()

    key?.takeIf { it.isNotBlank() }?.let { builder.promptCacheKey(it) }
    retention?.let {
        builder.extraBody(mapOf(OpenAiResponsesOptions.PROMPT_CACHE_RETENTION to it.value))
    }
}

private fun PromptCacheRetention.toOpenAiRetention(): OpenAiPromptCacheRetention? = when (this) {
    PromptCacheRetention.DEFAULT -> null
    PromptCacheRetention.IN_MEMORY -> OpenAiPromptCacheRetention.IN_MEMORY
    PromptCacheRetention.EXTENDED -> OpenAiPromptCacheRetention.HOURS_24
}
