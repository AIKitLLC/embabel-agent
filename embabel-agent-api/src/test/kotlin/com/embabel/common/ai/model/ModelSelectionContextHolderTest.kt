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
package com.embabel.common.ai.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Verifies the named thread-local holding [ModelSelectionContext] preserves scoping semantics
 * (restore nested values, remove the slot when no outer value existed) and stays isolated
 * across pooled and virtual threads.
 */
@Timeout(30)
class ModelSelectionContextHolderTest {

    private val userContext = ModelSelectionContext(
        userId = "ben",
        credential = ProviderCredential("anthropic", "sk-test"),
    )

    @Test
    fun `defaults to EMPTY when nothing is set`() {
        assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())
    }

    @Test
    fun `with installs the context and restores the previous value on exit`() {
        assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())

        val result = ModelSelectionContextHolder.with(userContext) {
            assertEquals(userContext, ModelSelectionContextHolder.get())
            val innerResult = ModelSelectionContextHolder.with(ModelSelectionContext(userId = "inner")) {
                assertEquals("inner", ModelSelectionContextHolder.get().userId)
                "inner-result"
            }
            assertEquals("inner-result", innerResult)
            assertEquals(userContext, ModelSelectionContextHolder.get())
            "outer-result"
        }

        assertEquals("outer-result", result)
        assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())
    }

    @Test
    fun `with removes the slot and restores outer context when the block throws`() {
        val thrown = runCatching {
            ModelSelectionContextHolder.with(userContext) {
                throw IllegalStateException("boom")
            }
        }

        assertEquals("boom", thrown.exceptionOrNull()?.message)
        assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())

        val nestedThrown = runCatching {
            ModelSelectionContextHolder.with(userContext) {
                ModelSelectionContextHolder.with(ModelSelectionContext(userId = "inner")) {
                    throw IllegalStateException("inner-boom")
                }
            }
        }

        assertEquals("inner-boom", nestedThrown.exceptionOrNull()?.message)
        assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())
    }

    @Test
    fun `the slot is isolated and cleared across pooled threads`() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = ModelSelectionContextHolder.with(userContext) {
                executor.submit<String?> { ModelSelectionContextHolder.get().userId }.get(5, TimeUnit.SECONDS)
            }
            assertNull(first, "raw pooled threads do not inherit a caller's scoped context")

            val second = executor.submit<ModelSelectionContext> {
                ModelSelectionContextHolder.with(userContext) {
                    ModelSelectionContextHolder.get()
                }
            }.get(5, TimeUnit.SECONDS)
            assertEquals(userContext, second)

            val third = executor.submit<ModelSelectionContext> {
                ModelSelectionContextHolder.get()
            }.get(5, TimeUnit.SECONDS)
            assertEquals(ModelSelectionContext.EMPTY, third, "a pooled thread retains no value after the scope exits")
        } finally {
            executor.shutdown()
            executor.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `virtual threads start empty and clear their own scoped value`() {
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        try {
            ModelSelectionContextHolder.with(userContext) {
                val seen = executor.submit<ModelSelectionContext> {
                    ModelSelectionContextHolder.get()
                }.get(5, TimeUnit.SECONDS)
                assertEquals(ModelSelectionContext.EMPTY, seen, "virtual thread must not inherit caller context")

                val scoped = executor.submit<ModelSelectionContext> {
                    val installed = ModelSelectionContextHolder.with(userContext) {
                        ModelSelectionContextHolder.get()
                    }
                    assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())
                    installed
                }.get(5, TimeUnit.SECONDS)
                assertEquals(userContext, scoped)

                assertEquals(userContext, ModelSelectionContextHolder.get(), "caller context must be preserved")
            }
        } finally {
            executor.shutdown()
            executor.awaitTermination(5, TimeUnit.SECONDS)
        }

        assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())
        assertNotEquals(userContext, ModelSelectionContextHolder.get())
    }

    @Test
    fun `repeated scoping leaves no retained thread-local value`() {
        val iterations = 10_000
        val started = System.nanoTime()
        repeat(iterations) { index ->
            ModelSelectionContextHolder.with(ModelSelectionContext(userId = "user-$index")) {
                assertEquals("user-$index", ModelSelectionContextHolder.get().userId)
            }
            assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())
        }
        val elapsedNanos = System.nanoTime() - started
        println("[JAVA_BENCH] ModelSelectionContextHolder.with: iterations=$iterations elapsedNanos=$elapsedNanos")
        assertEquals(ModelSelectionContext.EMPTY, ModelSelectionContextHolder.get())
    }
}
