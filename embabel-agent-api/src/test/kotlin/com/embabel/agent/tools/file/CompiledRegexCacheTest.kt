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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies that the pattern-driven hot paths reuse compiled [Regex] instances instead of
 * recompiling on every lookup.
 */
class CompiledRegexCacheTest {

    @Test
    fun `compile returns the same compiled instance for repeated lookups`() {
        val first = CompiledRegexCache.compile("class\\s+\\w+")
        val second = CompiledRegexCache.compile("class\\s+\\w+")
        assertSame(first, second)
        assertTrue(first.containsMatchIn("class Foo"))
    }

    @Test
    fun `compileGlob translates a glob only once per distinct pattern`() {
        var translations = 0
        val translate: (String) -> String = { raw ->
            translations++
            raw.replace(".", "\\.").replace("*", ".*")
        }
        val first = CompiledRegexCache.compileGlob("unit", "*.sol", translate)
        val second = CompiledRegexCache.compileGlob("unit", "*.sol", translate)
        assertSame(first, second)
        assertEquals(1, translations)
        assertTrue(first.matches("top.sol"))
    }

    @Test
    fun `compileGlob isolates namespaces with identical patterns`() {
        val literal = CompiledRegexCache.compileGlob("ns-a", "a.b") { it.replace(".", "\\.") }
        val wildcard = CompiledRegexCache.compileGlob("ns-b", "a.b") { it }
        assertNotSame(literal, wildcard)
        assertTrue(literal.matches("a.b"))
        assertTrue(wildcard.matches("axb"))
    }

    @Test
    fun `compileGlob reuses a compiled glob across repeated calls`() {
        val translate: (String) -> String = { raw ->
            raw.replace(".", "\\.").replace("**", ".*").replace("*", "[^/]*")
        }
        val first = CompiledRegexCache.compileGlob("reuse", "src/**/*.kt", translate)
        val second = CompiledRegexCache.compileGlob("reuse", "src/**/*.kt", translate)
        assertSame(first, second)
    }

    @Test
    fun `cached lookup avoids recompiling the regex on every call`() {
        val pattern = "class\\s+\\w+"
        val cached = CompiledRegexCache.compile(pattern)
        repeat(1_000) { cached.containsMatchIn("class Foo") }

        val recompileStart = System.nanoTime()
        repeat(10_000) { Regex(pattern).containsMatchIn("class Foo") }
        val recompileNs = System.nanoTime() - recompileStart

        val cachedStart = System.nanoTime()
        repeat(10_000) { CompiledRegexCache.compile(pattern).containsMatchIn("class Foo") }
        val cachedNs = System.nanoTime() - cachedStart

        println(
            "[PERF_BENCH] CompiledRegexCache.compile: recompile_ns=$recompileNs " +
                "cached_ns=$cachedNs speedup=${recompileNs.toDouble() / maxOf(1L, cachedNs)}x",
        )
        assertSame(cached, CompiledRegexCache.compile(pattern))
    }
}
