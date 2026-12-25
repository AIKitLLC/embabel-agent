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
package com.embabel.agent.config.models.openai.responses

import com.embabel.agent.api.models.OpenAiModels
import com.embabel.agent.config.models.openai.responses.request.mapper.OpenAiResponsesRequestMapper
import com.embabel.agent.config.models.openai.responses.response.OpenAiResponsesResponseMapper
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import com.openai.client.OpenAIClient
import io.micrometer.observation.ObservationRegistry
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.chat.model.ChatResponse
import org.springframework.ai.chat.observation.ChatModelObservationContext
import org.springframework.ai.chat.observation.ChatModelObservationDocumentation
import org.springframework.ai.chat.observation.DefaultChatModelObservationConvention
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.openai.OpenAiChatOptions
import reactor.core.publisher.Flux
import java.util.function.Supplier

/**
 * Spring AI [ChatModel] backed by the OpenAI Responses API, which serves the `*-pro` models and
 * carries tool calls for the GPT-5.6 and GPT-6 tiers.
 *
 * Spring AI has no client for that endpoint — native support is milestoned for 2.1
 * (spring-ai#2962) — so this adapts the official OpenAI SDK, as
 * [com.embabel.agent.config.models.ocigenai.OciGenAiChatModel] adapts the OCI SDK.
 *
 * Only the single request/response exchange is mapped. Embabel drives its own tool loop, so the
 * stateful half of the Responses API — background mode, server-side conversation state, remote
 * MCP — is deliberately unused, and requests are non-streaming. User messages may carry images and
 * files.
 *
 * Headers in the prompt's [OpenAiChatOptions] override client headers with the same name,
 * ignoring case. Other client headers are unchanged.
 *
 * @see <a href="https://github.com/embabel/embabel-agent/issues/1758">Issue 1758</a>
 * @see <a href="https://github.com/spring-projects/spring-ai/issues/2962">spring-ai#2962</a>
 */
class OpenAiResponsesChatModel(
    private val client: OpenAIClient,
    private val defaultOptions: OpenAiChatOptions,
    private val observationRegistry: ObservationRegistry,
    private val objectMapper: ObjectMapper,
    /** Reported on the chat observation; a compatible endpoint names its own provider. */
    private val provider: String,
) : ChatModel {

    /** The published constructor, kept so code compiled against it still links; reports OpenAI. */
    constructor(
        client: OpenAIClient,
        defaultOptions: OpenAiChatOptions,
        observationRegistry: ObservationRegistry = ObservationRegistry.NOOP,
        objectMapper: ObjectMapper = JsonMapper.builder().build(),
    ) : this(client, defaultOptions, observationRegistry, objectMapper, OpenAiModels.PROVIDER)

    /**
     * Observed under the same convention as Spring AI's own chat models. Embabel's `embabel.llm`
     * and `embabel.tool_loop` spans are deliberately thin because they expect the generation
     * content — prompt, completion, token counts — on this nested observation; without it, calls
     * to these models would drop out of every trace.
     */
    override fun call(prompt: Prompt): ChatResponse {
        val context = ChatModelObservationContext.builder()
            .prompt(prompt)
            .provider(provider)
            .build()

        return ChatModelObservationDocumentation.CHAT_MODEL_OPERATION
            .observation(null, OBSERVATION_CONVENTION, { context }, observationRegistry)
            .observe(
                Supplier {
                    OpenAiResponsesResponseMapper.toChatResponse(
                        client.responses().create(
                            OpenAiResponsesRequestMapper.createParams(prompt, defaultOptions, objectMapper)
                        )
                    ).also { context.response = it }
                }
            )!!
    }

    /** Defensive copy: Spring AI hands these to callers that may mutate them. */
    override fun getDefaultOptions(): ChatOptions = defaultOptions.mutate().build()

    /** Throwing is how `StreamingCapabilityVerifier` learns this model has no stream. */
    override fun stream(prompt: Prompt): Flux<ChatResponse> =
        throw UnsupportedOperationException(
            "Streaming is not supported for OpenAI models served over the Responses API"
        )

    private companion object {
        val OBSERVATION_CONVENTION = DefaultChatModelObservationConvention()
    }
}
