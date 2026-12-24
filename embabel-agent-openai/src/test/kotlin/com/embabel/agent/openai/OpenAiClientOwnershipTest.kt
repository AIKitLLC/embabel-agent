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
package com.embabel.agent.openai

import com.embabel.agent.spi.support.springai.SpringAiLlmService
import com.openai.client.OpenAIClient
import com.openai.client.OpenAIClientAsync
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.Logger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies that [OpenAiClientOwnership] keeps its single-transfer ownership contract under the
 * [java.util.concurrent.locks.ReentrantLock] that replaced `@Synchronized` method monitors, so
 * blocking client closes no longer pin virtual threads on JDK 21+.
 */
class OpenAiClientOwnershipTest {

    @Test
    fun `concurrent close calls close each client exactly once`() {
        val syncCloses = AtomicInteger()
        val asyncCloses = AtomicInteger()
        val sync = mockk<OpenAIClient> {
            every { close() } answers { syncCloses.incrementAndGet() }
        }
        val async = mockk<OpenAIClientAsync> {
            every { close() } answers { asyncCloses.incrementAndGet() }
        }
        val logger = mockk<Logger>(relaxed = true)
        val ownership = OpenAiClientOwnership(sync, async, logger)

        val threads = 16
        val ready = CountDownLatch(threads)
        val go = CountDownLatch(1)
        val done = CountDownLatch(threads)
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            repeat(threads) {
                executor.submit {
                    ready.countDown()
                    go.await()
                    try {
                        ownership.close()
                    } finally {
                        done.countDown()
                    }
                }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "virtual threads failed to start")
            go.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS), "virtual threads failed to finish")
        }

        assertTrue(syncCloses.get() == 1, "expected one sync close, got ${syncCloses.get()}")
        assertTrue(asyncCloses.get() == 1, "expected one async close, got ${asyncCloses.get()}")
        println(
            "[JAVA_BENCH] concurrent-close: virtualThreads=$threads syncClientCloses=${syncCloses.get()} " +
                "asyncClientCloses=${asyncCloses.get()}"
        )
    }

    @Test
    fun `buildChatService transfers cleanup so factory close keeps clients alive`() {
        val sync = mockk<OpenAIClient>(relaxed = true)
        val async = mockk<OpenAIClientAsync>(relaxed = true)
        val logger = mockk<Logger>(relaxed = true)
        val ownership = OpenAiClientOwnership(sync, async, logger)
        val service = mockk<SpringAiLlmService>(relaxed = true)
        val cleanupSlot = slot<Runnable>()
        every { service.registerChatModelCleanup(capture(cleanupSlot)) } answers { }

        val built = ownership.buildChatService { service }
        assertSame(service, built)

        // Ownership moved to the service, so closing the factory must leave the clients open.
        ownership.close()
        verify(exactly = 0) { sync.close() }
        verify(exactly = 0) { async.close() }

        val cleanup = cleanupSlot.captured
        assertNotNull(cleanup)
        cleanup.run()
        verify(exactly = 1) { sync.close() }
        verify(exactly = 1) { async.close() }
    }

    @Test
    fun `failed build closes clients once and rejects later builds`() {
        val sync = mockk<OpenAIClient>(relaxed = true)
        val async = mockk<OpenAIClientAsync>(relaxed = true)
        val logger = mockk<Logger>(relaxed = true)
        val ownership = OpenAiClientOwnership(sync, async, logger)

        assertThrows(IllegalStateException::class.java) {
            ownership.buildChatService { throw IllegalStateException("boom") }
        }
        verify(exactly = 1) { sync.close() }
        verify(exactly = 1) { async.close() }

        assertThrows(IllegalStateException::class.java) {
            ownership.buildChatService { mockk<SpringAiLlmService>(relaxed = true) }
        }
    }
}
