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
package com.embabel.agent.config.models.ollama.config

import com.embabel.agent.api.models.OllamaModels
import com.embabel.agent.config.models.ollama.discovery.Model
import com.embabel.agent.config.models.ollama.support.OllamaModelDiscovery
import com.embabel.agent.config.models.ollama.support.OllamaServiceFactory
import com.embabel.common.ai.autoconfig.ProviderInitialization
import com.embabel.common.ai.autoconfig.RegisteredModel
import com.embabel.common.ai.model.ConfigurableModelProviderProperties
import org.slf4j.Logger
import org.springframework.beans.factory.config.ConfigurableBeanFactory

/**
 * Registers the models served at startup as singleton beans, for the default instance,
 * named nodes, or both. Each registration replaces [providerInitialization], as before.
 */
class OllamaModelRegistrar(
    private val discovery: OllamaModelDiscovery,
    private val factory: OllamaServiceFactory,
    private val configurableBeanFactory: ConfigurableBeanFactory,
    private val properties: ConfigurableModelProviderProperties,
    private val log: Logger,
) {

    var providerInitialization: ProviderInitialization = ProviderInitialization(
        provider = OllamaModels.PROVIDER,
        registeredLlms = emptyList(),
        registeredEmbeddings = emptyList()
    )
        private set

    fun registerModelsFromUrl(
        baseUrl: String,
        nodeName: String? = null,
        beanNameProvider: (Model) -> List<String>
    ) {
        val models = discovery.loadModelsFromUrl(baseUrl)
        val contextName = if (nodeName == null) "default instance" else "node '$nodeName'"

        if (models.isEmpty()) {
            log.warn("No Ollama models discovered from {} at {}. Check server configuration.", contextName, baseUrl)
        } else {
            log.info("Discovered {} Ollama models from {}: {}", models.size, contextName, models.map { it.name })
        }

        val registeredLlms = mutableListOf<RegisteredModel>()
        val registeredEmbeddings = mutableListOf<RegisteredModel>()

        models.forEach { model ->
            try {
                if (properties.allWellKnownEmbeddingServiceNames().contains(model.model)) {
                    val embeddingService = factory.embeddingServiceOf(model.model, baseUrl, nodeName)
                    beanNameProvider(model).forEach { beanName ->
                        val embeddingBeanName = beanName.replace("ollamaModel-", "ollamaEmbeddingModel-")
                        configurableBeanFactory.registerSingleton(embeddingBeanName, embeddingService)
                        registeredEmbeddings.add(RegisteredModel(beanName = beanName, modelId = model.name))
                        log.debug(
                            "Successfully registered Ollama embedding service {} as bean {}",
                            model.name,
                            embeddingBeanName,
                        )
                    }
                } else {
                    val llm = factory.llmOf(model.model, baseUrl, nodeName)
                    beanNameProvider(model).forEach { beanName ->
                        configurableBeanFactory.registerSingleton(beanName, llm)
                        registeredLlms.add(RegisteredModel(beanName = beanName, modelId = model.name))
                        log.debug(
                            "Successfully registered Ollama LLM {} as bean {}",
                            model.name,
                            beanName,
                        )
                    }
                }
            } catch (e: Exception) {
                log.error("Failed to register Ollama model {}: {}", model.name, e.message)
            }
        }

        this.providerInitialization = ProviderInitialization(
            provider = OllamaModels.PROVIDER,
            registeredLlms = registeredLlms,
            registeredEmbeddings = registeredEmbeddings
        ).also { log.info(it.summary()) }
    }

    fun registerDefaultMode(baseUrl: String) {
        registerModelsFromUrl(baseUrl, nodeName = null) { model ->
            val normalizedName = normalizeModelNameForBean(model)
            listOf(
                "ollamaModel-${normalizedName}"
            )
        }
    }

    fun registerMultiNodeOnlyMode(nodes: List<OllamaNodeConfig>) {
        nodes.forEach { node ->
            registerNodeModels(node.name, node.baseUrl)
        }
    }

    fun registerHybridMode(baseUrl: String, nodes: List<OllamaNodeConfig>) {
        registerDefaultMode(baseUrl)
        registerMultiNodeOnlyMode(nodes)
    }

    private fun registerNodeModels(nodeName: String, nodeBaseUrl: String) {
        registerModelsFromUrl(nodeBaseUrl, nodeName = nodeName) { model ->
            val normalizedName = normalizeModelNameForBean(model)
            listOf("ollamaModel-${nodeName}-${normalizedName}")
        }
    }

    private fun normalizeModelNameForBean(model: Model): String {
        return model.model.replace(":", "-").lowercase()
    }
}
