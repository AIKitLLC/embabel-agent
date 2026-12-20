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

import com.embabel.agent.api.models.OllamaModels
import com.embabel.agent.spi.LlmService
import com.embabel.common.ai.model.ConfigurableModelProviderProperties
import com.embabel.common.ai.model.EmbeddingService
import com.embabel.common.ai.model.local.LocalModel
import com.embabel.common.ai.model.local.LocalModelKind
import com.embabel.common.ai.model.local.LocalModelSource

/**
 * The Ollama server(s), asked per call rather than once at startup.
 *
 * Startup registration still registers what was pulled at boot; this covers `ollama pull`
 * afterwards, which otherwise needed a restart before anything could use the model.
 * An endpoint is (nodeName, baseUrl): the default instance, or a named node.
 */
class OllamaModelSource(
    private val discovery: OllamaModelDiscovery,
    private val factory: OllamaServiceFactory,
    private val endpoints: () -> List<Pair<String?, String>>,
    private val properties: ConfigurableModelProviderProperties,
) : LocalModelSource {

    override val provider: String = OllamaModels.PROVIDER

    override fun servedModels(): Set<LocalModel> =
        endpoints()
            .flatMap { endpoint ->
                discovery.loadModelsFromUrl(endpoint.second).map {
                    LocalModel(
                        name = factory.createUniqueModelName(it.model, endpoint.first),
                        kind = LocalModelKind.fromConfiguration(it.model, properties),
                    )
                }
            }
            .toSet()

    override fun llmService(model: String): LlmService<*>? =
        servedOllamaModel(model)?.let { (modelName, endpoint) ->
            factory.llmOf(modelName, endpoint.second, endpoint.first)
        }

    override fun embeddingService(model: String): EmbeddingService? =
        servedOllamaModel(model)?.let { (modelName, endpoint) ->
            factory.embeddingServiceOf(modelName, endpoint.second, endpoint.first)
        }

    /**
     * Which endpoint is serving [uniqueModelName], and what Ollama calls the model there.
     * Asks the endpoints again rather than remembering the listing, which costs one request per
     * endpoint the first time a model is built and keeps this free of state that could go stale.
     */
    private fun servedOllamaModel(uniqueModelName: String): Pair<String, Pair<String?, String>>? =
        endpoints().firstNotNullOfOrNull { endpoint ->
            discovery.loadModelsFromUrl(endpoint.second)
                .firstOrNull { factory.createUniqueModelName(it.model, endpoint.first) == uniqueModelName }
                ?.let { it.model to endpoint }
        }
}
