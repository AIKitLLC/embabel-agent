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
package com.embabel.agent.filter

/**
 * In-memory property filter evaluation for [PropertyFilter] expressions against key-value maps.
 *
 * Evaluates filter expressions against `Map<String, Any?>` properties.
 * This is useful as a fallback when native query support is unavailable,
 * or for evaluating guard conditions against context state.
 */
object InMemoryPropertyFilter {

    private const val MAX_REGEX_CACHE_SIZE = 1024

    private const val MAX_LOWER_CASE_CACHE_SIZE = 256

    /** Numeric comparison operator codes, avoiding per-call lambda allocation. */
    private const val CMP_GT = 1
    private const val CMP_GTE = 2
    private const val CMP_LT = 3
    private const val CMP_LTE = 4

    /** Sentinel stored in [regexCache] for patterns that fail to compile. */
    private val invalidPattern = Any()

    /**
     * Cache of lowercased filter operands, so repeated case-insensitive
     * comparisons do not re-lowercase the same operand on every evaluation.
     * Bounded to [MAX_LOWER_CASE_CACHE_SIZE] entries to prevent unbounded memory growth.
     */
    private val lowerCaseCache = java.util.concurrent.ConcurrentHashMap<String, String>(64)

    /**
     * Cache of compiled [Regex] instances keyed by pattern string, so repeated
     * [PropertyFilter.Like] evaluations do not recompile the same pattern.
     * Bounded to [MAX_REGEX_CACHE_SIZE] entries to prevent unbounded memory growth.
     */
    private val regexCache = java.util.concurrent.ConcurrentHashMap<String, Any>(64)

    /**
     * Test if a property map matches the filter.
     */
    fun matches(filter: PropertyFilter, properties: Map<String, Any?>): Boolean = when (filter) {
        is PropertyFilter.Eq -> properties[filter.key] == filter.value
        is PropertyFilter.Ne -> properties[filter.key] != filter.value
        is PropertyFilter.Gt -> compareNumbers(properties[filter.key], filter.value, CMP_GT)
        is PropertyFilter.Gte -> compareNumbers(properties[filter.key], filter.value, CMP_GTE)
        is PropertyFilter.Lt -> compareNumbers(properties[filter.key], filter.value, CMP_LT)
        is PropertyFilter.Lte -> compareNumbers(properties[filter.key], filter.value, CMP_LTE)
        is PropertyFilter.In -> properties[filter.key] in filter.values
        is PropertyFilter.Nin -> properties[filter.key] !in filter.values
        is PropertyFilter.Contains -> asString(properties[filter.key])?.contains(filter.value) == true
        is PropertyFilter.ContainsIgnoreCase -> {
            val actual = asString(properties[filter.key])?.lowercase()
            actual != null && actual.contains(lowerCaseCached(filter.value))
        }
        is PropertyFilter.EqIgnoreCase ->
            asString(properties[filter.key])?.lowercase() == lowerCaseCached(filter.value)
        is PropertyFilter.StartsWith -> asString(properties[filter.key])?.startsWith(filter.value) == true
        is PropertyFilter.EndsWith -> asString(properties[filter.key])?.endsWith(filter.value) == true
        is PropertyFilter.Like -> matchesRegex(properties[filter.key], filter.pattern)
        is PropertyFilter.HasElement -> when (val actual = properties[filter.key]) {
            is Collection<*> -> filter.value in actual
            is Array<*> -> filter.value in actual
            else -> false
        }
        is PropertyFilter.And -> allMatch(filter.filters, properties)
        is PropertyFilter.Or -> anyMatch(filter.filters, properties)
        is PropertyFilter.Not -> !matches(filter.filter, properties)
        is ObjectFilter -> false // Extension point subtypes require their own evaluator
    }

    /**
     * Test if a metadata map matches the filter.
     * Alias for [matches] for readability in metadata filtering contexts.
     */
    fun matchesMetadata(filter: PropertyFilter, metadata: Map<String, Any?>): Boolean =
        matches(filter, metadata)

    /**
     * Test if a properties map matches the filter.
     * Alias for [matches] for readability in property filtering contexts.
     */
    fun matchesProperties(filter: PropertyFilter, properties: Map<String, Any?>): Boolean =
        matches(filter, properties)

    private fun asString(actual: Any?): String? = when (actual) {
        null -> null
        is String -> actual
        else -> actual.toString()
    }

    private fun allMatch(filters: List<PropertyFilter>, properties: Map<String, Any?>): Boolean {
        var i = 0
        val size = filters.size
        while (i < size) {
            if (!matches(filters[i], properties)) return false
            i++
        }
        return true
    }

    private fun anyMatch(filters: List<PropertyFilter>, properties: Map<String, Any?>): Boolean {
        var i = 0
        val size = filters.size
        while (i < size) {
            if (matches(filters[i], properties)) return true
            i++
        }
        return false
    }

    private fun compareNumbers(
        actual: Any?,
        expected: Number,
        operatorCode: Int,
    ): Boolean {
        if (actual == null) return false
        val actualNum = when (actual) {
            is Number -> actual.toDouble()
            is String -> actual.toDoubleOrNull() ?: return false
            else -> return false
        }
        val cmp = actualNum.compareTo(expected.toDouble())
        return when (operatorCode) {
            CMP_GT -> cmp > 0
            CMP_GTE -> cmp >= 0
            CMP_LT -> cmp < 0
            else -> cmp <= 0
        }
    }

    private fun lowerCaseCached(value: String): String {
        val cached = lowerCaseCache[value]
        if (cached != null) return cached
        val lowered = value.lowercase()
        if (lowerCaseCache.size >= MAX_LOWER_CASE_CACHE_SIZE) {
            lowerCaseCache.clear()
        }
        lowerCaseCache[value] = lowered
        return lowered
    }

    private fun compileAndCacheRegex(pattern: String): Regex? {
        val compiled = try {
            Regex(pattern)
        } catch (e: Exception) {
            null
        }
        if (regexCache.size >= MAX_REGEX_CACHE_SIZE) {
            regexCache.clear()
        }
        regexCache[pattern] = compiled ?: invalidPattern
        return compiled
    }

    /**
     * Evaluate [pattern] as a [PropertyFilter.Like] expression against [actual].
     *
     * The compiled-regex cache is consulted first so repeated regex patterns skip
     * both recompilation and the per-call literal scan. On a cache miss, patterns
     * free of regular expression metacharacters are evaluated as plain substring
     * searches, avoiding both pattern compilation and [Regex] matcher allocation
     * on the hot path. Patterns containing metacharacters are compiled once and
     * cached in [regexCache] (invalid patterns as [invalidPattern]).
     */
    private fun matchesRegex(actual: Any?, pattern: String): Boolean {
        val text = asString(actual) ?: return false
        val cached = regexCache[pattern]
        if (cached != null) {
            if (cached === invalidPattern) return false
            return (cached as Regex).containsMatchIn(text)
        }
        if (isLiteralPattern(pattern)) return text.contains(pattern)
        val regex = compileAndCacheRegex(pattern) ?: return false
        return regex.containsMatchIn(text)
    }

    /**
     * True when [pattern] contains no regular expression metacharacters, so a
     * [Regex] match is equivalent to a plain substring search.
     */
    private fun isLiteralPattern(pattern: String): Boolean {
        var i = 0
        val length = pattern.length
        while (i < length) {
            when (pattern[i]) {
                '\\', '.', '^', '$', '|', '?', '*', '+', '(', ')', '[', ']', '{', '}' -> return false
            }
            i++
        }
        return true
    }
}
