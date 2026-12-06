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
package com.embabel.agent.api.dsl

import com.embabel.agent.api.common.OperationContext
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class ParallelizationTest {

    private val context = mockk<OperationContext>()

    @Test
    fun `parallelMap should handle high concurrency workloads`() {
        val itemCount = 100
        val items = (1..itemCount).toList()
        val concurrencyLevel = 500
        val targetOverlap = 20

        val arrived = AtomicInteger(0)
        val overlapReached = CompletableDeferred<Unit>()
        val concurrentExecutions = AtomicInteger(0)
        val maxConcurrentExecutions = AtomicInteger(0)

        val results = items.parallelMap(
            context = context,
            concurrencyLevel = concurrencyLevel,
        ) { item ->
            val current = concurrentExecutions.incrementAndGet()
            maxConcurrentExecutions.getAndUpdate { prev -> maxOf(prev, current) }
            try {
                val slot = arrived.incrementAndGet()
                if (slot <= targetOverlap) {
                    if (slot == targetOverlap) {
                        overlapReached.complete(Unit)
                    }
                    withTimeout(5_000) { overlapReached.await() }
                }
                item * 2
            } finally {
                concurrentExecutions.decrementAndGet()
            }
        }

        // Verify results
        assertEquals(items.size, results.size)
        assertEquals(items.map { it * 2 }, results)

        assertTrue(
            maxConcurrentExecutions.get() >= targetOverlap,
            "Expected at least $targetOverlap concurrent executions, but got ${maxConcurrentExecutions.get()}"
        )
        assertTrue(
            maxConcurrentExecutions.get() <= concurrencyLevel,
            "Expected no more than $concurrencyLevel concurrent executions, but got ${maxConcurrentExecutions.get()}"
        )
    }

    @Test
    fun `mapAsync should handle high concurrency workloads`() = runBlocking {
        val itemCount = 1000
        val items = (1..itemCount).toList()
        val concurrencyLevel = 50

        val arrived = AtomicInteger(0)
        val fullWaveReady = CompletableDeferred<Unit>()
        val concurrentExecutions = AtomicInteger(0)
        val maxConcurrentExecutions = AtomicInteger(0)

        val results = items.mapAsync(context, concurrencyLevel = concurrencyLevel) { item ->
            val current = concurrentExecutions.incrementAndGet()
            maxConcurrentExecutions.getAndUpdate { prev -> maxOf(prev, current) }
            try {
                val slot = arrived.incrementAndGet()
                if (slot <= concurrencyLevel) {
                    if (slot == concurrencyLevel) {
                        fullWaveReady.complete(Unit)
                    }
                    withTimeout(5_000) { fullWaveReady.await() }
                }
                item * 2
            } finally {
                concurrentExecutions.decrementAndGet()
            }
        }

        // Verify results
        assertEquals(items.size, results.size)
        assertEquals(items.map { it * 2 }, results)

        // Verify concurrency was utilized up to concurrencyLevel without exceeding it
        assertEquals(
            concurrencyLevel,
            maxConcurrentExecutions.get(),
            "Expected peak concurrency to reach $concurrencyLevel"
        )
    }

    @Test
    fun `parallelMap should enforce concurrency limits under high load`() {
        val itemCount = 500
        val items = (1..itemCount).toList()
        val concurrencyLevel = 10

        val arrived = AtomicInteger(0)
        val firstBatchFull = CompletableDeferred<Unit>()
        val concurrentExecutions = AtomicInteger(0)
        val maxConcurrentExecutions = AtomicInteger(0)

        val results = items.parallelMap(
            context,
            concurrencyLevel = concurrencyLevel,
            dispatcher = Dispatchers.Default,
        ) { item ->
            val current = concurrentExecutions.incrementAndGet()
            maxConcurrentExecutions.updateAndGet { prev -> maxOf(prev, current) }
            try {
                val slot = arrived.incrementAndGet()
                if (slot <= concurrencyLevel) {
                    if (slot == concurrencyLevel) {
                        firstBatchFull.complete(Unit)
                    }
                    withTimeout(5_000) { firstBatchFull.await() }
                } else {
                    yield()
                }
                item * 2
            } finally {
                concurrentExecutions.decrementAndGet()
            }
        }

        // Verify results
        assertEquals(items.size, results.size)
        assertEquals(items.map { it * 2 }, results)

        // Verify concurrency reached the limit and never exceeded it
        assertEquals(
            concurrencyLevel,
            maxConcurrentExecutions.get(),
            "Expected max concurrency to equal $concurrencyLevel"
        )
    }

    @Test
    fun `mapAsync should maintain result order regardless of completion order`() = runBlocking {
        val items = (1..100).toList()
        val firstWaveOddRemaining = AtomicInteger(10)
        val firstWaveOddDone = CompletableDeferred<Unit>()
        val completionOrder = ConcurrentLinkedQueue<Int>()

        val results = items.mapAsync(context, concurrencyLevel = 20) { item ->
            // Hold the first 10 even items (<= 20) until the first 10 odd items complete;
            // at least 10 of 20 permits remain free so odd items can never starve.
            if (item <= 20 && item % 2 == 0) {
                withTimeout(5_000) { firstWaveOddDone.await() }
            }
            completionOrder.add(item)
            if (item <= 20 && item % 2 == 1 && firstWaveOddRemaining.decrementAndGet() == 0) {
                firstWaveOddDone.complete(Unit)
            }
            item * 2
        }

        // Verify first-wave even items completed strictly after first-wave odd items
        val completedList = completionOrder.toList()
        val lastFirstWaveOddIndex = (1..19 step 2).maxOf { completedList.indexOf(it) }
        val firstFirstWaveEvenIndex = (2..20 step 2).minOf { completedList.indexOf(it) }
        assertTrue(
            lastFirstWaveOddIndex < firstFirstWaveEvenIndex,
            "Expected odd items 1..19 to finish before even items 2..20"
        )

        // Verify results are in the original order despite out-of-order completion
        assertEquals(items.map { it * 2 }, results)
    }
}
