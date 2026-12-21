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
package com.embabel.agent.config.models.byok.placeholder
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.ai.chat.model.ChatResponse
import org.springframework.ai.chat.prompt.Prompt
import reactor.core.publisher.Flux

/**
 * A [ChatModel] that never completes anything. Every call fails with the exception
 * produced by [exceptionFactory] carrying [message], so a missing key surfaces as an
 * actionable error rather than an empty completion or an unrelated streaming error.
 * Streaming fails the same way as a blocking call, for the same reason.
 */
internal class SetupRequiredChatModel(
    private val message: String = "No LLM is configured.",
    private val exceptionFactory: (String) -> RuntimeException = { RuntimeException(it) },
) : ChatModel {

    override fun call(prompt: Prompt): ChatResponse =
        throw exceptionFactory(message)

    override fun stream(prompt: Prompt): Flux<ChatResponse> =
        throw exceptionFactory(message)

    override fun getOptions(): ChatOptions = ChatOptions.builder().build()

    override fun toString(): String = javaClass.simpleName
}
