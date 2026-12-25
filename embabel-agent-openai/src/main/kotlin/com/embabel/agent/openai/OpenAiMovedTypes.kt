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
package com.embabel.agent.openai

/**
 * Compatibility aliases for public types that now live in cohesive sub-packages
 * ([com.embabel.agent.openai.client] and [com.embabel.agent.openai.converters]).
 * Existing Kotlin callers importing these types from `com.embabel.agent.openai`
 * continue to compile unchanged.
 */
typealias OpenAiClientTimeouts = com.embabel.agent.openai.client.OpenAiClientTimeouts

typealias OpenAiCompatibleClientProperties =
    com.embabel.agent.openai.client.OpenAiCompatibleClientProperties

typealias StandardOpenAiOptionsConverter =
    com.embabel.agent.openai.converters.StandardOpenAiOptionsConverter

typealias Gpt5ChatOptionsConverter = com.embabel.agent.openai.converters.Gpt5ChatOptionsConverter

typealias CapabilityAwareOpenAiOptionsConverter =
    com.embabel.agent.openai.converters.CapabilityAwareOpenAiOptionsConverter

typealias ModelCapabilities = com.embabel.agent.openai.converters.ModelCapabilities

typealias SamplingParameterNames = com.embabel.agent.openai.converters.SamplingParameterNames

typealias OpenAiPromptCacheRetention =
    com.embabel.agent.openai.promptcache.OpenAiPromptCacheRetention
