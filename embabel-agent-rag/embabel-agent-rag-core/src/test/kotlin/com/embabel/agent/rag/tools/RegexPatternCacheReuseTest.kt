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
package com.embabel.agent.rag.tools

import com.embabel.agent.rag.model.Chunk
import com.embabel.agent.rag.service.*
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Verifies the hot path of [RegexSearchTools]: a user-supplied pattern is compiled
 * exactly once and the resulting immutable, thread-safe [Regex] is reused by every
 * subsequent search with that pattern. Repeated LLM tool invocations therefore do a
 * single lock-free cache lookup instead of recompiling the pattern each call.
 */
class RegexPatternCacheReuseTest {

    private val hotPattern = "E\\d{3}"

    private fun capturingTools(captured: MutableCollection<Regex>): RegexSearchTools {
        val regexSearch = mockk<RegexSearchOperations>()
        every {
            regexSearch.regexSearch(any<Regex>(), any(), Chunk::class.java)
        } answers {
            captured.add(firstArg<Regex>())
            emptyList()
        }
        return RegexSearchTools(regexSearch)
    }

    @Test
    fun `repeated identical patterns reuse a single compiled Regex`() {
        val captured = mutableListOf<Regex>()
        val tools = capturingTools(captured)

        tools.regexSearch(hotPattern, 5)
        tools.regexSearch(hotPattern, 5)
        tools.regexSearch(hotPattern, 10)

        assertEquals(3, captured.size)
        assertSame(captured[0], captured[1])
        assertSame(captured[0], captured[2])
        assertEquals(hotPattern, captured[0].pattern)
    }

    @Test
    fun `distinct patterns compile to distinct Regex instances`() {
        val captured = mutableListOf<Regex>()
        val tools = capturingTools(captured)

        tools.regexSearch("E\\d{3}", 5)
        tools.regexSearch("E\\d{4}", 5)
        tools.regexSearch("E\\d{3}", 5)

        assertEquals(3, captured.size)
        assertEquals("E\\d{3}", captured[0].pattern)
        assertEquals("E\\d{4}", captured[1].pattern)
        assertSame(captured[0], captured[2])
    }

    @Test
    fun `hot pattern is compiled once under concurrent tool invocations`() {
        val captured = ConcurrentLinkedQueue<Regex>()
        val tools = capturingTools(captured)
        val threads = 4
        val searchesPerThread = 16
        val pool = Executors.newVirtualThreadPerTaskExecutor()
        val startGate = CountDownLatch(1)

        try {
            val futures = (0 until threads).map {
                pool.submit {
                    startGate.await()
                    repeat(searchesPerThread) { tools.regexSearch(hotPattern, 5) }
                }
            }
            startGate.countDown()
            futures.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(threads * searchesPerThread, captured.size)
        val first = captured.first()
        assertTrue(
            captured.all { it === first },
            "every concurrent lookup of a hot pattern must reuse one compiled Regex",
        )
    }

    @Test
    fun `virtual threads contending on cold compiles compile each distinct pattern once`() {
        val captured = ConcurrentLinkedQueue<Regex>()
        val tools = capturingTools(captured)
        val patterns = (0 until 32).map { "E\\d{$it}" }
        val threads = 32
        val searchesPerThread = 8
        val startGate = CountDownLatch(1)
        val executor = Executors.newVirtualThreadPerTaskExecutor()

        try {
            val futures = (0 until threads).map { i ->
                executor.submit {
                    startGate.await()
                    val pattern = patterns[i % patterns.size]
                    repeat(searchesPerThread) { tools.regexSearch(pattern, 5) }
                }
            }
            startGate.countDown()
            futures.forEach { it.get(60, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        assertEquals(threads * searchesPerThread, captured.size)
        val byPattern = captured.groupBy { it.pattern }
        assertEquals(patterns.size, byPattern.size)
        byPattern.forEach { (pattern, compiled) ->
            assertTrue(
                compiled.all { it === compiled.first() },
                "pattern $pattern must be compiled exactly once across contending virtual threads",
            )
        }
        println(
            "[JAVA_BENCH] regex-cache cold-compile: $threads virtual threads, " +
                "${byPattern.size} distinct patterns compiled once each, ${captured.size} lookups",
        )
    }

    @Test
    fun `invalid pattern surfaces a pattern syntax error and is not cached`() {
        val captured = mutableListOf<Regex>()
        val tools = capturingTools(captured)

        assertThrows(IllegalArgumentException::class.java) {
            tools.regexSearch("[unclosed", 5)
            Unit
        }
        assertEquals(0, captured.size)
    }
}
