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
package com.embabel.agent.config.models.openai.responses.request.schema

import com.openai.core.JsonValue
import com.openai.models.responses.FunctionTool
import com.openai.models.responses.ResponseFormatTextJsonSchemaConfig
import com.openai.models.responses.ResponseTextConfig
import com.openai.models.responses.Tool
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.ai.model.tool.ToolCallingChatOptions
import org.springframework.ai.openai.OpenAiChatModel
import org.springframework.ai.openai.OpenAiChatOptions
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper

/**
 * Maps Spring AI tool callbacks and structured-output schemas to Responses API tools/text config.
 */
internal object OpenAiResponsesSchemaMapper {

    fun toolsOf(options: ChatOptions?, objectMapper: ObjectMapper): List<Tool> =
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
    fun textConfigOf(options: ChatOptions?, objectMapper: ObjectMapper): ResponseTextConfig? {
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
