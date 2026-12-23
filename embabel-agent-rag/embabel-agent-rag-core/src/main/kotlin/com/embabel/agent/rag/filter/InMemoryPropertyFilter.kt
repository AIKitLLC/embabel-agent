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
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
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
     * Cache of JavaBean-style property accessors keyed by property name, indexed by runtime class.
     * Resolving reflective metadata is expensive, so the accessor map is built once per
     * class and reused across evaluations.
     */
    private val propertyAccessorsCache = ConcurrentHashMap<Class<*>, Map<String, Method>>()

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

        if (filter is EntityFilter) {
            return true // Non-entity targets are outside the filter's scope
        }
        val properties = propertyAccessorsOf(target.javaClass)
        val key = when (filter) {
            is PropertyFilter.Eq -> filter.key
            is PropertyFilter.Ne -> filter.key
            is PropertyFilter.Gt -> filter.key
            is PropertyFilter.Gte -> filter.key
            is PropertyFilter.Lt -> filter.key
            is PropertyFilter.Lte -> filter.key
            is PropertyFilter.In -> filter.key
            is PropertyFilter.Nin -> filter.key
            is PropertyFilter.Contains -> filter.key
            is PropertyFilter.ContainsIgnoreCase -> filter.key
            is PropertyFilter.EqIgnoreCase -> filter.key
            is PropertyFilter.StartsWith -> filter.key
            is PropertyFilter.EndsWith -> filter.key
            is PropertyFilter.Like -> filter.key
            is PropertyFilter.HasElement -> filter.key
            else -> null
        }
        if (key != null) {
            // Fast path for leaf filters: resolve only the referenced property
            // instead of materializing every property of the target.
            val getter = properties[key]
            val value = if (getter == null) {
                null
            } else {
                try {
                    getter.invoke(target)
                } catch (e: Exception) {
                    null
                }
            }
            return GenericPropertyFilter.matches(filter, Collections.singletonMap(key, value))
        }
        if (properties.isEmpty()) {
            return GenericPropertyFilter.matches(filter, emptyMap())
        }
        return GenericPropertyFilter.matches(filter, extractProperties(target, properties))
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
        val filtered = ArrayList<SimilarityResult<T>>(results.size)
        for (result in results) {
            if (GenericPropertyFilter.matches(filter, result.match.metadata)) {
                filtered.add(result)
            }
        }
        return filtered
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
        val filtered = ArrayList<SimilarityResult<T>>(results.size)
        for (result in results) {
            if (matchesObject(filter, result.match)) {
                filtered.add(result)
            }
        }
        return filtered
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
     * Resolve the readable property accessors of the given runtime class, caching the
     * reflective lookup for reuse across evaluations.
     */
    private fun propertyAccessorsOf(cls: Class<*>): Map<String, Method> =
        propertyAccessorsCache.computeIfAbsent(cls) { clazz ->
            try {
                val methods = clazz.methods
                val byName = HashMap<String, Method>(methods.size * 2)
                for (method in methods) {
                    if (method.parameterCount != 0) continue
                    if (method.declaringClass == Any::class.java) continue
                    val name = method.name
                    val propertyName = when {
                        name.startsWith("get") && name.length > 3 ->
                            name.substring(3).replaceFirstChar { it.lowercaseChar() }

                        name.startsWith("is") && name.length > 2 &&
                            (method.returnType == Boolean::class.javaPrimitiveType ||
                                method.returnType == Boolean::class.javaObjectType) ->
                            name.substring(2).replaceFirstChar { it.lowercaseChar() }

                        else -> null
                    } ?: continue
                    byName[propertyName] = method
                }
                byName
            } catch (e: Exception) {
                emptyMap()
            }
        }

    /**
     * Extract all readable properties of an object into a pre-sized map, reusing
     * the cached reflective metadata for its runtime class.
     */
    private fun extractProperties(
        target: Any,
        properties: Map<String, Method>,
    ): Map<String, Any?> {
        val extracted = HashMap<String, Any?>(properties.size * 2)
        for ((name, getter) in properties) {
            extracted[name] = try {
                getter.invoke(target)
            } catch (e: Exception) {
                null
            }
        }
        return extracted
    }

}
