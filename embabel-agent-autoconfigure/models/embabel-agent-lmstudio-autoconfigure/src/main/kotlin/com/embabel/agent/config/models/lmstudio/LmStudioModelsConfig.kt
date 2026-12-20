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
package com.embabel.agent.config.models.lmstudio

import com.embabel.agent.api.models.LmStudioModels
import com.embabel.agent.config.models.lmstudio.discovery.LlmType
import com.embabel.agent.config.models.lmstudio.discovery.LmStudioModelDiscovery
import com.embabel.agent.config.models.lmstudio.discovery.LmStudioUrls
import com.embabel.agent.config.models.lmstudio.discovery.ModelData
import com.embabel.agent.config.models.lmstudio.discovery.normalizeLmStudioModelName
import com.embabel.agent.openai.OpenAiCompatibleModelFactory
import com.embabel.common.ai.autoconfig.ProviderInitialization
import com.embabel.common.ai.autoconfig.RegisteredModel
import com.embabel.common.ai.model.ConfigurableModelProviderProperties
import com.embabel.common.ai.model.local.LocalModel
import com.embabel.common.ai.model.local.LocalModelBeans
import com.embabel.common.ai.model.local.LocalModelCatalog
import com.embabel.common.ai.model.local.LocalModelDiscoveryProperties
import com.embabel.common.ai.model.local.LocalModelEmbeddingRoleResolver
import com.embabel.common.ai.model.local.LocalModelKind
import com.embabel.common.ai.model.local.LocalModelRoleResolver
import com.embabel.common.ai.model.local.LocalModelSource
import com.embabel.common.ai.model.PricingModel
import io.micrometer.observation.ObservationRegistry
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.config.ConfigurableBeanFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient
import org.springframework.web.reactive.function.client.WebClient

typealias LmStudioProperties = com.embabel.agent.config.models.lmstudio.config.LmStudioProperties

/**
 * Configuration for LM Studio models.
 * Dynamically discovers models available in the local LM Studio instance
 * and registers them as beans.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(
    LmStudioProperties::class,
    ConfigurableModelProviderProperties::class,
    LocalModelDiscoveryProperties::class,
)
class LmStudioModelsConfig(
    private val lmStudioProperties: LmStudioProperties,
    private val configurableBeanFactory: ConfigurableBeanFactory,
    private val modelProviderProperties: ConfigurableModelProviderProperties,
    private val localModelDiscoveryProperties: LocalModelDiscoveryProperties,
    observationRegistry: ObjectProvider<ObservationRegistry>,
    @Qualifier("aiModelRestClientBuilder")
    restClientBuilder: ObjectProvider<RestClient.Builder>,
    @Qualifier("aiModelWebClientBuilder")
    webClientBuilder: ObjectProvider<WebClient.Builder>,
) : OpenAiCompatibleModelFactory(
    // Chat uses the OpenAI root from chatBaseUrl (an explicit /v<digits>, otherwise
    // apiVersion). Discovery uses modelsDiscoveryUrl, which requests
    // <server root>/api/v1/models, so a configured /v1 does not become
    // /v1/api/v1/models.
    baseUrl = LmStudioUrls.chatBaseUrl(lmStudioProperties.baseUrl, lmStudioProperties.apiVersion),
    apiKey = lmStudioProperties.apiKey,
    completionsPath = null,
    embeddingsPath = null,
    observationRegistry = observationRegistry.getIfUnique { ObservationRegistry.NOOP },
    restClientBuilder = restClientBuilder,
    webClientBuilder = webClientBuilder,
    timeouts = lmStudioProperties.clientTimeouts(),
) {

    private val log = LoggerFactory.getLogger(LmStudioModelsConfig::class.java)

    private val discovery = LmStudioModelDiscovery(log)

    companion object {
        internal fun chatBaseUrl(baseUrl: String, apiVersion: String): String =
            LmStudioUrls.chatBaseUrl(baseUrl, apiVersion)

        internal fun modelsDiscoveryUrl(baseUrl: String): String =
            LmStudioUrls.modelsDiscoveryUrl(baseUrl)
    }

    @Bean
    fun lmStudioModelsInitializer(): ProviderInitialization {
        val models = loadModelsFromUrl()

        if (models.isEmpty()) {
            log.warn(
                "No LM Studio models discovered at {}. Ensure LM Studio is running and the server is started.",
                baseUrl
            )
        }

        log.info("Discovered {} LM Studio models: {}", models.size, models)

        val registeredLlms = buildList {
            models
                .filter  { it.type == LlmType.llm }
                .forEach { modelData   ->
                try {
                    val llm = lmStudioLlmOf(modelData.key)

                    val beanName = "lmStudioModel-${normalizeLmStudioModelName(modelData.key)}"
                    configurableBeanFactory.registerSingleton(beanName, llm)
                    add(RegisteredModel(beanName = beanName, modelId = modelData.key))
                    log.debug("Successfully registered LM Studio LLM {} as bean {}", modelData.key, beanName)

                } catch (e: Exception) {
                    log.error("Failed to register LM Studio model {}: {}", modelData.key, e.message)
                }
            }
        }

        val registeredEmbeddings = buildList {
            models
                .filter  { it.type == LlmType.embedding }
                .forEach { modelData ->
                    try {
                        val llm = lmStudioEmbeddingServiceOf(modelData.key)

                        val beanName = "lmStudioModel-${normalizeLmStudioModelName(modelData.key)}"
                        configurableBeanFactory.registerSingleton(beanName, llm)
                        add(RegisteredModel(beanName = beanName, modelId = modelData.key))
                        log.debug("Successfully registered LM Studio LLM {} as bean {}", modelData.key, beanName)

                    } catch (e: Exception) {
                        log.error("Failed to register LM Studio model {}: {}", modelData.key, e.message)
                    }
                }
        }

        return ProviderInitialization(
            provider = LmStudioModels.PROVIDER,
            registeredLlms = registeredLlms,
            registeredEmbeddings = registeredEmbeddings
        ).also { logger.info(it.summary()) }
    }

    private fun loadModelsFromUrl(): List<ModelData> =
        discovery.loadModels(lmStudioProperties.baseUrl)

    private fun lmStudioLlmOf(model: String) = openAiCompatibleLlm(
        model = model,
        pricingModel = PricingModel.ALL_YOU_CAN_EAT,
        provider = LmStudioModels.PROVIDER,
        knowledgeCutoffDate = null,
        retryTemplate = lmStudioProperties.retryTemplate("lmstudio-$model"),
        // LM Studio accepts `reasoning_effort` (`none` turns a thinking model's reasoning off).
        forwardsReasoningEffort = true,
    )

    private fun lmStudioEmbeddingServiceOf(model: String) = openAiCompatibleEmbeddingService(
        model = model,
        provider = LmStudioModels.PROVIDER,
        pricingModel = PricingModel.ALL_YOU_CAN_EAT,
    )

    /**
     * The LM Studio server, asked per call rather than once at startup.
     *
     * [lmStudioModelsInitializer] still registers what was loaded at boot; this covers a model
     * loaded since, which otherwise needed a restart to become usable however plainly LM Studio was
     * serving it.
     */
    private inner class LmStudioModelSource : LocalModelSource {

        override val provider: String = LmStudioModels.PROVIDER

        // LM Studio reports a type per model, so unlike Docker and Ollama this needs no
        // configuration to tell a chat model from an embedding one.
        override fun servedModels(): Set<LocalModel> =
            loadModelsFromUrl().map {
                LocalModel(
                    name = it.key,
                    kind = when (it.type) {
                        LlmType.embedding -> LocalModelKind.EMBEDDING
                        LlmType.llm -> LocalModelKind.CHAT
                    },
                )
            }.toSet()

        override fun llmService(model: String) = lmStudioLlmOf(model)

        override fun embeddingService(model: String) = lmStudioEmbeddingServiceOf(model)
    }

    /**
     * The catalog and the two resolvers, built once over one [LocalModelSource].
     *
     * Lazy, so a configuration that is loaded but never asked for a model never constructs one, and
     * a field rather than a bean method because with `proxyBeanMethods = false` a bean method called
     * three times would build three catalogs and the resolvers would stop sharing a cache.
     */
    private val localModelBeans: LocalModelBeans by lazy {
        LocalModelBeans(LmStudioModelSource(), modelProviderProperties, localModelDiscoveryProperties)
    }

    @Bean
    fun lmStudioLocalModelCatalog(): LocalModelCatalog = localModelBeans.catalog

    @Bean
    fun lmStudioLocalModelRoleResolver(): LocalModelRoleResolver = localModelBeans.roleResolver

    @Bean
    fun lmStudioLocalModelEmbeddingRoleResolver(): LocalModelEmbeddingRoleResolver =
        localModelBeans.embeddingRoleResolver
}
