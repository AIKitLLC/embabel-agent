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
package com.embabel.agent.api.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Field
import java.lang.reflect.Modifier

class SomeOfEligibleFieldsTest {

    class SampleSomeOf(
        val name: String,
        val count: Int,
    ) : SomeOf {

        companion object {
            @JvmField
            val SHARED_NAME: String = "shared"
        }
    }

    class EmptySomeOf : SomeOf

    private fun referenceEligibleFields(outputClass: Class<*>): Set<Field> =
        outputClass.declaredFields
            .filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
            .toSet()

    @Test
    fun `eligible fields are the non-static declared fields in declaration order`() {
        val fields = SomeOf.eligibleFields(SampleSomeOf::class.java)
        assertEquals(listOf("name", "count"), fields.map { it.name })
    }

    @Test
    fun `eligible fields exclude static and synthetic fields`() {
        val fields = SomeOf.eligibleFields(SampleSomeOf::class.java)
        for (field in fields) {
            assertFalse(field.isSynthetic, "Synthetic field leaked: ${field.name}")
            assertFalse(Modifier.isStatic(field.modifiers), "Static field leaked: ${field.name}")
        }
        assertFalse(fields.any { it.name == "SHARED_NAME" })
    }

    @Test
    fun `eligible fields are empty for a type without instance fields`() {
        assertTrue(SomeOf.eligibleFields(EmptySomeOf::class.java).isEmpty())
    }

    @Test
    fun `eligible fields match the reference reflection result`() {
        assertEquals(
            referenceEligibleFields(SampleSomeOf::class.java),
            SomeOf.eligibleFields(SampleSomeOf::class.java),
        )
        assertEquals(
            referenceEligibleFields(EmptySomeOf::class.java),
            SomeOf.eligibleFields(EmptySomeOf::class.java),
        )
    }

    @Test
    fun `eligible fields are cached per class`() {
        val first = SomeOf.eligibleFields(SampleSomeOf::class.java)
        val second = SomeOf.eligibleFields(SampleSomeOf::class.java)
        assertSame(first, second)
    }

    @Test
    fun `cached eligible field lookup benchmarks against repeated reflection`() {
        val clazz = SampleSomeOf::class.java
        repeat(20_000) {
            referenceEligibleFields(clazz)
            SomeOf.eligibleFields(clazz)
        }

        val iterations = 200_000

        val beforeStart = System.nanoTime()
        repeat(iterations) { referenceEligibleFields(clazz) }
        val beforeNs = System.nanoTime() - beforeStart

        val afterStart = System.nanoTime()
        repeat(iterations) { SomeOf.eligibleFields(clazz) }
        val afterNs = System.nanoTime() - afterStart

        val speedup = if (afterNs <= 0L) Double.MAX_VALUE else beforeNs.toDouble() / afterNs.toDouble()
        println(
            "[PERF_BENCH] SomeOf.eligibleFields: before_ns=$beforeNs after_ns=$afterNs " +
                "speedup=${String.format(java.util.Locale.ROOT, "%.2f", speedup)}x",
        )

        assertEquals(
            referenceEligibleFields(clazz),
            SomeOf.eligibleFields(clazz),
        )
    }
}
