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
package com.embabel.common.ai.model.contract

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import org.jetbrains.annotations.ApiStatus

/** Model families. External exhaustive switches must handle newly introduced families. */
enum class ModelType {
    LLM, EMBEDDING,

    /** Models that classify input against a closed category set. */
    @ApiStatus.Experimental
    CLASSIFICATION,

    /** Models that support classification and proposition assessment. */
    @ApiStatus.Experimental
    DECISION,
}

/**
 * Metadata about an AI model.
 * Pure data.
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.CLASS,
    include = JsonTypeInfo.As.PROPERTY,
    property = "@class"
)
interface ModelMetadata {
    val name: String
    val provider: String
    val type: ModelType
}

/**
 * Provider-reported identity of the model that produced an assessment.
 */
@ApiStatus.Experimental
@JsonPropertyOrder("modelName", "provider", "version", "requestId")
@JsonInclude(JsonInclude.Include.NON_NULL)
data class ModelProvenance @JvmOverloads constructor(
    @get:JsonProperty("modelName") val modelName: String,
    @get:JsonProperty("provider") val provider: String,
    @get:JsonProperty("version") val version: String? = null,
    @get:JsonProperty("requestId") val requestId: String? = null,
) {
    init {
        require(modelName.isNotBlank()) { "Model name must not be blank" }
        require(provider.isNotBlank()) { "Provider must not be blank" }
    }
}

/**
 * Operational failure categories.
 */
@ApiStatus.Experimental
enum class FailureReason {
    @JsonProperty("unavailable")
    UNAVAILABLE,
    @JsonProperty("invalid_response")
    INVALID_RESPONSE,
}
