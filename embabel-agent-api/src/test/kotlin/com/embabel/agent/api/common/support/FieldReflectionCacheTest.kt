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
package com.embabel.agent.api.common.support

import com.embabel.agent.api.common.Aggregation
import com.embabel.agent.core.IoBinding
import org.junit.jupiter.api.Test
import java.lang.reflect.Field
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

private data class SampleAggregation(
    val dog: String,
    val person: Int,
) : Aggregation

private class WithStaticAndInstanceField {
    val instanceField: String = "value"

    companion object {
        @JvmField
        val staticField: String = "static"
    }
}

class FieldReflectionCacheTest {

    @Test
    fun `expandInputBindings decomposes aggregation fields in declaration order`() {
        val bindings = expandInputBindings(IoBinding.DEFAULT_BINDING, SampleAggregation::class.java)
        assertEquals(
            listOf("${IoBinding.DEFAULT_BINDING}:java.lang.String", "${IoBinding.DEFAULT_BINDING}:int"),
            bindings.map { it.value },
            "Aggregation fields must be decomposed in declaration order",
        )
    }

    @Test
    fun `expandInputBindings reuses cached aggregation bindings across calls`() {
        val first = expandInputBindings(IoBinding.DEFAULT_BINDING, SampleAggregation::class.java)
        val second = expandInputBindings(IoBinding.DEFAULT_BINDING, SampleAggregation::class.java)
        assertSame(first, second, "Repeated expansion must reuse the cached binding set")
    }

    @Test
    fun `expandInputBindings handles unit and simple input classes`() {
        assertEquals(
            emptySet(),
            expandInputBindings(IoBinding.DEFAULT_BINDING, Unit::class.java),
            "Unit inputs bind nothing",
        )
        assertEquals(
            setOf(IoBinding("customVar", String::class.java.name)),
            expandInputBindings("customVar", String::class.java),
            "Non-aggregation inputs bind to themselves",
        )
    }

    @Test
    fun `cached reflection metadata is reused and filters non bindable fields`() {
        val names = FieldReflectionCache.declaredFieldNames(SampleAggregation::class.java)
        assertEquals(linkedSetOf("dog", "person"), names)
        assertSame(
            names,
            FieldReflectionCache.declaredFieldNames(SampleAggregation::class.java),
            "Declared field names must be cached per class",
        )

        val bindable = FieldReflectionCache.bindableFields(WithStaticAndInstanceField::class.java)
        assertSame(
            bindable,
            FieldReflectionCache.bindableFields(WithStaticAndInstanceField::class.java),
            "Bindable fields must be cached per class",
        )
        val bindableNames = bindable.map { it.name }
        assertTrue("instanceField" in bindableNames, "Instance field must remain bindable")
        assertFalse("staticField" in bindableNames, "Static field must not be bindable")
        assertTrue(bindable.all { it.isAccessible }, "Bindable fields must be made accessible")
    }

    @Test
    fun `declared field names preserve declaration order and cover static fields`() {
        assertEquals(
            listOf("dog", "person"),
            FieldReflectionCache.declaredFieldNames(SampleAggregation::class.java).toList(),
            "Declared field names must be reported in declaration order",
        )
        val names = FieldReflectionCache.declaredFieldNames(WithStaticAndInstanceField::class.java)
        assertTrue("instanceField" in names, "Instance field must be reported")
        assertTrue("staticField" in names, "Static field must be reported as a declared field")
    }

    @Test
    fun `eligible fields are an immutable cached snapshot`() {
        val eligible = FieldReflectionCache.eligibleFields(SampleAggregation::class.java)
        assertSame(
            eligible,
            FieldReflectionCache.eligibleFields(SampleAggregation::class.java),
            "Eligible fields must be cached per class",
        )
        assertEquals(setOf("dog", "person"), eligible.map { it.name }.toSet())
        assertFailsWith<UnsupportedOperationException>(
            "Eligible fields must be an immutable snapshot safe to share between threads",
        ) {
            (eligible as MutableSet<Field>).clear()
        }
    }

    @Test
    fun `cached field metadata lookups stay cheap across repeated calls`() {
        val clazz = SampleAggregation::class.java
        // Warmup so the caches are populated before measuring
        repeat(10_000) {
            FieldReflectionCache.bindableFields(clazz)
            FieldReflectionCache.declaredFieldNames(clazz)
            FieldReflectionCache.eligibleFields(clazz)
            FieldReflectionCache.aggregationInputBindings(clazz)
        }
        val iterations = 100_000
        var sink = 0
        val start = System.nanoTime()
        for (i in 0 until iterations) {
            sink += FieldReflectionCache.bindableFields(clazz).size
            sink += FieldReflectionCache.declaredFieldNames(clazz).size
            sink += FieldReflectionCache.eligibleFields(clazz).size
            sink += FieldReflectionCache.aggregationInputBindings(clazz).size
        }
        val elapsed = System.nanoTime() - start
        assertTrue(sink > 0, "Cached metadata must be non-empty")
        println(
            "[PERF_BENCH] FieldReflectionCache.cachedLookup: iterations=$iterations " +
                "total_ns=$elapsed ns_per_lookup=${elapsed / (iterations * 4)}",
        )
    }
}
