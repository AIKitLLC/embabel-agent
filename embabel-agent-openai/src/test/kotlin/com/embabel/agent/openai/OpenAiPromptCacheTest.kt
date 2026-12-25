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

import com.embabel.agent.api.models.OpenAiModels
import com.embabel.agent.config.models.openai.OpenAiResponsesChatModel
import com.embabel.agent.config.models.openai.OpenAiResponsesOptions
import com.embabel.agent.spi.support.springai.SpringAiLlmService
import com.embabel.chat.UserMessage
import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.ai.model.PerTokenPricingModel
import com.embabel.common.ai.model.PromptCacheRetention
import com.embabel.common.ai.model.withPromptCacheKey
import com.embabel.common.ai.model.withPromptCacheRetention
import com.embabel.common.ai.model.withPromptCaching
import com.openai.client.OpenAIClient
import com.openai.models.responses.Response
import com.openai.models.responses.ResponseCreateParams
import com.openai.models.responses.ResponseOutputItem
import com.openai.models.responses.ResponseOutputMessage
import com.openai.models.responses.ResponseOutputText
import com.openai.models.responses.ResponseStatus
import com.openai.services.blocking.ResponseService
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.openai.OpenAiChatOptions
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Tests OpenAI prompt cache key and retention propagation across converters, Responses API, and wire JSON. */
class OpenAiPromptCacheTest {

    @Nested
    inner class OptionsConverterMapping {

        @Test
        fun `default LlmOptions leaves promptCacheKey and extraBody unset`() {
            val converters = listOf(
                CapabilityAwareOpenAiOptionsConverter(),
                Gpt5ChatOptionsConverter,
                StandardOpenAiOptionsConverter,
                OpenAiChatOptionsConverter,
            )
            for (converter in converters) {
                val opts = converter.convertOptions(LlmOptions(), "gpt-4.1") as OpenAiChatOptions
                assertNull(opts.promptCacheKey)
                assertNull(opts.extraBody)
            }
        }

        @Test
        fun `blank OpenAI prompt cache key is rejected`() {
            assertThrows(IllegalArgumentException::class.java) {
                LlmOptions().withOpenAiPromptCacheKey("  ")
            }
        }

        @Test
        fun `OpenAI prompt cache key and retention map across all converters`() {
            val llmOptions = LlmOptions().withOpenAiPromptCaching(
                key = "embabel-cache-key",
                retention = OpenAiPromptCacheRetention.HOURS_24,
            )
            val converters = listOf(
                CapabilityAwareOpenAiOptionsConverter(),
                Gpt5ChatOptionsConverter,
                StandardOpenAiOptionsConverter,
                OpenAiChatOptionsConverter,
            )

            for (converter in converters) {
                val opts = converter.convertOptions(llmOptions, "gpt-5") as OpenAiChatOptions
                assertEquals("embabel-cache-key", opts.promptCacheKey)
                assertEquals(
                    mapOf(OpenAiResponsesOptions.PROMPT_CACHE_RETENTION to "24h"),
                    opts.extraBody,
                )
            }
        }

        @Test
        fun `OpenAI-specific extensions override portable prompt cache settings`() {
            val llmOptions = LlmOptions()
                .withPromptCacheKey("portable-key")
                .withPromptCacheRetention(PromptCacheRetention.IN_MEMORY)
                .withOpenAiPromptCacheKey("openai-key")
                .withOpenAiPromptCacheRetention(OpenAiPromptCacheRetention.HOURS_24)

            val opts = CapabilityAwareOpenAiOptionsConverter()
                .convertOptions(llmOptions, "gpt-5") as OpenAiChatOptions

            assertEquals("openai-key", opts.promptCacheKey)
            assertEquals("24h", opts.extraBody[OpenAiResponsesOptions.PROMPT_CACHE_RETENTION])
        }

        @Test
        fun `portable prompt cache falls back cleanly and honors explicit opt-out`() {
            val enabled = LlmOptions()
                .withPromptCacheKey("portable-key")
                .withPromptCacheRetention(PromptCacheRetention.IN_MEMORY)
            val converted = CapabilityAwareOpenAiOptionsConverter()
                .convertOptions(enabled, "gpt-5") as OpenAiChatOptions
            assertEquals("portable-key", converted.promptCacheKey)
            assertEquals("in_memory", converted.extraBody[OpenAiResponsesOptions.PROMPT_CACHE_RETENTION])

            val optedOut = enabled.withPromptCaching(false)
            val convertedOptOut = CapabilityAwareOpenAiOptionsConverter()
                .convertOptions(optedOut, "gpt-5") as OpenAiChatOptions
            assertNull(convertedOptOut.promptCacheKey)
            assertNull(convertedOptOut.extraBody)
        }

        @Test
        fun `reasoning effort and timeout wrappers preserve promptCacheKey and extraBody`() {
            val wrapped = OpenAiClientTimeouts(read = Duration.ofSeconds(45)).optionsConverter(
                OpenAiReasoningEffortOptionsConverter(Gpt5ChatOptionsConverter)
            )
            val llmOptions = LlmOptions()
                .withOpenAiPromptCaching(key = "wrapped-key", retention = OpenAiPromptCacheRetention.HOURS_24)
                .withOpenAiReasoningEffort("low")

            val opts = wrapped.convertOptions(llmOptions, "gpt-5") as OpenAiChatOptions
            assertEquals("wrapped-key", opts.promptCacheKey)
            assertEquals("24h", opts.extraBody[OpenAiResponsesOptions.PROMPT_CACHE_RETENTION])
            assertEquals("low", opts.reasoningEffort)
            assertEquals(Duration.ofSeconds(45), opts.timeout)
        }
    }

    @Nested
    inner class ResponsesChatModelMapping {

        private val client = mockk<OpenAIClient>()
        private val responseService = mockk<ResponseService>()

        private fun captureParams(
            chatOptions: OpenAiChatOptions,
            defaults: OpenAiChatOptions = OpenAiChatOptions.builder().model(OpenAiModels.GPT_5_PRO).build(),
        ): ResponseCreateParams {
            val slot = slot<ResponseCreateParams>()
            every { client.responses() } returns responseService
            every { responseService.create(capture(slot)) } returns okResponse()
            val model = OpenAiResponsesChatModel(client = client, defaultOptions = defaults)
            model.call(Prompt(listOf(org.springframework.ai.chat.messages.UserMessage("hi")), chatOptions))
            return slot.captured
        }

        @Test
        fun `forwards promptCacheKey and promptCacheRetention to ResponseCreateParams`() {
            val opts = Gpt5ChatOptionsConverter.convertOptions(
                LlmOptions().withOpenAiPromptCaching(
                    key = "resp-key",
                    retention = OpenAiPromptCacheRetention.HOURS_24,
                ),
                OpenAiModels.GPT_5_PRO,
            ) as OpenAiChatOptions

            val params = captureParams(opts)
            assertEquals("resp-key", params.promptCacheKey().orElse(null))
            assertEquals(ResponseCreateParams.PromptCacheRetention._24H, params.promptCacheRetention().orElse(null))
        }

        @Test
        fun `falls back to defaultOptions and omits blank values`() {
            val defaults = OpenAiChatOptions.builder()
                .model(OpenAiModels.GPT_5_PRO)
                .promptCacheKey("default-key")
                .extraBody(mapOf(OpenAiResponsesOptions.PROMPT_CACHE_RETENTION to "in_memory"))
                .build()
            val blankRequest = OpenAiChatOptions.builder()
                .promptCacheKey("   ")
                .extraBody(mapOf(OpenAiResponsesOptions.PROMPT_CACHE_RETENTION to ""))
                .build()

            val params = captureParams(blankRequest, defaults)
            assertEquals("default-key", params.promptCacheKey().orElse(null))
            assertEquals(ResponseCreateParams.PromptCacheRetention.IN_MEMORY, params.promptCacheRetention().orElse(null))
        }

        private fun okResponse(): Response = Response.builder()
            .id("resp_1")
            .createdAt(0.0)
            .model(OpenAiModels.GPT_5_PRO)
            .parallelToolCalls(false)
            .toolChoice(com.openai.models.responses.ToolChoiceOptions.AUTO)
            .tools(emptyList())
            .status(ResponseStatus.COMPLETED)
            .error(null)
            .incompleteDetails(null)
            .instructions(null)
            .metadata(null)
            .temperature(null)
            .topP(null)
            .output(
                listOf(
                    ResponseOutputItem.ofMessage(
                        ResponseOutputMessage.builder()
                            .id("msg_1")
                            .status(ResponseOutputMessage.Status.COMPLETED)
                            .content(
                                listOf(
                                    ResponseOutputMessage.Content.ofOutputText(
                                        ResponseOutputText.builder()
                                            .text("ok")
                                            .annotations(emptyList())
                                            .build()
                                    )
                                )
                            )
                            .build()
                    )
                )
            )
            .build()
    }

    @Nested
    inner class WireSerialization {

        private val mapper = jacksonObjectMapper()
        private val capturedBodies = CopyOnWriteArrayList<Pair<String, JsonNode>>()
        private lateinit var server: HttpServer

        @BeforeEach
        fun startServer() {
            server = HttpServer.create(InetSocketAddress(0), 0)
            server.createContext("/") { exchange ->
                val path = exchange.requestURI.path
                val body = mapper.readTree(exchange.requestBody.readBytes())
                capturedBodies.add(path to body)
                val reply = if (path.endsWith("/responses")) {
                    """{"id":"resp_1","object":"response","created_at":0,"model":"gpt-6-luna","status":"completed",
                        "output":[{"type":"message","id":"msg_1","role":"assistant","status":"completed",
                        "content":[{"type":"output_text","text":"ok","annotations":[]}]}],
                        "parallel_tool_calls":false,"tool_choice":"auto","tools":[],"error":null,"incomplete_details":null,
                        "instructions":null,"metadata":null,"temperature":null,"top_p":null}"""
                } else {
                    """{"id":"chatcmpl-1","object":"chat.completion","created":0,"model":"gpt-6-luna",
                        "choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}"""
                }.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, reply.size.toLong())
                exchange.responseBody.use { it.write(reply) }
            }
            server.start()
        }

        @AfterEach
        fun stopServer() = server.stop(0)

        private val factory by lazy {
            OpenAiCompatibleModelFactory(baseUrl = "http://localhost:${server.address.port}/v1", apiKey = "test-key")
        }

        private val pricing = PerTokenPricingModel(2.0, 8.0)

        @Test
        fun `Chat Completions and Responses API serialize prompt_cache_key and prompt_cache_retention when set`() {
            val llmOptions = LlmOptions().withOpenAiPromptCaching(
                key = "wire-cache-key",
                retention = OpenAiPromptCacheRetention.HOURS_24,
            )

            val chatLlm = factory.openAiCompatibleLlm(
                model = "gpt-6-luna",
                pricingModel = pricing,
                provider = OpenAiModels.PROVIDER,
                knowledgeCutoffDate = null,
            ) as SpringAiLlmService
            chatLlm.createMessageSender(llmOptions).call(listOf(UserMessage("hi")), emptyList())

            val responsesLlm = factory.openAiResponsesLlm(
                model = "gpt-6-luna",
                pricingModel = pricing,
                provider = OpenAiModels.PROVIDER,
            ) as SpringAiLlmService
            responsesLlm.createMessageSender(llmOptions).call(listOf(UserMessage("hi")), emptyList())

            assertEquals(2, capturedBodies.size)
            val (chatPath, chatJson) = capturedBodies[0]
            assertEquals("/v1/chat/completions", chatPath)
            assertEquals("wire-cache-key", chatJson["prompt_cache_key"]?.asString())
            assertEquals("24h", chatJson["prompt_cache_retention"]?.asString())

            val (respPath, respJson) = capturedBodies[1]
            assertEquals("/v1/responses", respPath)
            assertEquals("wire-cache-key", respJson["prompt_cache_key"]?.asString())
            assertEquals("24h", respJson["prompt_cache_retention"]?.asString())
        }

        @Test
        fun `default LlmOptions omits prompt_cache_key and prompt_cache_retention on wire`() {
            val responsesLlm = factory.openAiResponsesLlm(
                model = "gpt-6-luna",
                pricingModel = pricing,
                provider = OpenAiModels.PROVIDER,
            ) as SpringAiLlmService
            responsesLlm.createMessageSender(LlmOptions()).call(listOf(UserMessage("hi")), emptyList())

            val (_, respJson) = capturedBodies.single()
            assertFalse(respJson.has("prompt_cache_key"))
            assertFalse(respJson.has("prompt_cache_retention"))
        }
    }
}
