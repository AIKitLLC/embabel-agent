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
package com.embabel.agent.config.models.openai.responses.response

import com.openai.models.ResponsesModel
import com.openai.models.responses.ResponseFunctionToolCall
import com.openai.models.responses.ResponseOutputMessage
import com.openai.models.responses.ResponseStatus
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.metadata.ChatGenerationMetadata
import org.springframework.ai.chat.metadata.ChatResponseMetadata
import org.springframework.ai.chat.metadata.DefaultUsage
import org.springframework.ai.chat.model.ChatResponse
import org.springframework.ai.chat.model.Generation
import org.springframework.ai.retry.NonTransientAiException
import com.openai.models.responses.Response as OpenAiResponse

/**
 * Maps an OpenAI Responses API result to a Spring AI [ChatResponse].
 * Extracted from the chat model so response mapping is a single cohesive concern.
 */
internal object OpenAiResponsesResponseMapper {

    private val logger = LoggerFactory.getLogger("com.embabel.agent.config.models.openai.OpenAiResponsesChatModel")

    fun toChatResponse(response: OpenAiResponse): ChatResponse {
        raiseIfFailed(response)

        val content = response.output()
            .mapNotNull { it.message().orElse(null) }
            .flatMap { it.content() }
        raiseIfRefused(content)

        val text = content.mapNotNull { it.outputText().orElse(null)?.text() }.joinToString("\n")
        // A call the output limit cut short carries a fragment of its arguments: never dispatch it.
        val toolCalls = response.output()
            .filter { it.isFunctionCall() }
            .map { it.asFunctionCall() }
            .filter { it.status().orElse(null) in DISPATCHABLE_CALL_STATUSES }
            .map { AssistantMessage.ToolCall(it.callId(), FUNCTION_CALL_TYPE, it.name(), it.arguments()) }

        val usage = response.usage().orElse(null)?.let {
            // input_tokens already includes cached tokens; the details may be absent, so never call the throwing getters.
            val details = it._inputTokensDetails().asKnown().orElse(null)
            DefaultUsage(
                it.inputTokens().toInt(), it.outputTokens().toInt(), it.totalTokens().toInt(), it,
                details?._cachedTokens()?.asKnown()?.orElse(null),
                details?._cacheWriteTokens()?.asKnown()?.orElse(null),
            )
        }
        val metadata = ChatResponseMetadata.builder()
            .id(response.id())
            .model(modelNameOf(response.model()))
            .usage(usage)
            .build()

        // Always one generation, even when the model returned nothing usable: a reasoning model can
        // answer with reasoning items alone, and SpringAiLlmMessageSender dereferences the first
        // result without a null check.
        val assistantMessage = AssistantMessage.builder()
            .content(text)
            .toolCalls(toolCalls)
            .build()
        val generationMetadata = ChatGenerationMetadata.builder()
            .finishReason(finishReasonOf(response, toolCalls.isNotEmpty()))
            .build()
        return ChatResponse(listOf(Generation(assistantMessage, generationMetadata)), metadata)
    }

    /**
     * A call that produced no answer still arrives inside a `200`, so nothing throws on its own and
     * left alone it reads as a model with nothing to say. [NonTransientAiException] is what
     * `SpringAiRetryPolicy` reads to decide against a retry.
     */
    private fun raiseIfFailed(response: OpenAiResponse) {
        val status = response.status().orElse(null) ?: return
        if (status !in ANSWERLESS_STATUSES) return
        val error = response.error().orElse(null)
        throw NonTransientAiException(
            "OpenAI Responses API call ${status.asString()}: ${error?.message() ?: "no reason given"}"
        )
    }

    /** A refusal is `completed` with no output text — the same silence, from a different cause. */
    private fun raiseIfRefused(content: List<ResponseOutputMessage.Content>) {
        val refusal = content.firstNotNullOfOrNull { it.refusal().orElse(null)?.refusal() } ?: return
        throw NonTransientAiException("OpenAI Responses API call refused: $refusal")
    }

    /**
     * In the Chat Completions vocabulary the rest of Spring AI speaks. Earns its keep on
     * `incomplete`, routine here because `max_output_tokens` is spent on reasoning too: the partial
     * answer is worth returning, but silently it reads as a complete one.
     */
    private fun finishReasonOf(response: OpenAiResponse, hasToolCalls: Boolean): String =
        when (response.status().orElse(null)) {
            null, ResponseStatus.COMPLETED -> if (hasToolCalls) "tool_calls" else "stop"

            ResponseStatus.INCOMPLETE ->
                when (response.incompleteDetails().orElse(null)?.reason()?.orElse(null)) {
                    OpenAiResponse.IncompleteDetails.Reason.MAX_OUTPUT_TOKENS -> "length"
                    OpenAiResponse.IncompleteDetails.Reason.CONTENT_FILTER -> "content_filter"
                    else -> "incomplete"
                }.also { logger.warn("Incomplete response from {}: {}", modelNameOf(response.model()), it) }

            else -> response.status().get().asString()
        }

    /**
     * [ResponsesModel] is a union and each accessor throws unless it holds that variant: OpenAI's
     * own model ids deserialize to [ResponsesModel.chat], not to a plain string.
     */
    private fun modelNameOf(model: ResponsesModel): String = when {
        model.isString() -> model.asString()
        model.isChat() -> model.chat().get().asString()
        model.isOnly() -> model.only().get().asString()
        else -> model.toString()
    }

    /** The type Spring AI expects on an [AssistantMessage.ToolCall]. */
    private const val FUNCTION_CALL_TYPE = "function"

    /** Function-call statuses safe to dispatch; a call with no status is treated as finished. */
    private val DISPATCHABLE_CALL_STATUSES = setOf(null, ResponseFunctionToolCall.Status.COMPLETED)

    /** Terminal statuses that carry no answer at all. */
    private val ANSWERLESS_STATUSES = setOf(ResponseStatus.FAILED, ResponseStatus.CANCELLED)
}
