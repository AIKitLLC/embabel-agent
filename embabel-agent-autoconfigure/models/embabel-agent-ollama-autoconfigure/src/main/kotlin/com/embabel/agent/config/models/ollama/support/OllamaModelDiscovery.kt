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

import com.embabel.agent.config.models.ollama.discovery.Model
import com.embabel.agent.config.models.ollama.discovery.ModelResponse
import com.embabel.common.ai.model.local.DiscoveryFailureReporter
import org.slf4j.Logger
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.body
import java.time.Duration

/**
 * Bounded discovery of the models an Ollama server is serving, via `GET /api/tags`.
 *
 * The client is a clone of the shared builder with a connect/read budget: discovery is no
 * longer only a startup call - the model source makes it on the path of an embedding - and a
 * server that accepts a connection and never answers would hang that call rather than decline it.
 */
class OllamaModelDiscovery(
    private val restClientBuilder: () -> RestClient.Builder,
    private val log: Logger,
) {

    private val discoveryFailures = DiscoveryFailureReporter(log)

    private val discoveryClient: RestClient by lazy {
        restClientBuilder().clone()
            .requestFactory(SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(Duration.ofSeconds(2))
                setReadTimeout(Duration.ofSeconds(2))
            })
            .build()
    }

    fun loadModelsFromUrl(baseUrl: String): List<Model> =
        try {
            val response = discoveryClient.get()
                .uri("$baseUrl/api/tags")
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body<ModelResponse>()

            discoveryFailures.succeeded(baseUrl)
            response?.models?.mapNotNull { modelDetails ->
                if (modelDetails.name.isNotBlank()) {
                    Model(
                        name = modelDetails.name.replace(":", "-").lowercase(),
                        model = modelDetails.name,
                        size = modelDetails.size
                    )
                } else null
            } ?: emptyList()
        } catch (e: Exception) {
            discoveryFailures.failed(baseUrl, e)
            emptyList()
        }
}
