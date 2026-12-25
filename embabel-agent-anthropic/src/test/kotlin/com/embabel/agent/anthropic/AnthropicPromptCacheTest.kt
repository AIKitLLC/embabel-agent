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

import com.embabel.agent.api.models.AnthropicModels
import com.embabel.agent.api.tool.Tool
import com.embabel.agent.spi.support.springai.SpringAiLlmService
import com.embabel.chat.AssistantMessageWithToolCalls
import com.embabel.chat.MessageRole
import com.embabel.chat.SystemMessage
import com.embabel.chat.ToolCall
import com.embabel.chat.ToolResultMessage
import com.embabel.chat.UserMessage
import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.ai.model.PromptCacheRetention
import com.embabel.common.ai.model.withPromptCacheRetention
import com.embabel.common.ai.model.withPromptCaching
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.ai.anthropic.AnthropicCacheStrategy
import org.springframework.ai.anthropic.AnthropicCacheTtl
import org.springframework.ai.anthropic.AnthropicChatOptions
import org.springframework.ai.chat.messages.MessageType
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Tests Anthropic auto-breakpoint caching options, Spring AI mapping, and wire `cache_control` blocks. */
class AnthropicPromptCacheTest {

    @Nested
    inner class ConfigAndConverterTests {

        @Test
        fun `auto preset enables system, tools, history, tool results, and multi-block system caching`() {
            val options = LlmOptions().withAnthropicAutoCaching(AnthropicCacheTtl.ONE_HOUR)
            val converted = AnthropicOptionsConverter.convertOptions(
                options,
                AnthropicModels.CLAUDE_SONNET_4_5,
            ) as AnthropicChatOptions

            val cache = converted.cacheOptions!!
            assertEquals(AnthropicCacheStrategy.CONVERSATION_HISTORY, cache.strategy)
            assertTrue(cache.isCacheToolResults)
            assertTrue(cache.isMultiBlockSystemCaching)
            MessageType.entries.forEach { messageType ->
                assertEquals(AnthropicCacheTtl.ONE_HOUR, cache.messageTypeTtl[messageType])
            }
        }

        @Test
        fun `cacheToolResults alone promotes strategy so Spring AI enables caching`() {
            val config = AnthropicCachingConfig()
                .cacheToolResults(true)
                .toolResultMinContentLength(256)
                .toolResultTtl(AnthropicCacheTtl.ONE_HOUR)

            val converted = AnthropicOptionsConverter.convertOptions(
                LlmOptions().withAnthropicCaching(config),
                AnthropicModels.CLAUDE_SONNET_4_5,
            ) as AnthropicChatOptions

            val cache = converted.cacheOptions!!
            assertEquals(AnthropicCacheStrategy.CONVERSATION_HISTORY, cache.strategy)
            assertTrue(cache.isCacheToolResults)
            assertEquals(256, cache.messageTypeMinContentLengths[MessageType.TOOL])
            assertEquals(AnthropicCacheTtl.ONE_HOUR, cache.messageTypeTtl[MessageType.TOOL])
        }

        @Test
        fun `per-message-type TTL overrides defaultTtl`() {
            val config = AnthropicCachingConfig(systemPrompt = true, conversationHistory = true)
                .defaultTtl(AnthropicCacheTtl.ONE_HOUR)
                .messageTypeTtl(MessageRole.USER, AnthropicCacheTtl.FIVE_MINUTES)

            val converted = AnthropicOptionsConverter.convertOptions(
                LlmOptions().withAnthropicCaching(config),
                AnthropicModels.CLAUDE_SONNET_4_5,
            ) as AnthropicChatOptions

            val cache = converted.cacheOptions!!
            assertEquals(AnthropicCacheTtl.ONE_HOUR, cache.messageTypeTtl[MessageType.SYSTEM])
            assertEquals(AnthropicCacheTtl.FIVE_MINUTES, cache.messageTypeTtl[MessageType.USER])
            assertEquals(AnthropicCacheTtl.ONE_HOUR, cache.messageTypeTtl[MessageType.TOOL])
        }

        @Test
        fun `portable prompt caching maps to Anthropic auto-caching and respects opt-out and precedence`() {
            val portable = LlmOptions()
                .withPromptCaching(true)
                .withPromptCacheRetention(PromptCacheRetention.EXTENDED)
            val converted = AnthropicOptionsConverter.convertOptions(
                portable,
                AnthropicModels.CLAUDE_SONNET_4_5,
            ) as AnthropicChatOptions
            assertEquals(AnthropicCacheStrategy.CONVERSATION_HISTORY, converted.cacheOptions?.strategy)
            assertTrue(converted.cacheOptions?.isCacheToolResults == true)
            assertEquals(AnthropicCacheTtl.ONE_HOUR, converted.cacheOptions?.messageTypeTtl?.get(MessageType.SYSTEM))

            val optedOut = portable.withPromptCaching(false)
            val convertedOptOut = AnthropicOptionsConverter.convertOptions(
                optedOut,
                AnthropicModels.CLAUDE_SONNET_4_5,
            ) as AnthropicChatOptions
            assertEquals(AnthropicCacheStrategy.NONE, convertedOptOut.cacheOptions?.strategy)

            val explicitOverrides = portable.withAnthropicCaching(systemPrompt = true)
            val convertedOverride = AnthropicOptionsConverter.convertOptions(
                explicitOverrides,
                AnthropicModels.CLAUDE_SONNET_4_5,
            ) as AnthropicChatOptions
            assertEquals(AnthropicCacheStrategy.SYSTEM_ONLY, convertedOverride.cacheOptions?.strategy)
            assertFalse(convertedOverride.cacheOptions?.isCacheToolResults == true)
        }
    }

    @Nested
    inner class BinaryCompatibilityTests {

        private val legacyParams = arrayOf(
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            MutableMap::class.java,
            MutableMap::class.java,
        )
        private val defaultsMarker = arrayOf(
            Integer.TYPE,
            Class.forName("kotlin.jvm.internal.DefaultConstructorMarker"),
        )

        @Test
        fun `legacy five-arg constructor and synthetic default constructor exist and apply defaults`() {
            val fiveArg = assertDoesNotThrow<java.lang.reflect.Constructor<AnthropicCachingConfig>> {
                AnthropicCachingConfig::class.java.getConstructor(*legacyParams)
            }
            val direct = fiveArg.newInstance(true, false, true, mutableMapOf<MessageRole, Int>(), mutableMapOf<MessageRole, AnthropicCacheTtl>())
            assertEquals(AnthropicCachingConfig(systemPrompt = true, conversationHistory = true), direct)

            val withDefaults = AnthropicCachingConfig::class.java.getConstructor(*legacyParams, *defaultsMarker)
            val onlySystemSetMask = ((1 shl legacyParams.size) - 1) and (1 shl 0).inv()
            val defaulted = withDefaults.newInstance(true, false, false, null, null, onlySystemSetMask, null)
            assertEquals(AnthropicCachingConfig(systemPrompt = true), defaulted)
        }

        @Test
        @Suppress("DEPRECATION")
        fun `legacy five-arg copy and copy default preserve extended caching fields`() {
            assertDoesNotThrow { AnthropicCachingConfig::class.java.getMethod("copy", *legacyParams) }
            val copyDefault = AnthropicCachingConfig::class.java.getMethod(
                "copy\$default",
                AnthropicCachingConfig::class.java,
                *legacyParams,
                Integer.TYPE,
                Any::class.java,
            )

            val original = AnthropicCachingConfig.auto(AnthropicCacheTtl.ONE_HOUR)
            val onlyToolsChangedMask = ((1 shl legacyParams.size) - 1) and (1 shl 1).inv()
            val viaDefault = copyDefault.invoke(null, original, false, false, false, null, null, onlyToolsChangedMask, null) as AnthropicCachingConfig
            assertEquals(original.copy(tools = false), viaDefault)
            assertTrue(viaDefault.cacheToolResults)
            assertTrue(viaDefault.multiBlockSystemCaching)
            assertEquals(AnthropicCacheTtl.ONE_HOUR, viaDefault.defaultTtl)

            val positional = original.copy(true, false, true, mutableMapOf(), mutableMapOf())
            assertEquals(original.copy(tools = false), positional)
        }
    }

    @Nested
    inner class WireSerialization {

        private val mapper = jacksonObjectMapper()
        private val capturedBodies = CopyOnWriteArrayList<JsonNode>()
        private lateinit var server: HttpServer

        @BeforeEach
        fun startServer() {
            server = HttpServer.create(InetSocketAddress(0), 0)
            server.createContext("/v1/messages") { exchange ->
                capturedBodies.add(mapper.readTree(exchange.requestBody.readBytes()))
                val reply = """{"id":"msg_1","type":"message","role":"assistant","content":[{"type":"text","text":"ok"}],
                    "model":"${AnthropicModels.CLAUDE_SONNET_4_5}","stop_reason":"end_turn","stop_sequence":null,
                    "usage":{"input_tokens":1,"output_tokens":1}}""".toByteArray()
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, reply.size.toLong())
                exchange.responseBody.use { it.write(reply) }
            }
            server.start()
        }

        @AfterEach
        fun stopServer() = server.stop(0)

        @Test
        fun `auto caching emits cache_control breakpoints on system, tools, and tool results`() {
            val llm = AnthropicModelFactory(
                apiKey = "test-key",
                baseUrl = "http://localhost:${server.address.port}",
            ).build(AnthropicModels.CLAUDE_SONNET_4_5) as SpringAiLlmService

            val tool = Tool.of("lookup_issue", "Lookup a GitHub issue") { Tool.Result.text("found") }
            val messages = listOf(
                SystemMessage("You are a thorough code reviewer."),
                UserMessage("Inspect issue 42"),
                AssistantMessageWithToolCalls(" ", listOf(ToolCall("call_1", "lookup_issue", "{}"))),
                ToolResultMessage("call_1", "lookup_issue", "Issue 42 details: stack trace..."),
            )

            llm.createMessageSender(LlmOptions().withAnthropicAutoCaching(AnthropicCacheTtl.ONE_HOUR))
                .call(messages, listOf(tool))

            val body = capturedBodies.single()
            val systemCache = body["system"][0]["cache_control"]
            assertEquals("ephemeral", systemCache["type"].asString())
            assertEquals("1h", systemCache["ttl"].asString())

            val toolCache = body["tools"][0]["cache_control"]
            assertEquals("ephemeral", toolCache["type"].asString())
            assertEquals("1h", toolCache["ttl"].asString())

            val lastUserContent = body["messages"].last()["content"][0]
            assertEquals("tool_result", lastUserContent["type"].asString())
            assertEquals("ephemeral", lastUserContent["cache_control"]["type"].asString())
            assertEquals("1h", lastUserContent["cache_control"]["ttl"].asString())
        }

        @Test
        fun `default LlmOptions emits no cache_control blocks on wire`() {
            val llm = AnthropicModelFactory(
                apiKey = "test-key",
                baseUrl = "http://localhost:${server.address.port}",
            ).build(AnthropicModels.CLAUDE_SONNET_4_5) as SpringAiLlmService

            llm.createMessageSender(LlmOptions())
                .call(listOf(SystemMessage("System"), UserMessage("Hello")), emptyList())

            val body = capturedBodies.single()
            assertFalse(body["system"].isArray)
            assertFalse(body["messages"][0]["content"].toString().contains("cache_control"))
        }
    }
}
