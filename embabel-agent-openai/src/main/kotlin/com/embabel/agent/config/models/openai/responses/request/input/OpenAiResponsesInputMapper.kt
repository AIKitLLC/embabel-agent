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
package com.embabel.agent.config.models.openai.responses.request.input

import com.openai.models.responses.EasyInputMessage
import com.openai.models.responses.ResponseFunctionToolCall
import com.openai.models.responses.ResponseInputContent
import com.openai.models.responses.ResponseInputFile
import com.openai.models.responses.ResponseInputImage
import com.openai.models.responses.ResponseInputItem
import com.openai.models.responses.ResponseInputText
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.messages.Message
import org.springframework.ai.chat.messages.MessageType
import org.springframework.ai.chat.messages.ToolResponseMessage
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.content.Media
import org.springframework.ai.content.MediaContent
import java.net.URL
import java.util.Base64

/**
 * Maps Spring AI prompt messages and media to OpenAI Responses API input items.
 */
internal object OpenAiResponsesInputMapper {

    fun inputItemsOf(prompt: Prompt): List<ResponseInputItem> = buildList {
        // System messages lead input as developer messages: Responses appends top-level instructions after input.
        instructionsOf(prompt)?.let { add(toEasyInputMessage(EasyInputMessage.Role.DEVELOPER, it)) }
        prompt.instructions.forEach { message ->
            if (message.messageType != MessageType.SYSTEM) addAll(toInputItems(message))
        }
    }

    /**
     * System prompts become one `developer` message at the head of `input`, not top-level
     * `instructions`: from GPT-6.2 the API appends `instructions` after `input` and never caches
     * them, so the system prompt would follow the conversation and be billed uncached on every call.
     */
    private fun instructionsOf(prompt: Prompt): String? {
        var joined: StringBuilder? = null
        var first = true
        prompt.instructions.forEach { message ->
            if (message.messageType == MessageType.SYSTEM) {
                val text = message.text
                if (text != null) {
                    val builder = joined ?: StringBuilder(text.length).also { joined = it }
                    if (!first) builder.append('\n')
                    builder.append(text)
                    first = false
                }
            }
        }
        return joined?.toString()?.takeIf { it.isNotBlank() }
    }

    private fun toInputItems(message: Message): List<ResponseInputItem> = when (message) {
        is ToolResponseMessage -> message.responses.map(::toFunctionCallOutput)
        is AssistantMessage -> buildList {
            message.text?.takeIf { it.isNotBlank() }?.let {
                add(toEasyInputMessage(EasyInputMessage.Role.ASSISTANT, it))
            }
            message.toolCalls.orEmpty().forEach { add(toFunctionCall(it)) }
        }

        else -> listOf(toUserInputMessage(message))
    }

    /**
     * Text alone stays a plain string; a message with media becomes a content list of
     * `input_text` followed by one part per media item, in order.
     */
    private fun toUserInputMessage(message: Message): ResponseInputItem {
        val media = (message as? MediaContent)?.media.orEmpty()
        if (media.isEmpty()) return toEasyInputMessage(EasyInputMessage.Role.USER, message.text.orEmpty())
        val parts = buildList {
            message.text?.takeIf { it.isNotBlank() }?.let {
                add(ResponseInputContent.ofInputText(ResponseInputText.builder().text(it).build()))
            }
            media.forEach { add(toInputContent(it)) }
        }
        return ResponseInputItem.ofEasyInputMessage(
            EasyInputMessage.builder()
                .role(EasyInputMessage.Role.USER)
                .content(EasyInputMessage.Content.ofResponseInputMessageContentList(parts))
                .build()
        )
    }

    /**
     * Image media maps to Responses `input_image` via [ResponseInputContent.ofInputImage]; all
     * other media maps to `input_file` via [ResponseInputContent.ofInputFile]. OpenAI decides which
     * file types it reads: a type it cannot read fails with
     * its own reason rather than being dropped, so no answer comes back about an unseen attachment.
     *
     * Media data is encoded as Spring AI's OpenAI chat model encodes it: bytes as a `data:` URL, a
     * string or [URL] as given. A file's `data:` URL is file data with the media's name; any
     * other URL is fetched by OpenAI.
     */
    private fun toInputContent(media: Media): ResponseInputContent {
        val ref = when (val data = media.data) {
            is ByteArray -> "data:${media.mimeType};base64,${Base64.getEncoder().encodeToString(data)}"
            is String -> data
            is URL -> data.toString()
            else -> throw UnsupportedOperationException(
                "Unsupported media data for the Responses API: ${data.javaClass.simpleName}"
            )
        }
        if (media.mimeType.type == "image") {
            return ResponseInputContent.ofInputImage(
                ResponseInputImage.builder().imageUrl(ref).detail(ResponseInputImage.Detail.AUTO).build()
            )
        }
        val file = ResponseInputFile.builder()
        if (ref.startsWith("data:")) file.fileData(ref).filename(media.name) else file.fileUrl(ref)
        return ResponseInputContent.ofInputFile(file.build())
    }

    private fun toEasyInputMessage(role: EasyInputMessage.Role, content: String): ResponseInputItem =
        ResponseInputItem.ofEasyInputMessage(
            EasyInputMessage.builder().role(role).content(content).build()
        )

    /**
     * Embabel replays the assistant's tool calls and their results on the next turn; the Responses
     * API pairs the two by `call_id`, so the id has to survive both directions unchanged.
     */
    private fun toFunctionCall(toolCall: AssistantMessage.ToolCall): ResponseInputItem =
        ResponseInputItem.ofFunctionCall(
            ResponseFunctionToolCall.builder()
                .callId(toolCall.id)
                .name(toolCall.name)
                .arguments(toolCall.arguments)
                .build()
        )

    private fun toFunctionCallOutput(response: ToolResponseMessage.ToolResponse): ResponseInputItem =
        ResponseInputItem.ofFunctionCallOutput(
            ResponseInputItem.FunctionCallOutput.builder()
                .callId(response.id())
                .output(response.responseData().orEmpty())
                .build()
        )
}
