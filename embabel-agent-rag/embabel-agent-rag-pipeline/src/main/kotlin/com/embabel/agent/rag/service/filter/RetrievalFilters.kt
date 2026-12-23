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
package com.embabel.agent.rag.service.filter

import com.embabel.agent.rag.model.Chunk
import com.embabel.agent.rag.model.ContentElement
import com.embabel.agent.rag.service.hint.RagHint
import com.embabel.common.core.types.SimilarityCutoff
import com.embabel.common.core.types.ZeroToOne

interface RetrievalFilters<T : RetrievalFilters<T>> : SimilarityCutoff {

    val entitySearch: EntitySearch?

    val contentElementSearch: ContentElementSearch

    fun withSimilarityThreshold(similarityThreshold: ZeroToOne): T

    fun withTopK(topK: Int): T

    fun withEntitySearch(entitySearch: EntitySearch): T

    fun withContentElementSearch(contentElementSearch: ContentElementSearch): T
}

interface RagRequestRefinement<T : RagRequestRefinement<T>> : RetrievalFilters<T> {

    val hints: List<RagHint>

    fun <T : RagHint> hintOfType(hintClass: Class<T>): T? {
        for (hint in hints) {
            if (hintClass.isInstance(hint)) {
                @Suppress("UNCHECKED_CAST")
                return hint as T
            }
        }
        return null
    }

    fun withHint(hint: RagHint): T
}

inline fun <reified T : RagHint> RagRequestRefinement<*>.hintOfType(): T? {
    return hintOfType(T::class.java)
}

data class ContentElementSearch(
    val types: List<Class<out ContentElement>>,
) {
    companion object {
        @JvmField
        val NONE = ContentElementSearch(emptyList())

        @JvmField
        val CHUNKS_ONLY: ContentElementSearch = ContentElementSearch(
            types = listOf(Chunk::class.java),
        )
    }
}

open class EntitySearch(
    val labels: Set<String>,
    val generateQueries: Boolean = false,
)

open class TypedEntitySearch(
    val entities: List<Class<*>>,
    generateQueries: Boolean = false,
) : EntitySearch(
    labels = HashSet<String>(if (entities.size < 12) 16 else entities.size * 2).also { labels ->
        for (entity in entities) {
            labels.add(entity.simpleName)
        }
    },
    generateQueries = generateQueries,
) {
    constructor(vararg entities: Class<*>) : this(entities.toList())
}
