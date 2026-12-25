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
package com.embabel.agent.config.models.openai.responses.request.mapper

import com.embabel.agent.config.models.openai.responses.request.OpenAiResponsesOptions
import com.embabel.agent.config.models.openai.responses.request.input.OpenAiResponsesInputMapper
import com.embabel.agent.config.models.openai.responses.request.schema.OpenAiResponsesSchemaMapper
import com.openai.models.Reasoning
import com.openai.models.ReasoningEffort
import com.openai.models.responses.ResponseCreateParams
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.openai.OpenAiChatOptions
import tools.jackson.databind.ObjectMapper

/**
 * Maps a Spring AI [Prompt] to OpenAI Responses API create parameters.
 * Extracted from the chat model so request mapping is a single cohesive concern.
 */
internal object OpenAiResponsesRequestMapper {

    fun createParams(prompt: Prompt, defaultOptions: OpenAiChatOptions, objectMapper: ObjectMapper): ResponseCreateParams {
        val options = prompt.options
        val builder = ResponseCreateParams.builder()
            .model(modelOf(options, defaultOptions))
            .inputOfResponse(OpenAiResponsesInputMapper.inputItemsOf(prompt))
        // Client headers are configured by OpenAiCompatibleModelFactory. Add this prompt's headers
        // to the request; the SDK replaces matching client headers and keeps all other headers.
        (options as? OpenAiChatOptions)?.customHeaders.orEmpty().forEach { (name, value) ->
            builder.replaceAdditionalHeaders(name, value)
        }
        previousResponseIdOf(options, defaultOptions)?.let(builder::previousResponseId)
        promptCacheKeyOf(options, defaultOptions)?.let(builder::promptCacheKey)
        promptCacheRetentionOf(options, defaultOptions)?.let(builder::promptCacheRetention)
        val requestStore = (options as? OpenAiChatOptions)?.extraBody?.get(OpenAiResponsesOptions.STORE)
        val store = (requestStore?.takeIf { it is Boolean }
            ?: defaultOptions.extraBody?.get(OpenAiResponsesOptions.STORE)) as? Boolean
        store?.let { builder.store(it) }
        maxOutputTokensOf(options, defaultOptions)?.let { builder.maxOutputTokens(it.toLong()) }
        ((options as? OpenAiChatOptions)?.reasoningEffort ?: defaultOptions.reasoningEffort)?.let {
            builder.reasoning(Reasoning.builder().effort(ReasoningEffort.of(it)).build())
        }
        OpenAiResponsesSchemaMapper.toolsOf(options, objectMapper).takeIf { it.isNotEmpty() }?.let(builder::tools)
        OpenAiResponsesSchemaMapper.textConfigOf(options, objectMapper)?.let(builder::text)
        // No sampling parameters. Gpt5ChatOptionsConverter stopped setting them, and the Responses
        // API has no presence/frequency penalty to carry them anyway; options built elsewhere are
        // dropped here rather than refused by the endpoint.
        return builder.build()
    }

    /**
     * Returns the stored response ID to continue, preferring request options over the configured
     * default and ignoring blank values.
     */
    private fun previousResponseIdOf(options: ChatOptions?, defaultOptions: OpenAiChatOptions): String? =
        ((options as? OpenAiChatOptions)?.extraBody?.get(OpenAiResponsesOptions.PREVIOUS_RESPONSE_ID)
            ?: defaultOptions.extraBody?.get(OpenAiResponsesOptions.PREVIOUS_RESPONSE_ID))
            ?.toString()
            ?.takeIf { it.isNotBlank() }

    /**
     * Returns the prompt cache routing key, preferring request options over configured defaults
     * and ignoring blank values.
     */
    private fun promptCacheKeyOf(options: ChatOptions?, defaultOptions: OpenAiChatOptions): String? =
        (options as? OpenAiChatOptions)?.promptCacheKey?.takeIf { it.isNotBlank() }
            ?: defaultOptions.promptCacheKey?.takeIf { it.isNotBlank() }

    /**
     * Returns the prompt cache retention policy, preferring request options over configured defaults
     * and ignoring blank values.
     */
    private fun promptCacheRetentionOf(
        options: ChatOptions?,
        defaultOptions: OpenAiChatOptions,
    ): ResponseCreateParams.PromptCacheRetention? =
        toPromptCacheRetention(
            (options as? OpenAiChatOptions)?.extraBody?.get(OpenAiResponsesOptions.PROMPT_CACHE_RETENTION)
        ) ?: toPromptCacheRetention(defaultOptions.extraBody?.get(OpenAiResponsesOptions.PROMPT_CACHE_RETENTION))

    private fun toPromptCacheRetention(raw: Any?): ResponseCreateParams.PromptCacheRetention? =
        when (raw) {
            null -> null
            is ResponseCreateParams.PromptCacheRetention -> raw
            else -> raw.toString().trim().takeIf { it.isNotEmpty() }?.let {
                ResponseCreateParams.PromptCacheRetention.of(it)
            }
        }

    /**
     * Since #1857 the provider converters stamp the configured model themselves, so a request built
     * through one always carries it. The default covers options built without a converter.
     */
    private fun modelOf(options: ChatOptions?, defaultOptions: OpenAiChatOptions): String =
        options?.model
            ?: defaultOptions.model
            ?: error("No model configured for a Responses API call")

    /**
     * The models reached over this transport are served by
     * [com.embabel.agent.openai.Gpt5ChatOptionsConverter], which carries the caller's limit on
     * `maxCompletionTokens` because the GPT-5 family rejects `max_tokens`. Both fields are read so
     * that options built elsewhere still get their limit through.
     *
     * `max_output_tokens` covers reasoning tokens as well as visible output, so a limit sized for
     * the answer alone comes back truncated.
     */
    private fun maxOutputTokensOf(options: ChatOptions?, defaultOptions: OpenAiChatOptions): Int? {
        val openAiOptions = options as? OpenAiChatOptions
        return openAiOptions?.maxCompletionTokens
            ?: openAiOptions?.maxTokens
            ?: defaultOptions.maxCompletionTokens
            ?: defaultOptions.maxTokens
    }
}
