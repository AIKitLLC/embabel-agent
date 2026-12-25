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
@file:JvmName("OpenAiPromptCacheSupport")

package com.embabel.agent.openai.promptcache

import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.ai.model.PromptCacheRetention
import com.embabel.common.ai.model.getPromptCache
import com.embabel.common.ai.model.spi.InternalExtensionApi
import org.springframework.ai.openai.OpenAiChatOptions

private const val OPENAI_PROMPT_CACHE_KEY_EXTENSION = "openai.promptCacheKey"
private const val OPENAI_PROMPT_CACHE_RETENTION_EXTENSION = "openai.promptCacheRetention"

/** Mirrors `OpenAiResponsesOptions.PROMPT_CACHE_RETENTION`; kept local to avoid a package cycle. */
private const val OPENAI_PROMPT_CACHE_RETENTION_FIELD = "prompt_cache_retention"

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
internal fun withOpenAiPromptCacheKeyOn(options: LlmOptions, key: String): LlmOptions {
    require(key.isNotBlank()) { "OpenAI prompt cache key must not be blank" }
    return options.withExtension(OPENAI_PROMPT_CACHE_KEY_EXTENSION, key)
}

/**
 * Return the OpenAI `prompt_cache_key` configured on [LlmOptions], or null if unset.
 */
@OptIn(InternalExtensionApi::class)
internal fun openAiPromptCacheKeyOf(options: LlmOptions): String? =
    options.getExtension(OPENAI_PROMPT_CACHE_KEY_EXTENSION)

/**
 * Set the OpenAI `prompt_cache_retention` policy on [LlmOptions].
 */
@OptIn(InternalExtensionApi::class)
internal fun withOpenAiPromptCacheRetentionOn(
    options: LlmOptions,
    retention: OpenAiPromptCacheRetention,
): LlmOptions =
    options.withExtension(OPENAI_PROMPT_CACHE_RETENTION_EXTENSION, retention)

/**
 * Return the OpenAI [OpenAiPromptCacheRetention] configured on [LlmOptions], or null if unset.
 */
@OptIn(InternalExtensionApi::class)
internal fun openAiPromptCacheRetentionOf(options: LlmOptions): OpenAiPromptCacheRetention? =
    options.getExtension(OPENAI_PROMPT_CACHE_RETENTION_EXTENSION)

/**
 * Configure OpenAI prompt cache key and/or retention on [LlmOptions].
 */
internal fun withOpenAiPromptCachingOn(
    options: LlmOptions,
    key: String? = null,
    retention: OpenAiPromptCacheRetention? = null,
): LlmOptions {
    var updated = options
    key?.let { updated = withOpenAiPromptCacheKeyOn(updated, it) }
    retention?.let { updated = withOpenAiPromptCacheRetentionOn(updated, it) }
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
    val key = openAiPromptCacheKeyOf(options)
        ?: portable?.key?.takeIf { it.isNotBlank() }
    val retention = openAiPromptCacheRetentionOf(options)
        ?: portable?.retention?.toOpenAiRetention()

    key?.takeIf { it.isNotBlank() }?.let { builder.promptCacheKey(it) }
    retention?.let {
        builder.extraBody(mapOf(OPENAI_PROMPT_CACHE_RETENTION_FIELD to it.value))
    }
}

private fun PromptCacheRetention.toOpenAiRetention(): OpenAiPromptCacheRetention? = when (this) {
    PromptCacheRetention.DEFAULT -> null
    PromptCacheRetention.IN_MEMORY -> OpenAiPromptCacheRetention.IN_MEMORY
    PromptCacheRetention.EXTENDED -> OpenAiPromptCacheRetention.HOURS_24
}
