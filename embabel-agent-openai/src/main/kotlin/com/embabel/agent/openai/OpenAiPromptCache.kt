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

import com.embabel.agent.openai.promptcache.openAiPromptCacheKeyOf
import com.embabel.agent.openai.promptcache.openAiPromptCacheRetentionOf
import com.embabel.agent.openai.promptcache.withOpenAiPromptCacheKeyOn
import com.embabel.agent.openai.promptcache.withOpenAiPromptCacheRetentionOn
import com.embabel.agent.openai.promptcache.withOpenAiPromptCachingOn
import com.embabel.common.ai.model.LlmOptions

/**
 * Set the OpenAI `prompt_cache_key` on [LlmOptions] to improve cache routing affinity
 * for requests sharing a common prefix.
 */
fun LlmOptions.withOpenAiPromptCacheKey(key: String): LlmOptions =
    withOpenAiPromptCacheKeyOn(this, key)

/**
 * Return the OpenAI `prompt_cache_key` configured on [LlmOptions], or null if unset.
 */
fun LlmOptions.getOpenAiPromptCacheKey(): String? =
    openAiPromptCacheKeyOf(this)

/**
 * Set the OpenAI `prompt_cache_retention` policy on [LlmOptions].
 */
fun LlmOptions.withOpenAiPromptCacheRetention(retention: OpenAiPromptCacheRetention): LlmOptions =
    withOpenAiPromptCacheRetentionOn(this, retention)

/**
 * Return the OpenAI [OpenAiPromptCacheRetention] configured on [LlmOptions], or null if unset.
 */
fun LlmOptions.getOpenAiPromptCacheRetention(): OpenAiPromptCacheRetention? =
    openAiPromptCacheRetentionOf(this)

/**
 * Configure OpenAI prompt cache key and/or retention on [LlmOptions].
 */
@JvmOverloads
fun LlmOptions.withOpenAiPromptCaching(
    key: String? = null,
    retention: OpenAiPromptCacheRetention? = null,
): LlmOptions =
    withOpenAiPromptCachingOn(this, key, retention)
