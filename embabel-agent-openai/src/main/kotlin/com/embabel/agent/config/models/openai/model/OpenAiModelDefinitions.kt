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
package com.embabel.agent.config.models.openai.model

import com.embabel.common.ai.autoconfig.LlmAutoConfigMetadata
import com.embabel.common.ai.autoconfig.LlmAutoConfigProvider
import com.embabel.common.ai.autoconfig.NativeSupport
import com.embabel.common.ai.model.PerTokenPricingModel
import com.fasterxml.jackson.annotation.JsonAlias
import java.time.LocalDate

/**
 * Container for OpenAI model definitions loaded from YAML.
 */
data class OpenAiModelDefinitions(
    override val models: List<OpenAiModelDefinition> = emptyList(),
    val embeddingModels: List<OpenAiEmbeddingModelDefinition> = emptyList(),
    val nativeSupportDefaults: NativeSupport? = null,
) : LlmAutoConfigProvider<OpenAiModelDefinition> {
    fun effectiveModels(): List<OpenAiModelDefinition> {
        return models.map { model ->
            model.copy(
                nativeSupport = model.nativeSupport?.merge(nativeSupportDefaults) ?: nativeSupportDefaults,
            )
        }
    }
}

/**
 * OpenAI-specific LLM model definition.
 */
data class OpenAiModelDefinition(
    override val name: String,
    override val modelId: String,
    override val displayName: String? = null,
    override val knowledgeCutoffDate: LocalDate? = null,
    override val pricingModel: PerTokenPricingModel? = null,
    val maxTokens: Int = 16384,
    val temperature: Double = 1.0,
    val topP: Double? = null,
    val specialHandling: SupportFeaturesConfiguration? = null,
    val apiFormat: OpenAiApiFormat = OpenAiApiFormat.CHAT_COMPLETIONS,
    @param:JsonAlias("native-support")
    override val nativeSupport: NativeSupport? = null,
) : LlmAutoConfigMetadata

/**
 * Wire format an OpenAI model is served over.
 */
enum class OpenAiApiFormat {
    CHAT_COMPLETIONS,
    RESPONSES,
}

/**
 * Which sampling / request parameters a model supports.
 */
data class SupportFeaturesConfiguration(
    val supportsTemperature: Boolean = true,
    val supportsTopP: Boolean = true,
    val supportsFrequencyPenalty: Boolean = true,
    val supportsPresencePenalty: Boolean = true,
    val usesMaxCompletionTokens: Boolean = false,
)

/**
 * OpenAI embedding model definition.
 */
data class OpenAiEmbeddingModelDefinition(
    val name: String,
    val modelId: String,
    val displayName: String? = null,
    val dimensions: Int? = null,
    val pricingModel: EmbeddingPricingModel? = null
)

/**
 * Pricing model for embedding models.
 */
data class EmbeddingPricingModel(
    val usdPer1mTokens: Double
)
