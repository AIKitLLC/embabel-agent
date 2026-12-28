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
package com.embabel.agent.support

import com.embabel.agent.core.Blackboard
import com.embabel.agent.core.support.InMemoryBlackboard
import com.embabel.agent.core.support.InternalAgentStateApi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tests for InMemoryBlackboard implementation.
 */
class InMemoryBlackboardTest : AbstractBlackboardTest() {

    override fun createBlackboard(): Blackboard {
        return InMemoryBlackboard()
    }

    @Test
    @OptIn(InternalAgentStateApi::class)
    fun `spawn preserves hidden objects independently`() {
        val blackboard = createBlackboard() as InMemoryBlackboard
        val hidden = Dog("hidden")
        val visible = Dog("visible")
        blackboard["hidden"] = hidden
        blackboard["visible"] = visible
        blackboard.hide(hidden)

        val child = blackboard.spawn() as InMemoryBlackboard

        // The child has the same hidden objects as the parent
        assertEquals(blackboard.internalState().hiddenEntries, child.internalState().hiddenEntries)
        // The hidden object can't be found by name on the child
        assertNull(child["hidden"])
        // The child's objects only include the visible one
        assertEquals(listOf(visible), child.objects)

        child.hide(visible)
        // After hiding on the child, the child has no visible objects
        assertEquals(emptyList<Any>(), child.objects)
        // The parent still lists the object hidden on the child
        assertEquals(listOf(visible), blackboard.objects)
        // The parent can still find that object by name
        assertEquals(visible, blackboard["visible"])
    }

    @Nested
    inner class ConcurrencyTests {

        @Test
        fun `getOrPut invokes creator once and returns the same instance under contention`() {
            val blackboard = InMemoryBlackboard()
            val threadCount = 8
            val executor = Executors.newFixedThreadPool(threadCount)
            val ready = CountDownLatch(threadCount)
            val start = CountDownLatch(1)
            val creatorCalls = AtomicInteger(0)

            try {
                val futures = (1..threadCount).map { workerIdx ->
                    executor.submit(Callable {
                        ready.countDown()
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        blackboard.getOrPut("shared-key") {
                            creatorCalls.incrementAndGet()
                            Dog("created-$workerIdx")
                        }
                    })
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS))
                start.countDown()

                val results = futures.map { it.get(5, TimeUnit.SECONDS) }
                assertEquals(1, creatorCalls.get(), "creator should run exactly once for a missing key")
                val first = results.first()
                results.forEach { assertSame(first, it) }
            } finally {
                executor.shutdownNow()
            }
        }

        @Test
        @OptIn(InternalAgentStateApi::class)
        fun `concurrent bind hide clear spawn objects and internalState never throw`() {
            val blackboard = InMemoryBlackboard()
            val workerCount = 6
            val iterations = 400
            val executor = Executors.newFixedThreadPool(workerCount)
            val start = CountDownLatch(1)

            try {
                val tasks = listOf(
                    Callable {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) { i ->
                            val dog = Dog("w1-$i")
                            blackboard.bind("k-$i", dog)
                            if (i % 3 == 0) blackboard.hide(dog)
                        }
                    },
                    Callable {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) { i ->
                            blackboard.bindProtected("p-${i % 10}", Dog("prot-$i"))
                        }
                    },
                    Callable {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) {
                            blackboard.spawn()
                        }
                    },
                    Callable {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) {
                            blackboard.objects
                        }
                    },
                    Callable {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) {
                            blackboard.internalState()
                        }
                    },
                    Callable {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations / 4) {
                            blackboard.clear()
                        }
                    },
                )
                val futures = tasks.map { executor.submit(it) }
                start.countDown()
                futures.forEach { it.get(15, TimeUnit.SECONDS) }
            } finally {
                executor.shutdownNow()
            }
        }

        @Test
        @OptIn(InternalAgentStateApi::class)
        fun `snapshots do not throw NoSuchElementException when size oscillates between 1 and 0`() {
            val blackboard = InMemoryBlackboard()
            val workerCount = 3
            val iterations = 20_000
            val executor = Executors.newFixedThreadPool(workerCount)
            val ready = CountDownLatch(workerCount)
            val start = CountDownLatch(1)

            try {
                val futures = listOf(
                    executor.submit(Callable {
                        ready.countDown()
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) { i ->
                            val dog = Dog("osc-$i")
                            blackboard.bind("single", dog)
                            blackboard.hide(dog)
                            blackboard.clear()
                        }
                    }),
                    executor.submit(Callable {
                        ready.countDown()
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) {
                            blackboard.spawn()
                            blackboard.internalState()
                        }
                    }),
                    executor.submit(Callable {
                        ready.countDown()
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) {
                            blackboard.expressionEvaluationModel()
                            blackboard.infoString(verbose = false)
                        }
                    }),
                )
                assertTrue(ready.await(5, TimeUnit.SECONDS))
                start.countDown()
                futures.forEach { it.get(15, TimeUnit.SECONDS) }
            } finally {
                executor.shutdownNow()
            }
        }

        @Test
        @OptIn(InternalAgentStateApi::class)
        fun `virtual thread concurrency exercises lock guarded snapshots without pinning`() {
            val blackboard = InMemoryBlackboard()
            val workerCount = 8
            val iterations = 500
            val start = CountDownLatch(1)
            val executor = Executors.newVirtualThreadPerTaskExecutor()

            try {
                val futures = (0 until workerCount).map { worker ->
                    executor.submit(Callable {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        repeat(iterations) { i ->
                            when (worker % 4) {
                                0 -> blackboard.bind("k-$worker-$i", Dog("vt-$worker-$i"))
                                1 -> blackboard.objects
                                2 -> blackboard.spawn().objects
                                else -> {
                                    blackboard.internalState()
                                    blackboard.infoString(verbose = false)
                                }
                            }
                        }
                        Unit
                    })
                }
                start.countDown()
                futures.forEach { it.get(30, TimeUnit.SECONDS) }

                val bound = blackboard.objects.count { it is Dog }
                assertTrue(bound > 0, "expected bound objects after concurrent virtual thread writes")
                println(
                    "[JAVA_BENCH] InMemoryBlackboard virtual-thread stress: workers=$workerCount " +
                        "iterations=$iterations boundObjects=$bound",
                )
            } finally {
                executor.shutdownNow()
            }
        }
    }
}

interface Organism {
}

open class Animal(
    val name: String,
) : Organism

class Dog(name: String) : Animal(name) {
    override fun toString(): String {
        return "Dog(name='$name')"
    }
}
