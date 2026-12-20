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
package com.embabel.agent.config.models.bedrock.model

import com.embabel.common.ai.autoconfig.LlmAutoConfigMetadata
import com.embabel.common.ai.autoconfig.LlmAutoConfigProvider
import com.embabel.common.ai.model.PerTokenPricingModel
import java.time.LocalDate

/**
 * Container for Bedrock model definitions loaded from YAML.
 *
 * Implements [LlmAutoConfigProvider] to supply Bedrock-specific model metadata
 * for auto-configuration purposes.
 *
 * @property models list of Bedrock LLM model definitions
 * @property embeddingModels list of Bedrock embedding model definitions
 */
data class BedrockModelDefinitions(
    override val models: List<BedrockModelDefinition> = emptyList(),
    val embeddingModels: List<BedrockEmbeddingModelDefinition> = emptyList()
) : LlmAutoConfigProvider<BedrockModelDefinition>

/**
 * Bedrock-specific LLM model definition.
 *
 * Implements [LlmAutoConfigMetadata] with Bedrock-specific features
 * like regional deployment.
 *
 * @property name the unique name of the model
 * @property modelId the Bedrock model identifier (e.g., us.anthropic.claude-3-5-sonnet-20241022-v2:0)
 * @property displayName optional human-readable name
 * @property region the AWS region prefix (us, eu, apac)
 * @property knowledgeCutoffDate optional knowledge cutoff date
 * @property pricingModel optional per-token pricing information
 */
data class BedrockModelDefinition(
    override val name: String,
    override val modelId: String,
    override val displayName: String? = null,
    val region: String,
    override val knowledgeCutoffDate: LocalDate? = null,
    override val pricingModel: PerTokenPricingModel? = null,
) : LlmAutoConfigMetadata

/**
 * Bedrock embedding model definition.
 *
 * @property name the unique name of the model
 * @property modelId the model identifier
 * @property displayName optional human-readable name
 * @property modelType the type of embedding model (titan or cohere)
 */
data class BedrockEmbeddingModelDefinition(
    val name: String,
    val modelId: String,
    val displayName: String? = null,
    val modelType: String
)
