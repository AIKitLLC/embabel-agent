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
package com.embabel.agent.rag.service

import com.embabel.agent.rag.model.Retrievable
import com.embabel.common.core.types.SimilarityResult
import java.time.Instant
import com.embabel.agent.rag.service.QualityMetrics



/**
 * Rag response
 * RagResponses can contain results from multiple RAG services.
 * Results are not necessarily chunks, but can be entities.
 * @param request the original request
 * @param service the name of the RAG service that produced this response
 * @param results the list of similarity results
 */
data class RagResponse(
    val request: RagRequest,
    val service: String,
    override val results: List<SimilarityResult<out Retrievable>>,
    val enhancement: RagResponseEnhancement? = null,
    val qualityMetrics: QualityMetrics? = null,
    val timestamp: Instant = Instant.now(),
) : SimilarityResults<Retrievable> {

    /**
     * Return only the final response, without the history of enhancements
     */
    fun withoutHistory(): RagResponse {
        return copy(
            enhancement = null,
        )
    }
}
