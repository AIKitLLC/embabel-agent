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
package com.embabel.agent.config.models.googlegenai.support

import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.ai.model.OptionsConverter
import com.embabel.common.ai.model.ReasoningEffort
import com.embabel.common.ai.model.Thinking
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.ai.google.genai.GoogleGenAiChatOptions
import org.springframework.ai.google.genai.common.GoogleGenAiThinkingLevel
import java.util.concurrent.ConcurrentHashMap

/**
 * Converts [LlmOptions] to [GoogleGenAiChatOptions].
 */
object GoogleGenAiOptionsConverter : OptionsConverter {

    private val logger = LoggerFactory.getLogger(GoogleGenAiOptionsConverter::class.java)

    /**
     * Default max output tokens for Google GenAI models.
     */
    const val DEFAULT_MAX_OUTPUT_TOKENS = 8192

    /** Keyed by model ID only, so bounded by the number of models. */
    internal val warnedThinkingNotDisabled = ConcurrentHashMap.newKeySet<String>()

    override fun convertOptions(options: LlmOptions, model: String): ChatOptions =
        convert(options, model, null)

    /**
     * This converter for a model whose catalog entry declares whether thinking can be turned off
     * (`thinking.can_be_disabled` in `google-genai-models.yml`). Only where it is `true` does
     * [Thinking.NONE] send `thinkingBudget = 0`.
     */
    fun declaring(thinkingCanBeDisabled: Boolean): OptionsConverter = object : OptionsConverter {
        override fun convertOptions(options: LlmOptions, model: String): ChatOptions =
            convert(options, model, thinkingCanBeDisabled)
    }

    private fun convert(options: LlmOptions, model: String, thinkingCanBeDisabled: Boolean?): ChatOptions =
        GoogleGenAiChatOptions.builder()
            .model(model)
            .temperature(options.temperature)
            .topP(options.topP)
            .topK(options.topK)
            .presencePenalty(options.presencePenalty)
            .frequencyPenalty(options.frequencyPenalty)
            .maxOutputTokens(options.maxTokens ?: DEFAULT_MAX_OUTPUT_TOKENS)
            .applyThinking(options.thinking, options.reasoningEffort, model, thinkingCanBeDisabled)
            .build()

    /**
     * [ReasoningEffort] goes out as `thinkingLevel`, and takes precedence over a [Thinking.tokenBudget]: Gemini
     * rejects a request that carries both. Where the model can turn thinking off, [LlmOptions.withoutThinking] takes
     * precedence over the effort: only `thinkingBudget = 0` is sent. Elsewhere the level is still sent.
     * An effort with no Gemini level fails either way.
     */
    private fun GoogleGenAiChatOptions.Builder.applyThinking(
        thinking: Thinking?,
        effort: ReasoningEffort?,
        model: String,
        thinkingCanBeDisabled: Boolean?,
    ): GoogleGenAiChatOptions.Builder =
        apply {
            thinking?.let { includeThoughts(it.extractThinking) }
            val level = effort?.let { thinkingLevelOf(it, model) }
            when {
                thinking?.disabled == true && thinkingCanBeDisabled == true -> thinkingBudget(0)
                else -> {
                    if (thinking?.disabled == true) {
                        warnThinkingNotDisabled(model, level)
                    }
                    if (level != null) {
                        thinkingLevel(level)
                    } else if (thinking?.enabled == true) {
                        thinking.tokenBudget?.let { thinkingBudget(it) }
                    }
                }
            }
        }

    private fun warnThinkingNotDisabled(model: String, level: GoogleGenAiThinkingLevel?) {
        if (warnedThinkingNotDisabled.add("$model:$level")) {
            logger.warn(
                "Thinking opt-out ignored for model '{}': thinking.can_be_disabled is not true " +
                    "in its catalog entry, so no thinkingBudget is sent{}",
                model,
                level?.let { "; thinkingLevel $it is sent instead" } ?: "",
            )
        }
    }

    /**
     * Low to high as the same level. [ReasoningEffort.NONE] fails: Gemini has no level that means off, and whether
     * thinking can be turned off depends on the model and the endpoint (Gemini API or Vertex AI).
     * Above high fails: Spring AI's [GoogleGenAiThinkingLevel] stops at high.
     */
    private fun thinkingLevelOf(effort: ReasoningEffort, model: String): GoogleGenAiThinkingLevel =
        when (effort) {
            ReasoningEffort.LOW -> GoogleGenAiThinkingLevel.LOW
            ReasoningEffort.MEDIUM -> GoogleGenAiThinkingLevel.MEDIUM
            ReasoningEffort.HIGH -> GoogleGenAiThinkingLevel.HIGH
            ReasoningEffort.NONE -> throw UnsupportedOperationException(
                "Reasoning effort NONE is unsupported on model '$model': Gemini has no thinking level that turns thinking off",
            )
            ReasoningEffort.XHIGH, ReasoningEffort.MAX -> throw UnsupportedOperationException(
                "Reasoning effort ${effort.name} is unsupported on model '$model': Spring AI sends Gemini thinking levels up to high",
            )
        }
}
