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
package com.embabel.agent.config.models.openai.responses.request

import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import com.openai.core.JsonValue
import com.openai.models.Reasoning
import com.openai.models.ReasoningEffort
import com.openai.models.responses.EasyInputMessage
import com.openai.models.responses.FunctionTool
import com.openai.models.responses.ResponseCreateParams
import com.openai.models.responses.ResponseFormatTextJsonSchemaConfig
import com.openai.models.responses.ResponseFunctionToolCall
import com.openai.models.responses.ResponseInputContent
import com.openai.models.responses.ResponseInputFile
import com.openai.models.responses.ResponseInputImage
import com.openai.models.responses.ResponseInputItem
import com.openai.models.responses.ResponseInputText
import com.openai.models.responses.ResponseTextConfig
import com.openai.models.responses.Tool
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.messages.Message
import org.springframework.ai.chat.messages.MessageType
import org.springframework.ai.chat.messages.ToolResponseMessage
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.content.Media
import org.springframework.ai.content.MediaContent
import org.springframework.ai.model.tool.ToolCallingChatOptions
import org.springframework.ai.openai.OpenAiChatModel
import org.springframework.ai.openai.OpenAiChatOptions
import java.net.URL
import java.util.Base64

/**
 * Maps a Spring AI [Prompt] to OpenAI Responses API create parameters.
 * Extracted from the chat model so request mapping is a single cohesive concern.
 */
internal object OpenAiResponsesRequestMapper {

    fun createParams(prompt: Prompt, defaultOptions: OpenAiChatOptions, objectMapper: ObjectMapper): ResponseCreateParams {
        val options = prompt.options
        val builder = ResponseCreateParams.builder()
            .model(modelOf(options, defaultOptions))
            .inputOfResponse(
                // System messages lead input as developer messages: Responses appends top-level instructions after input.
                buildList<ResponseInputItem> {
                    instructionsOf(prompt)?.let { add(toEasyInputMessage(EasyInputMessage.Role.DEVELOPER, it)) }
                    prompt.instructions.forEach { message ->
                        if (message.messageType != MessageType.SYSTEM) addAll(toInputItems(message))
                    }
                }
            )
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
        toolsOf(options, objectMapper).takeIf { it.isNotEmpty() }?.let(builder::tools)
        textConfigOf(options, objectMapper)?.let(builder::text)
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

    private fun toolsOf(options: ChatOptions?, objectMapper: ObjectMapper): List<Tool> =
        (options as? ToolCallingChatOptions)?.toolCallbacks.orEmpty().map { callback ->
            val definition = callback.toolDefinition
            Tool.ofFunction(
                FunctionTool.builder()
                    .name(definition.name())
                    .description(definition.description())
                    .parameters(toParameters(definition.inputSchema(), definition.name(), objectMapper))
                    .strict(false)
                    .build()
            )
        }

    /**
     * Native structured output reaches us as a Chat Completions `response_format`, set by
     * `OpenAiNativeStructuredOutputConfigurer`. The Responses API carries the same schema under
     * `text.format`, and — unlike Chat Completions — requires it to be named, so a name is derived
     * from the schema's own title where it has one.
     */
    private fun textConfigOf(options: ChatOptions?, objectMapper: ObjectMapper): ResponseTextConfig? {
        val responseFormat = (options as? OpenAiChatOptions)?.responseFormat ?: return null
        if (responseFormat.type != OpenAiChatModel.ResponseFormat.Type.JSON_SCHEMA) {
            return null
        }
        val schema = responseFormat.jsonSchema?.let { readSchema(it, "response format schema", objectMapper) }
            ?: return null
        return ResponseTextConfig.builder()
            .format(
                ResponseFormatTextJsonSchemaConfig.builder()
                    .name(schemaNameOf(schema))
                    .schema(toSchema(schema))
                    // Strict mode rejects schemas Embabel routinely produces (open objects,
                    // optional fields), and the catalog already declares strict: false.
                    .strict(false)
                    .build()
            )
            .build()
    }

    /**
     * Fails loudly: a dropped response format leaves the model answering in free text, and dropped
     * tool parameters tell it the tool takes none — both fail later, pointing at the wrong thing.
     */
    private fun readSchema(json: String, what: String, objectMapper: ObjectMapper): Map<String, Any?> =
        try {
            objectMapper.readValue(json, SCHEMA_TYPE_REFERENCE)
        } catch (e: Exception) {
            throw IllegalArgumentException("Cannot read $what as JSON: ${e.message}", e)
        }

    /**
     * The Responses API requires the schema to be named, accepts only `[a-zA-Z0-9_-]` in that name
     * and at most [MAX_SCHEMA_NAME_LENGTH] characters, so every other character is folded to an
     * underscore, one for one, and a longer name is cut:
     *
     * - `Answer` stays `Answer`
     * - `com.example.Answer` becomes `com_example_Answer`
     * - `List<Answer>` becomes `List_Answer_`
     *
     * The name comes from the schema's own `title` because that is all this adapter is given:
     * `OpenAiNativeStructuredOutputConfigurer` writes the schema into `responseFormat`, but
     * `StructuredOutputRequest.name` does not survive into [OpenAiChatOptions].
     *
     * An absent or empty title falls back to [DEFAULT_SCHEMA_NAME]. The name is a label OpenAI
     * echoes back, not something the model reasons over, so it is never worth failing a call for.
     */
    private fun schemaNameOf(schema: Map<String, Any?>): String {
        val title = schema["title"] as? String ?: return DEFAULT_SCHEMA_NAME
        val length = minOf(title.length, MAX_SCHEMA_NAME_LENGTH)
        if (length == 0) return DEFAULT_SCHEMA_NAME
        var sanitized: StringBuilder? = null
        for (i in 0 until length) {
            val c = title[i]
            val valid = (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '_' || c == '-'
            if (!valid) {
                if (sanitized == null) {
                    sanitized = StringBuilder(length).append(title, 0, i)
                }
                sanitized.append('_')
            } else if (sanitized != null) {
                sanitized.append(c)
            }
        }
        val name = sanitized?.toString() ?: if (title.length == length) title else title.substring(0, length)
        return name.takeIf { it.isNotBlank() } ?: DEFAULT_SCHEMA_NAME
    }

    private fun toSchema(schema: Map<String, Any?>): ResponseFormatTextJsonSchemaConfig.Schema {
        val builder = ResponseFormatTextJsonSchemaConfig.Schema.builder()
        schema.forEach { (key, value) -> builder.putAdditionalProperty(key, JsonValue.from(value)) }
        return builder.build()
    }

    private fun toParameters(inputSchema: String, toolName: String, objectMapper: ObjectMapper): FunctionTool.Parameters {
        val builder = FunctionTool.Parameters.builder()
        readSchema(inputSchema, "input schema of tool '$toolName'", objectMapper)
            .forEach { (key, value) -> builder.putAdditionalProperty(key, JsonValue.from(value)) }
        return builder.build()
    }

    /** Reused across calls so each schema read does not allocate an anonymous type reference. */
    private val SCHEMA_TYPE_REFERENCE = object : TypeReference<Map<String, Any?>>() {}

    /** Used when the schema carries no usable title. */
    private const val DEFAULT_SCHEMA_NAME = "response"

    /** The longest schema name the Responses API accepts. */
    private const val MAX_SCHEMA_NAME_LENGTH = 64
}
