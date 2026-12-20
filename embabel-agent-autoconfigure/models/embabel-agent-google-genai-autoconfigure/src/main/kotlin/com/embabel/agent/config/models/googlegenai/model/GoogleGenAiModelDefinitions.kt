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
package com.embabel.agent.config.models.googlegenai.model

import com.embabel.common.ai.autoconfig.LlmAutoConfigMetadata
import com.embabel.common.ai.autoconfig.LlmAutoConfigProvider
import com.embabel.common.ai.model.PerTokenPricingModel
import java.time.LocalDate

/**
 * Container for Google GenAI model definitions loaded from YAML.
 *
 * Implements [LlmAutoConfigProvider] to supply Google GenAI-specific model metadata
 * for auto-configuration purposes.
 *
 * @property models list of Google GenAI model definitions
 */
data class GoogleGenAiModelDefinitions(
    override val models: List<GoogleGenAiModelDefinition> = emptyList(),
    val embeddingModels: List<GoogleGenAiEmbeddingModelDefinition> = emptyList()
) : LlmAutoConfigProvider<GoogleGenAiModelDefinition>

/**
 * Google GenAI-specific model definition.
 *
 * Implements [LlmAutoConfigMetadata] with Google GenAI-specific features
 * like thinking budget and custom parameter defaults.
 *
 * @property name the unique name of the model
 * @property modelId the Google GenAI API model identifier
 * @property displayName optional human-readable name
 * @property knowledgeCutoffDate optional knowledge cutoff date
 * @property pricingModel optional per-token pricing information
 * @property maxOutputTokens maximum tokens for completion (default 8192)
 * @property temperature sampling temperature (default 0.7)
 * @property topP nucleus sampling parameter
 * @property topK top-k sampling parameter
 * @property thinkingBudget optional thinking process token allocation
 * @property includeThoughts whether to include model thought summaries in responses
 * @property thinking optional thinking capabilities of the model
 */
data class GoogleGenAiModelDefinition(
    override val name: String,
    override val modelId: String,
    override val displayName: String? = null,
    override val knowledgeCutoffDate: LocalDate? = null,
    override val pricingModel: PerTokenPricingModel? = null,
    val maxOutputTokens: Int = 8192,
    val temperature: Double = 0.7,
    val topP: Double? = null,
    val topK: Int? = null,
    val thinkingBudget: Int? = null,
    val includeThoughts: Boolean? = null,
    val thinking: ThinkingConfiguration? = null,
) : LlmAutoConfigMetadata

/**
 * Per-model thinking capabilities.
 *
 * @property canBeDisabled whether the model accepts `thinkingBudget = 0`, which
 * [com.embabel.common.ai.model.Thinking.NONE] needs; where it is not `true`, the opt-out is ignored with a warning
 */
data class ThinkingConfiguration(
    val canBeDisabled: Boolean? = null,
)

/**
 * Google GenAI embedding model definition.
 *
 * @property name the unique name of the model
 * @property modelId the model identifier
 * @property displayName optional human-readable name
 * @property dimensions embedding vector dimensions
 * @property pricingModel optional pricing for embeddings
 */
data class GoogleGenAiEmbeddingModelDefinition(
    val name: String,
    val modelId: String,
    val displayName: String? = null,
    val dimensions: Int? = null,
    val pricingModel: EmbeddingPricingModel? = null
)

/**
 * Pricing model for embedding models.
 *
 * @property usdPer1mTokens cost per 1 million tokens (USD)
 */
data class EmbeddingPricingModel(
    val usdPer1mTokens: Double
)
