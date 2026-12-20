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
package com.embabel.agent.rag.tools.model

import com.embabel.agent.rag.model.Retrievable
import com.embabel.common.core.types.SimilarityResult
import com.embabel.common.core.types.Timed
import com.embabel.common.core.types.Timestamped
import java.time.Duration
import java.time.Instant

/**
 * Event representing results from a RAG search operation
 * @param source the source of the event, e.g. the ToolishRag instance
 */
data class ResultsEvent(
    val source: SearchTools,
    val query: String,
    val results: List<SimilarityResult<out Retrievable>>,
    override val runningTime: Duration,
    override val timestamp: Instant = Instant.now().minus(runningTime),
) : Timed, Timestamped

fun interface ResultsListener {

    fun onResultsEvent(event: ResultsEvent)

}

/**
 * Marker interface for RAG search tools
 * Implementations should provide search functionality
 * via methods annotated with @LlmTool
 */
interface SearchTools
