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
import com.embabel.agent.spi.LlmService
import com.embabel.agent.spi.PlaceholderLlmService
import com.embabel.agent.spi.loop.LlmMessageSender
import com.embabel.agent.spi.loop.streaming.LlmMessageStreamer
import com.embabel.agent.spi.support.springai.SpringAiLlmService
import com.embabel.common.ai.model.AiModel
import com.embabel.common.ai.model.LlmMetadata
import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.ai.prompt.PromptContributor
import org.springframework.ai.chat.model.ChatModel
import java.time.LocalDate
import com.embabel.agent.config.models.byok.placeholder.SetupRequiredChatModel

/**
 * The placeholder as an [LlmService], carrying the [PlaceholderLlmService] marker.
 * A thin wrapper around a [SpringAiLlmService] rather than that class itself, because
 * it is a data class and cannot be extended to carry a marker interface. The self-typed
 * methods return a wrapper rather than the delegate, so the marker is never dropped.
 * The exception factory and role-message function are supplied by the parent package,
 * keeping this subpackage free of any dependency back on it.
 */
internal class SetupRequiredLlmService private constructor(
    private val delegate: SpringAiLlmService,
    private val exceptionFactory: (String) -> RuntimeException,
    private val messageForRole: (String, String?) -> String,
) : LlmService<SetupRequiredLlmService>, AiModel<ChatModel>, PlaceholderLlmService,
    LlmMetadata by delegate {

    constructor(
        name: String,
        provider: String,
        message: String,
        exceptionFactory: (String) -> RuntimeException,
        messageForRole: (String, String?) -> String,
    ) : this(
        SpringAiLlmService(
            name = name,
            provider = provider,
            chatModel = SetupRequiredChatModel(message, exceptionFactory),
        ),
        exceptionFactory,
        messageForRole,
    )

    override fun forUnsatisfiedRole(role: String, model: String?): LlmService<*> =
        SetupRequiredLlmService(
            name = delegate.name,
            provider = delegate.provider,
            message = messageForRole(role, model),
            exceptionFactory = exceptionFactory,
            messageForRole = messageForRole,
        )

    override val model: ChatModel get() = delegate.model

    override val promptContributors: List<PromptContributor> get() = delegate.promptContributors

    override fun createMessageSender(options: LlmOptions): LlmMessageSender =
        delegate.createMessageSender(options)

    override fun createMessageStreamer(options: LlmOptions): LlmMessageStreamer =
        delegate.createMessageStreamer(options)

    override fun supportsStreaming(): Boolean = delegate.supportsStreaming()

    override fun supportsThinking(): Boolean = delegate.supportsThinking()

    override fun withKnowledgeCutoffDate(date: LocalDate): SetupRequiredLlmService =
        SetupRequiredLlmService(delegate.withKnowledgeCutoffDate(date), exceptionFactory, messageForRole)

    override fun withPromptContributor(promptContributor: PromptContributor): SetupRequiredLlmService =
        SetupRequiredLlmService(delegate.withPromptContributor(promptContributor), exceptionFactory, messageForRole)

    override fun toString(): String = "SetupRequiredLlmService(name=${delegate.name})"
}
