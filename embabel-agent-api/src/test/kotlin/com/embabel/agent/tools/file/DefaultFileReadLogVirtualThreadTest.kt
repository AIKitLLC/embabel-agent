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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DefaultFileReadLogVirtualThreadTest {

    @Test
    fun `concurrent reads on virtual threads are recorded without loss`() {
        val log = DefaultFileReadLog()
        val pathCount = 8
        val readsPerPath = 64
        val bytesPerRead = 3L
        val totalReads = pathCount * readsPerPath

        // Warm up the lock and collection paths before recording.
        repeat(16) { log.recordRead("warmup.txt", 1) }
        log.flushReads()

        val executor = Executors.newVirtualThreadPerTaskExecutor()
        try {
            val start = System.nanoTime()
            val writerTasks = (0 until pathCount).map { pathIndex ->
                executor.submit {
                    repeat(readsPerPath) {
                        log.recordRead("file-$pathIndex.txt", bytesPerRead)
                    }
                }
            }
            val readerTasks = (0 until 4).map {
                executor.submit<List<FileReads>> { log.getReads() }
            }

            writerTasks.forEach { it.get(30, TimeUnit.SECONDS) }
            readerTasks.forEach { snapshot ->
                val reads = snapshot.get(30, TimeUnit.SECONDS)
                assertEquals(reads.sortedBy { it.path }, reads)
            }
            val elapsedMs = (System.nanoTime() - start) / 1_000_000
            println(
                "[JAVA_BENCH] DefaultFileReadLog virtual threads: " +
                    "$totalReads reads across $pathCount paths in ${elapsedMs}ms",
            )
        } finally {
            executor.shutdown()
            assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS))
        }

        val recorded = log.getReads()
        assertEquals(pathCount, recorded.size)
        assertEquals(recorded.sortedBy { it.path }, recorded)
        recorded.forEach { fileReads ->
            assertEquals(readsPerPath, fileReads.count())
            assertEquals(readsPerPath * bytesPerRead, fileReads.bytesReceived)
        }
        assertEquals(totalReads, recorded.sumOf { it.count() })

        log.flushReads()
        assertTrue(log.getReads().isEmpty())
    }

    @Test
    fun `backing map is mutated under lock and flushed safely`() {
        val backing = mutableMapOf<String, FileReads>()
        val log = DefaultFileReadLog(backing)

        log.recordRead("a.txt", 10)
        log.recordRead("a.txt", 5)

        assertEquals(1, backing.size)
        assertEquals(2, backing["a.txt"]?.count())
        assertEquals(15, backing["a.txt"]?.bytesReceived)

        log.flushReads()
        assertTrue(backing.isEmpty())
    }
}
