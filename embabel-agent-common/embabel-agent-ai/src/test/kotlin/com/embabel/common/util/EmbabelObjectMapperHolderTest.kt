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
package com.embabel.common.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * `EmbabelObjectMapperHolder.createDefault()` is called during platform wiring and in tests.
 * Building a Jackson `ObjectMapper` is expensive, so the default mapper is created once and
 * shared. These tests pin that reuse while confirming the shared mapper still behaves as before.
 */
class EmbabelObjectMapperHolderTest {

    @Test
    fun `createDefault returns a holder backed by a single shared mapper`() {
        val first = EmbabelObjectMapperHolder.createDefault()
        val second = EmbabelObjectMapperHolder.createDefault()

        assertNotNull(first.get())
        assertSame(first.get(), second.get())
    }

    @Test
    fun `createDefault reuses the same mapper under concurrent access`() {
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks = List(4) {
                Callable { EmbabelObjectMapperHolder.createDefault().get() }
            }
            val mappers = executor.invokeAll(tasks).map { it.get() }
            mappers.forEach { assertSame(mappers.first(), it) }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `shared default mapper round trips values`() {
        val mapper = EmbabelObjectMapperHolder.createDefault().get()

        val json = mapper.writeValueAsString(mapOf("name" to "embabel", "count" to 3))
        val roundTripped = mapper.readValue(json, Map::class.java)

        assertEquals("embabel", roundTripped["name"])
        assertEquals(3, roundTripped["count"])
    }

    @Test
    fun `explicitly supplied mapper is exposed unchanged`() {
        val mapper = EmbabelObjectMapperHolder.createDefault().get()
        val holder = EmbabelObjectMapperHolder(mapper)

        assertSame(mapper, holder.get())
        assertTrue(holder.toString().startsWith("EmbabelObjectMapper("))
    }
}
