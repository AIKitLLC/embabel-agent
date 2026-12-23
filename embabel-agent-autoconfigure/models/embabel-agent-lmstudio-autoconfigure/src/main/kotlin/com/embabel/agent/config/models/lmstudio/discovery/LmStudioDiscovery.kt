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
package com.embabel.agent.config.models.lmstudio.discovery

import com.embabel.agent.openai.openAiCompatibleApiBase
import com.embabel.common.ai.model.local.DiscoveryFailureReporter
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import org.slf4j.Logger
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.ObjectMapper

internal enum class LlmType {
    embedding,
    llm
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class ModelResponse(
    @param:JsonProperty("models") val models: List<ModelData>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class ModelData(
    @param:JsonProperty("key") val key: String,
    @param:JsonProperty("type") val type: LlmType,
)

internal object LmStudioUrls {

    private val NATIVE_API_SUFFIX = Regex("/api(/v[0-9]+)?$")

    private val API_SUFFIX = Regex("(/api)?/v[0-9]+$|/api$")

    private fun serverRootUrl(baseUrl: String): String =
        baseUrl.trimEnd('/').replace(API_SUFFIX, "")

    internal fun chatBaseUrl(baseUrl: String, apiVersion: String): String {
        val withoutNativeApi = baseUrl.trimEnd('/').replace(NATIVE_API_SUFFIX, "")
        return openAiCompatibleApiBase(withoutNativeApi, apiVersion)
    }

    internal fun modelsDiscoveryUrl(baseUrl: String): String =
        "${serverRootUrl(baseUrl)}/api/v1/models"
}

internal fun normalizeLmStudioModelName(modelId: String): String {
    val sanitized = buildString(modelId.length) {
        for (c in modelId) {
            append(
                when (c) {
                    ':', '/', '\\' -> '-'
                    else -> c
                },
            )
        }
    }
    return sanitized.lowercase()
}

private val lmStudioObjectMapper = ObjectMapper()

internal class LmStudioModelDiscovery(private val log: Logger) {

    private val discoveryFailures = DiscoveryFailureReporter(log)

    fun loadModels(baseUrl: String): List<ModelData> {
        return try {
            val requestFactory = SimpleClientHttpRequestFactory()
            requestFactory.setConnectTimeout(2000)
            requestFactory.setReadTimeout(2000)
            val restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build()
            val url = LmStudioUrls.modelsDiscoveryUrl(baseUrl)
            log.debug("Attempting to fetch models from: {}", url)
            val responseBody = restClient.get()
                .uri(url)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(String::class.java)
            log.debug("Received response from LM Studio: {}", responseBody)
            if (responseBody == null) {
                log.warn("Received empty response from LM Studio")
                return emptyList()
            }
            val response = lmStudioObjectMapper.readValue(responseBody, ModelResponse::class.java)
            discoveryFailures.succeeded(baseUrl)
            response.models ?: emptyList()
        } catch (e: Exception) {
            discoveryFailures.failed(baseUrl, e)
            emptyList()
        }
    }
}
