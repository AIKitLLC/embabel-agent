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
package com.embabel.agent.config.models.ollama.discovery

import com.fasterxml.jackson.annotation.JsonProperty

/** Response body of Ollama's `GET /api/tags` listing. */
data class ModelResponse(
    @param:JsonProperty("models") val models: List<ModelDetails>,
)

/** One entry in Ollama's model listing, under the raw name Ollama knows it by. */
data class ModelDetails(
    @param:JsonProperty("name") val name: String,
    @param:JsonProperty("size") val size: Long,
    @param:JsonProperty("modified_at") val modifiedAt: String,
)

/** A discovered model: [name] is the normalized bean-safe name, [model] the raw served name. */
data class Model(
    val name: String,
    val model: String,
    val size: Long,
)
