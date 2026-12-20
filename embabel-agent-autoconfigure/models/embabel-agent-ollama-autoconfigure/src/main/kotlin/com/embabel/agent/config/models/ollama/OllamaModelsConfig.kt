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
package com.embabel.agent.config.models.ollama

import com.embabel.agent.config.models.ollama.config.OllamaModelRegistrar
import com.embabel.agent.config.models.ollama.config.OllamaNodeProperties
import com.embabel.agent.config.models.ollama.support.OllamaModelDiscovery
import com.embabel.agent.config.models.ollama.support.OllamaModelSource
import com.embabel.agent.config.models.ollama.support.OllamaServiceFactory
import com.embabel.common.ai.autoconfig.ProviderInitialization
import com.embabel.common.ai.model.ConfigurableModelProviderProperties
import com.embabel.common.ai.model.local.LocalModelBeans
import com.embabel.common.ai.model.local.LocalModelCatalog
import com.embabel.common.ai.model.local.LocalModelDiscoveryProperties
import com.embabel.common.ai.model.local.LocalModelEmbeddingRoleResolver
import com.embabel.common.ai.model.local.LocalModelRoleResolver
import com.embabel.common.util.ObjectProviders
import io.micrometer.observation.ObservationRegistry
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.beans.factory.config.ConfigurableBeanFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

/**
 * Load Ollama local models, both LLMs and embedding models.
 * This class will always be loaded, but models won't be loaded
 * from Ollama unless the "ollama" profile is set.
 *
 * Discovery, service construction, startup registration and the per-call model
 * source live in the `discovery`, `support` and `config` sub-packages; this class
 * only wires them together as Spring beans.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OllamaNodeProperties::class, LocalModelDiscoveryProperties::class)
class OllamaModelsConfig(
    @param:Value("\${embabel.agent.platform.models.ollama.base-url:\${spring.ai.ollama.base-url:}}")
    private val baseUrl: String,
    private val nodeProperties: OllamaNodeProperties?,
    private val configurableBeanFactory: ConfigurableBeanFactory,
    private val properties: ConfigurableModelProviderProperties,
    private val observationRegistry: ObjectProvider<ObservationRegistry>,
    private val localModelDiscoveryProperties: LocalModelDiscoveryProperties,
    @Qualifier("aiModelRestClientBuilder")
    private val restClientBuilder: ObjectProvider<RestClient.Builder> = ObjectProviders.empty(),
) {
    private val logger = LoggerFactory.getLogger(OllamaModelsConfig::class.java)

    private fun restClientBuilder(): RestClient.Builder =
        restClientBuilder.getIfAvailable { RestClient.builder() }
            .observationRegistry(observationRegistry.getIfUnique { ObservationRegistry.NOOP })

    private val discovery = OllamaModelDiscovery({ restClientBuilder() }, logger)

    private val serviceFactory = OllamaServiceFactory({ restClientBuilder() }, observationRegistry)

    private val registrar = OllamaModelRegistrar(discovery, serviceFactory, configurableBeanFactory, properties, logger)

    private val modelSource = OllamaModelSource(discovery, serviceFactory, { ollamaEndpoints() }, properties)

    @Bean
    fun ollamaModelsInitializer(): ProviderInitialization {
        val nodes = nodeProperties?.nodes?.takeIf { it.isNotEmpty() }
        val hasDefaultUrl = baseUrl.isNotBlank()

        when {
            hasDefaultUrl && nodes == null -> {
                logger.info("Using default Ollama instance at {}", baseUrl)
                registrar.registerDefaultMode(baseUrl)
            }

            !hasDefaultUrl && nodes != null -> {
                logger.info("Using {} Ollama nodes", nodes.size)
                registrar.registerMultiNodeOnlyMode(nodes)
            }

            hasDefaultUrl && nodes != null -> {
                logger.info("Using default instance + {} nodes", nodes.size)
                registrar.registerHybridMode(baseUrl, nodes)
            }

            else -> {
                logger.warn("No Ollama configuration found. Skipping model registration.")
            }
        }
        return registrar.providerInitialization
    }

    /** Every endpoint that may serve a model, in the same order registration considers them. */
    private fun ollamaEndpoints(): List<Pair<String?, String>> = buildList {
        if (baseUrl.isNotBlank()) {
            add(null to baseUrl)
        }
        nodeProperties?.nodes?.forEach { add(it.name to it.baseUrl) }
    }

    private fun normalizeModelNameForBean(modelName: String): String {
        return modelName.replace(":", "-").lowercase()
    }

    private fun createUniqueModelName(modelName: String, nodeName: String?): String {
        return serviceFactory.createUniqueModelName(modelName, nodeName)
    }

    /**
     * The catalog and the two resolvers, built once over one model source.
     * Lazy, so a configuration that is loaded but never asked for a model never constructs one, and
     * a field rather than a bean method because with `proxyBeanMethods = false` a bean method called
     * three times would build three catalogs and the resolvers would stop sharing a cache.
     */
    private val localModelBeans: LocalModelBeans by lazy {
        LocalModelBeans(modelSource, properties, localModelDiscoveryProperties)
    }

    @Bean
    fun ollamaLocalModelCatalog(): LocalModelCatalog = localModelBeans.catalog

    @Bean
    fun ollamaLocalModelRoleResolver(): LocalModelRoleResolver = localModelBeans.roleResolver

    @Bean
    fun ollamaLocalModelEmbeddingRoleResolver(): LocalModelEmbeddingRoleResolver =
        localModelBeans.embeddingRoleResolver
}
