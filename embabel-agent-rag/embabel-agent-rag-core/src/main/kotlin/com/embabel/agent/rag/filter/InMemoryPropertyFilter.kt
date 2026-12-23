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
package com.embabel.agent.rag.filter

import com.embabel.agent.filter.PropertyFilter
import com.embabel.agent.rag.model.Datum
import com.embabel.agent.rag.model.NamedEntityData
import com.embabel.agent.rag.model.Retrievable
import com.embabel.common.core.types.SimilarityResult
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import com.embabel.agent.filter.InMemoryPropertyFilter as GenericPropertyFilter

/**
 * RAG-specific property filter evaluation, extending the generic [GenericPropertyFilter]
 * with entity-aware matching and result filtering capabilities.
 *
 * For generic map-based matching, delegates to [GenericPropertyFilter].
 * Adds support for:
 * - [NamedEntityData] entity matching with label filtering via [EntityFilter]
 * - Object matching via reflection
 * - Bulk result filtering for [SimilarityResult] lists
 */
object InMemoryPropertyFilter {

    /**
     * Cache of Kotlin member properties keyed by runtime class.
     * Kotlin's [kotlin.reflect.full.memberProperties] builds descriptors on every call,
     * so the property list is resolved once per class and reused across evaluations.
     */
    private val memberPropertiesCache = ConcurrentHashMap<Class<*>, List<KProperty1<out Any, *>>>()

    /**
     * Test if a property map matches the filter.
     * Delegates to the generic [GenericPropertyFilter].
     */
    fun matches(filter: PropertyFilter, properties: Map<String, Any?>): Boolean =
        GenericPropertyFilter.matches(filter, properties)

    /**
     * Test if a Datum matches a metadata filter.
     */
    fun matchesMetadata(filter: PropertyFilter, metadata: Map<String, Any?>): Boolean =
        GenericPropertyFilter.matches(filter, metadata)

    /**
     * Test if properties match a property filter.
     */
    fun matchesProperties(filter: PropertyFilter, properties: Map<String, Any?>): Boolean =
        GenericPropertyFilter.matches(filter, properties)

    /**
     * Test if an object matches a [PropertyFilter] using reflection.
     * Supports both [PropertyFilter] leaf types and [EntityFilter]. Entity filters leave
     * non-[NamedEntityData] targets unchanged because they are outside the filter's scope.
     */
    fun matchesObject(filter: PropertyFilter, target: Any): Boolean {
        if (target is NamedEntityData) {
            return matchesEntity(filter, target)
        }

        // For other objects, use reflection to build a properties map
        return when (filter) {
            is EntityFilter -> true // Non-entity targets are outside the filter's scope
            else -> GenericPropertyFilter.matches(filter, extractProperties(target))
        }
    }

    /**
     * Test if a [NamedEntityData] matches a [PropertyFilter], including support for
     * [EntityFilter.HasAnyLabel] label-based filtering.
     */
    fun matchesEntity(filter: PropertyFilter, entity: NamedEntityData): Boolean = when (filter) {
        is EntityFilter.HasAnyLabel -> entity.labels().any { it in filter.labels }
        else -> GenericPropertyFilter.matches(filter, entity.properties)
    }

    /**
     * Filter results using a metadata filter on [Datum.metadata].
     */
    fun <T : Datum> filterByMetadata(
        results: List<SimilarityResult<T>>,
        filter: PropertyFilter?,
    ): List<SimilarityResult<T>> {
        if (filter == null) return results
        return results.filter { GenericPropertyFilter.matches(filter, it.match.metadata) }
    }

    /**
     * Filter results using an object filter.
     * For [NamedEntityData], filters on properties and labels.
     * For other types, uses reflection.
     */
    fun <T : Retrievable> filterByProperties(
        results: List<SimilarityResult<T>>,
        filter: PropertyFilter?,
    ): List<SimilarityResult<T>> {
        if (filter == null) return results
        return results.filter { matchesObject(filter, it.match) }
    }

    /**
     * Filter results using both metadata and entity filters.
     * Both filters must match for a result to be included.
     */
    fun <T> filterResults(
        results: List<SimilarityResult<T>>,
        metadataFilter: PropertyFilter?,
        entityFilter: PropertyFilter?,
        entitiesOnly: Boolean = false,
    ): List<SimilarityResult<T>> where T : Datum, T : Retrievable {
        if (metadataFilter == null && entityFilter == null && !entitiesOnly) {
            return results
        }

        // Single pass: evaluate all active predicates per result and allocate the
        // result list once instead of chaining multiple intermediate lists.
        val filtered = ArrayList<SimilarityResult<T>>(results.size)
        for (result in results) {
            val match = result.match
            if (metadataFilter != null && !GenericPropertyFilter.matches(metadataFilter, match.metadata)) {
                continue
            }
            if (entityFilter != null && !matchesObject(entityFilter, match)) {
                continue
            }
            if (entitiesOnly && match !is NamedEntityData) {
                continue
            }
            filtered.add(result)
        }
        return filtered
    }

    /**
     * Resolve the Kotlin member properties of the given runtime class, caching the
     * reflective lookup for reuse across evaluations.
     */
    private fun memberPropertiesOf(cls: Class<*>): List<KProperty1<out Any, *>> =
        memberPropertiesCache.computeIfAbsent(cls) { clazz ->
            try {
                clazz.kotlin.memberProperties.toList()
            } catch (e: Exception) {
                emptyList()
            }
        }

    /**
     * Extract properties from an object using cached reflection metadata.
     */
    private fun extractProperties(target: Any): Map<String, Any?> {
        val properties = try {
            memberPropertiesOf(target.javaClass)
        } catch (e: Exception) {
            return emptyMap()
        }
        if (properties.isEmpty()) return emptyMap()
        val extracted = HashMap<String, Any?>(properties.size * 2)
        for (prop in properties) {
            extracted[prop.name] = try {
                prop.getter.call(target)
            } catch (e: Exception) {
                null
            }
        }
        return extracted
    }
}
