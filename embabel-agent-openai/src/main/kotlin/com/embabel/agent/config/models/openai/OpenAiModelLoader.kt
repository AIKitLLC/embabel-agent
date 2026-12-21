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
package com.embabel.agent.config.models.openai

import com.embabel.agent.api.models.OpenAiModels
import com.embabel.agent.config.models.openai.model.EmbeddingPricingModel
import com.embabel.agent.config.models.openai.model.OpenAiApiFormat
import com.embabel.agent.config.models.openai.model.OpenAiEmbeddingModelDefinition
import com.embabel.agent.config.models.openai.model.OpenAiModelDefinition
import com.embabel.agent.config.models.openai.model.OpenAiModelDefinitions
import com.embabel.agent.config.models.openai.model.SupportFeaturesConfiguration
import com.embabel.common.ai.autoconfig.AbstractYamlModelLoader
import com.embabel.common.ai.autoconfig.LlmAutoConfigMetadata
import com.embabel.common.ai.autoconfig.LlmAutoConfigProvider
import com.embabel.common.ai.autoconfig.NativeSupport
import com.embabel.common.ai.model.PerTokenPricingModel
import com.fasterxml.jackson.annotation.JsonAlias
import org.springframework.core.io.DefaultResourceLoader
import org.springframework.core.io.ResourceLoader
import java.time.LocalDate

typealias OpenAiModelDefinitions = com.embabel.agent.config.models.openai.model.OpenAiModelDefinitions
typealias OpenAiModelDefinition = com.embabel.agent.config.models.openai.model.OpenAiModelDefinition
typealias OpenAiApiFormat = com.embabel.agent.config.models.openai.model.OpenAiApiFormat
typealias SupportFeaturesConfiguration = com.embabel.agent.config.models.openai.model.SupportFeaturesConfiguration
typealias OpenAiEmbeddingModelDefinition = com.embabel.agent.config.models.openai.model.OpenAiEmbeddingModelDefinition
typealias EmbeddingPricingModel = com.embabel.agent.config.models.openai.model.EmbeddingPricingModel
typealias OpenAiResponsesChatModel = com.embabel.agent.config.models.openai.responses.OpenAiResponsesChatModel
typealias OpenAiResponsesOptions = com.embabel.agent.config.models.openai.responses.request.OpenAiResponsesOptions
typealias OpenAiNativeStructuredOutputConfigurer = com.embabel.agent.config.models.openai.structuredoutput.OpenAiNativeStructuredOutputConfigurer

/**
 * Loader for OpenAI model definitions from YAML configuration.

 *
 * Reads model metadata from the configured resource path (default: `classpath:models/openai-models.yml`)
 * and deserializes it into [OpenAiModelDefinitions]. Validates loaded models to ensure data integrity.
 *
 * @property resourceLoader Spring resource loader for accessing classpath resources
 * @property configPath path to the YAML configuration file
 */
class OpenAiModelLoader(
    resourceLoader: ResourceLoader = DefaultResourceLoader(),
    configPath: String = DEFAULT_CONFIG_PATH
) : AbstractYamlModelLoader<OpenAiModelDefinitions>(resourceLoader, configPath) {

    override fun getProviderClass() = OpenAiModelDefinitions::class

    override fun createEmptyProvider() = OpenAiModelDefinitions()

    override fun getProviderName() = OpenAiModels.PROVIDER

    override fun validateModels(provider: OpenAiModelDefinitions) {
        // Validate LLM models
        provider.models.forEach { model ->
            validateCommonFields(model)
            require(model.maxTokens > 0) { "Max tokens must be positive for model ${model.name}" }
            require(model.temperature in 0.0..2.0) {
                "Temperature must be between 0 and 2 for model ${model.name}"
            }
            model.topP?.let {
                require(it in 0.0..1.0) { "Top P must be between 0 and 1 for model ${model.name}" }
            }
            model.pricingModel?.let {
                require(
                    listOf(it.usdPer1mInputTokens, it.usdPer1mOutputTokens).all { rate -> rate.isFinite() && rate >= 0 }
                ) {
                    "Pricing must be finite and non-negative for model ${model.name}"
                }
                listOfNotNull(
                    it.usdPer1mCacheReadInputTokens,
                    it.usdPer1mCacheWriteInputTokens,
                    it.usdPer1mCacheWriteLongInputTokens,
                ).forEach { rate ->
                    require(rate.isFinite() && rate >= 0) {
                        "Cache pricing must be finite and non-negative for model ${model.name}"
                    }
                }
            }
        }

        // Validate embedding models
        provider.embeddingModels.forEach { model ->
            require(model.name.isNotBlank()) { "Embedding model name cannot be blank" }
            require(model.modelId.isNotBlank()) { "Embedding model ID cannot be blank" }
            model.dimensions?.let {
                require(it > 0) { "Dimensions must be positive for embedding model ${model.name}" }
            }
            model.pricingModel?.let {
                require(it.usdPer1mTokens >= 0) {
                    "Pricing must be non-negative for embedding model ${model.name}"
                }
            }
        }
    }

    companion object {
        /**
         * Default path to the OpenAI models YAML configuration file.
         */
        private const val DEFAULT_CONFIG_PATH = "classpath:models/openai-models.yml"
    }
}
