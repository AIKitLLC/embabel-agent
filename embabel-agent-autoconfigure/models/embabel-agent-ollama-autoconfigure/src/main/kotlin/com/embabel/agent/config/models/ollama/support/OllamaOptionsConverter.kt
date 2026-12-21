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
package com.embabel.agent.config.models.ollama.support

import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.ai.model.OptionsConverter
import com.embabel.common.ai.model.Thinking
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.ai.ollama.api.OllamaChatOptions
import org.springframework.ai.ollama.api.ThinkOption

/**
 * @param servedModelName the name the Ollama server knows the model by, when it differs from the
 * service's own name - a node-scoped service is named `<node>-<model>`, and sending that to the node
 * asks for a model it does not have. Null sends the service name, which is right for the default
 * instance.
 */
class OllamaOptionsConverter(
    private val thinkLevelsSupported: Boolean = false,
    private val servedModelName: String? = null,
) : OptionsConverter {

    private companion object {
        const val OLLAMA_THINK_LEVEL_LOW_THRESHOLD = 2000
        const val OLLAMA_THINK_LEVEL_MEDIUM_THRESHOLD = 4000
    }

    override fun convertOptions(options: LlmOptions, model: String): ChatOptions {
        val builder = OllamaChatOptions.builder()
            .model(servedModelName ?: model)
            .temperature(options.temperature)
            .topP(options.topP)
            .presencePenalty(options.presencePenalty)
            .frequencyPenalty(options.frequencyPenalty)
            .topK(options.topK)
            // Ollama's num_predict is the maximum number of tokens to generate
            // (https://docs.ollama.com/modelfile#valid-parameters-and-values), i.e. max_tokens.
            .numPredict(options.maxTokens)
        toThinkOption(options.thinking)?.let { builder.thinkOption(it) }
        return builder.build()
    }

    /**
     * Maps embabel's [Thinking] config to the Ollama API's `think` parameter.
     *
     * **Three distinct states — all matter:**
     *  - `think=true`  — native thinking: model reasons internally; Ollama routes the reasoning to
     *                    a separate `message.thinking` field, NOT to `message.content`. Triggered
     *                    when [Thinking.tokenBudget] is non-null.
     *  - `think=false` — thinking suppressed: Ollama injects an empty `<think></think>` block that
     *                    signals the model to skip all reasoning. Prompt instructions asking for
     *                    `<think>` tags are overridden and ignored by the model.
     *  - *(absent)*    — model default: Ollama omits the parameter entirely. Models like
     *                    deepseek-r1 then output `<think>...</think>` naturally in `message.content`,
     *                    which [extractAllThinkingBlocks] can extract. This is the correct mode for
     *                    prompt-driven thinking ([Thinking.withExtraction]).
     *
     * This method returns `null` when no budget is set, intentionally omitting the `think`
     * parameter from the request so prompt-driven models behave correctly.
     *
     * **Two-gate model for end-to-end thinking:**
     *  1. embabel gate — [Thinking.enabled]=true, enforced by [PromptRunner.thinking] which rejects
     *                    [Thinking.NONE]. Also consumed by Anthropic/Google GenAI converters.
     *  2. Ollama gate  — THIS method. Both gates must be open for thinking to occur.
     *
     * [Thinking.extractThinking] is orthogonal to both gates — it controls embabel's post-processing
     * that strips `<think>` tags and populates [ThinkingResponse.thinkingBlocks].
     */
    private fun toThinkOption(thinkingConfig: Thinking?): ThinkOption? {
        // No thinking config at all → suppress qwen3/deepseek default thinking behavior
        if (thinkingConfig == null) return ThinkOption.ThinkBoolean.DISABLED
        // withExtraction() has no budget → omit think so model outputs <think> naturally in content
        val budget = thinkingConfig.tokenBudget ?: return null

        // level-capable models (e.g. gpt-oss) map budget to Ollama's three effort strings.
        // Ollama defines exactly three levels (LOW/MEDIUM/HIGH); HIGH is the ceiling.
        //   budget < 2000  → LOW    (light reasoning)
        //   budget < 4000  → MEDIUM (moderate reasoning)
        //   budget >= 4000 → HIGH   (maximum reasoning; no higher level exists)
        if (thinkLevelsSupported) return when {
            budget < OLLAMA_THINK_LEVEL_LOW_THRESHOLD -> ThinkOption.ThinkLevel.LOW
            budget < OLLAMA_THINK_LEVEL_MEDIUM_THRESHOLD -> ThinkOption.ThinkLevel.MEDIUM
            else -> ThinkOption.ThinkLevel.HIGH
        }

        // boolean-only models (e.g. qwen3): budget presence drives think=true (native thinking).
        // extractThinking is an embabel-side concern, not an Ollama API concern.
        return ThinkOption.ThinkBoolean.ENABLED
    }
}
