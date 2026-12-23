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
package com.embabel.agent.api.annotation.support

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TypeSchemaExtractorCacheTest {

    data class Sample(
        val name: String,
        val age: Int,
    )

    @Test
    fun `extractSchema caches and returns stable output`() {
        val first = TypeSchemaExtractor.extractSchema(Sample::class)
        val second = TypeSchemaExtractor.extractSchema(Sample::class)

        assertSame(first, second)
        assertTrue(first.contains("name"))
        assertTrue(first.contains("age"))
    }

    @Test
    fun `extractSchema by name resolves class and caches same instance`() {
        val byClass = TypeSchemaExtractor.extractSchema(Sample::class)
        val byName = TypeSchemaExtractor.extractSchema(Sample::class.java.name)

        assertEquals(byClass, byName)
        assertSame(byClass, byName)
    }

    @Test
    fun `extractSchema returns simple name when class is unknown`() {
        assertEquals("DoesNotExist", TypeSchemaExtractor.extractSchema("com.example.DoesNotExist"))
    }
}
