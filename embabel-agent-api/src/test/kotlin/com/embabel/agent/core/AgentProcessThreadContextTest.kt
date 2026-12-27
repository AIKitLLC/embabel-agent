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
package com.embabel.agent.core

import com.embabel.agent.core.AgentProcess.Companion.withCurrent
import io.mockk.mockk
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies the named per-thread slot backing [AgentProcess.get] keeps scoping intact:
 * save/restore, nesting, exception safety, and isolation across platform and virtual threads.
 */
class AgentProcessThreadContextTest {

    private val first: AgentProcess = mockk()
    private val second: AgentProcess = mockk()

    @AfterEach
    fun clearContext() {
        AgentProcess.remove()
    }

    @Test
    fun `context is empty by default and after remove`() {
        assertNull(AgentProcess.get())

        AgentProcess.set(first)
        assertSame(first, AgentProcess.get())

        AgentProcess.remove()
        assertNull(AgentProcess.get())
    }

    @Test
    fun `withCurrent restores nested and surrounding context`() {
        assertNull(AgentProcess.get())

        first.withCurrent {
            assertSame(first, AgentProcess.get())
            second.withCurrent {
                assertSame(second, AgentProcess.get())
            }
            assertSame(first, AgentProcess.get())
        }
        assertNull(AgentProcess.get())
    }

    @Test
    fun `withCurrent restores previous value on exception`() {
        val failure = assertFailsWith<IllegalStateException> {
            first.withCurrent {
                second.withCurrent {
                    error("boom")
                }
            }
        }
        assertEquals("boom", failure.message)
        assertNull(AgentProcess.get())

        first.withCurrent {
            assertFailsWith<IllegalArgumentException> {
                second.withCurrent {
                    throw IllegalArgumentException("inner")
                }
            }
            assertSame(first, AgentProcess.get())
        }
        assertNull(AgentProcess.get())
    }

    @Test
    fun `worker threads do not inherit the parent process`() {
        val seenByWorker = AtomicReference<AgentProcess?>()
        val workerRead = CountDownLatch(1)

        val worker = first.withCurrent {
            val thread = Thread.ofVirtual()
                .name("agent-process-context-test")
                .start {
                    seenByWorker.set(AgentProcess.get())
                    workerRead.countDown()
                }
            assertTrue(workerRead.await(5, TimeUnit.SECONDS), "worker should read its slot promptly")
            assertSame(first, AgentProcess.get())
            thread
        }

        worker.join(5_000)
        assertTrue(!worker.isAlive, "worker virtual thread should have completed")
        assertNull(seenByWorker.get())
        assertNull(AgentProcess.get())
    }

    @Test
    fun `virtual threads keep independent context slots`() {
        val workers = 64
        val iterations = 100

        fun workload(): Long {
            val start = System.nanoTime()
            Executors.newVirtualThreadPerTaskExecutor().use { executor ->
                repeat(workers) { worker ->
                    executor.submit {
                        repeat(iterations) { iteration ->
                            val process = if ((worker + iteration) % 2 == 0) first else second
                            assertNull(AgentProcess.get())
                            process.withCurrent {
                                assertSame(process, AgentProcess.get())
                                if ((worker + iteration) % 3 == 0) {
                                    second.withCurrent {
                                        assertSame(second, AgentProcess.get())
                                    }
                                    assertSame(process, AgentProcess.get())
                                }
                            }
                            assertNull(AgentProcess.get())
                        }
                    }
                }
            }
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        }

        workload() // warmup
        val elapsedMs = workload()
        println(
            "[JAVA_BENCH] AgentProcess thread-local context: workers=$workers " +
                "iterations=$iterations elapsedMs=$elapsedMs",
        )
    }
}
