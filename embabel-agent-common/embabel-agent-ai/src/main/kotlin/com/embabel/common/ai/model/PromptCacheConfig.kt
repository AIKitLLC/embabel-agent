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
@file:JvmName("PromptCacheOptions")

package com.embabel.common.ai.model

import com.embabel.common.ai.model.spi.InternalExtensionApi

private const val PROMPT_CACHE_ENABLED_EXTENSION = "prompt.cache.enabled"
private const val PROMPT_CACHE_KEY_EXTENSION = "prompt.cache.key"
private const val PROMPT_CACHE_RETENTION_EXTENSION = "prompt.cache.retention"

/**
 * Provider-neutral prompt cache retention preference.
 *
 * Provider converters map these values when supported:
 * - OpenAI maps [IN_MEMORY] to `in_memory` and [EXTENDED] to `24h`.
 * - Anthropic maps [IN_MEMORY] to a 5-minute TTL and [EXTENDED] to a 1-hour TTL.
 * - [DEFAULT] leaves retention at the provider's default.
 */
enum class PromptCacheRetention {
    DEFAULT,
    IN_MEMORY,
    EXTENDED,
}

/**
 * Provider-neutral prompt caching configuration stored in [LlmOptions.extensions].
 *
 * Keeping this in [LlmOptions.extensions] preserves binary and Java source compatibility
 * on [LlmOptions] while letting callers configure caching portably across providers.
 */
data class PromptCacheConfig(
    val enabled: Boolean = true,
    val key: String? = null,
    val retention: PromptCacheRetention = PromptCacheRetention.DEFAULT,
)

/**
 * Enable or disable portable prompt caching on [LlmOptions].
 *
 * Provider-specific options (such as `withAnthropicCaching` or `withOpenAiPromptCacheKey`)
 * take precedence when both are set.
 */
@OptIn(InternalExtensionApi::class)
@JvmOverloads
fun LlmOptions.withPromptCaching(enabled: Boolean = true): LlmOptions =
    withExtension(PROMPT_CACHE_ENABLED_EXTENSION, enabled)

/**
 * Set a portable prompt cache routing/prefix key on [LlmOptions].
 *
 * Also marks prompt caching as enabled unless explicitly disabled via `withPromptCaching(false)`.
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.withPromptCacheKey(key: String): LlmOptions {
    require(key.isNotBlank()) { "Prompt cache key must not be blank" }
    return withExtension(PROMPT_CACHE_KEY_EXTENSION, key)
}

/**
 * Set a portable prompt cache retention preference on [LlmOptions].
 *
 * Also marks prompt caching as enabled unless explicitly disabled via `withPromptCaching(false)`.
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.withPromptCacheRetention(retention: PromptCacheRetention): LlmOptions =
    withExtension(PROMPT_CACHE_RETENTION_EXTENSION, retention)

/**
 * Apply a [PromptCacheConfig] to [LlmOptions].
 */
fun LlmOptions.withPromptCache(config: PromptCacheConfig): LlmOptions {
    var updated = withPromptCaching(config.enabled)
    config.key?.takeIf { it.isNotBlank() }?.let { updated = updated.withPromptCacheKey(it) }
    if (config.retention != PromptCacheRetention.DEFAULT) {
        updated = updated.withPromptCacheRetention(config.retention)
    }
    return updated
}

/**
 * Return the explicit prompt caching enabled flag if configured, or null otherwise.
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.isPromptCachingEnabled(): Boolean? =
    getExtension(PROMPT_CACHE_ENABLED_EXTENSION)

/**
 * Return the portable prompt cache key if configured, or null otherwise.
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.getPromptCacheKey(): String? =
    getExtension(PROMPT_CACHE_KEY_EXTENSION)

/**
 * Return the portable prompt cache retention if configured, or null otherwise.
 */
@OptIn(InternalExtensionApi::class)
fun LlmOptions.getPromptCacheRetention(): PromptCacheRetention? =
    getExtension(PROMPT_CACHE_RETENTION_EXTENSION)

/**
 * Return the effective portable [PromptCacheConfig], or null if no portable prompt cache
 * setting was configured.
 */
fun LlmOptions.getPromptCache(): PromptCacheConfig? {
    val enabledFlag = isPromptCachingEnabled()
    val key = getPromptCacheKey()
    val retention = getPromptCacheRetention()
    if (enabledFlag == null && key == null && retention == null) {
        return null
    }
    return PromptCacheConfig(
        enabled = enabledFlag ?: true,
        key = key,
        retention = retention ?: PromptCacheRetention.DEFAULT,
    )
}
