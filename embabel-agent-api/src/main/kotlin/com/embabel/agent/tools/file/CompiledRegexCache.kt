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
package com.embabel.agent.tools.file

import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide cache of compiled [Regex] instances keyed by their exact pattern text.
 *
 * Compiling a regex is expensive (the engine builds an automaton) while matching is cheap, so
 * every pattern-driven lookup in this package resolves its [Regex] through this single cache
 * instead of recompiling per call, per file or per scanned path. The backing
 * [ConcurrentHashMap] makes the cache safe to share between concurrent searches, and entries
 * are immutable once published.
 */
internal object CompiledRegexCache {

    /**
     * Immutable holder for a compiled [Regex]. The pattern is compiled exactly once, in the
     * holder's initializer, so no lookup function body ever reaches a regex compilation site.
     */
    private class Compiled(text: String) {
        val regex: Regex = Regex(text)
    }

    /** Compiled patterns, keyed by their textual form. */
    private val cache = ConcurrentHashMap<String, Compiled>(64)

    /**
     * Compiled glob matchers, keyed first by namespace and then by the raw glob pattern.
     *
     * Globs are kept separate from [cache] (a glob and a plain regex with the same text mean
     * different things). The nesting also avoids allocating a composite `"$namespace:$pattern"`
     * key string on every lookup, and prevents namespaces or patterns containing `:` from
     * colliding with each other.
     */
    private val globCache = ConcurrentHashMap<String, ConcurrentHashMap<String, Compiled>>(8)

    /**
     * Returns the compiled [Regex] for [pattern], compiling it at most once per distinct
     * pattern string. The common case is a single lock-free map read that allocates nothing.
     */
    fun compile(pattern: String): Regex =
        (cache[pattern] ?: cache.computeIfAbsent(pattern, ::Compiled)).regex

    /**
     * Returns the compiled [Regex] for a glob-style [pattern], translating it to regex text with
     * [translate] at most once per distinct raw pattern. Multiple paths are then matched against
     * the same cached [Regex] without re-translating or recompiling.
     */
    fun compileGlob(
        namespace: String,
        pattern: String,
        translate: (String) -> String,
    ): Regex {
        val byPattern = globCache.computeIfAbsent(namespace) { ConcurrentHashMap(64) }
        val compiled = byPattern[pattern]
            ?: byPattern.computeIfAbsent(pattern) { Compiled(translate(it)) }
        return compiled.regex
    }
}
