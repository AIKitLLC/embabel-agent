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
package com.embabel.agent.api.tool

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies that the reflection driven schema hot paths cache their derived, immutable
 * metadata instead of recomputing it on every access.
 */
class ToolHotPathCachingTest {

    @Suppress("unused")
    private class Sample {
        fun greet(name: String): String = name
    }

    private fun greetMethod() =
        Sample::class.java.getDeclaredMethod("greet", String::class.java)

    @Test
    fun `method input schema caches generated json schema`() {
        val schema = MethodInputSchema.fromMethod(greetMethod())

        val first = schema.toJsonSchema()
        val second = schema.toJsonSchema()

        assertSame(first, second)
        assertTrue(first.contains("\"type\":\"object\""))
        assertTrue(first.contains("properties"))
    }

    @Test
    fun `method input schema caches mapped parameter list`() {
        val schema = MethodInputSchema.fromMethod(greetMethod())

        val first = schema.parameters
        val second = schema.parameters

        assertSame(first, second)
        assertEquals(1, first.size)
        assertEquals(Tool.ParameterType.STRING, first[0].type)
        assertTrue(first[0].name.isNotEmpty())
    }
}
