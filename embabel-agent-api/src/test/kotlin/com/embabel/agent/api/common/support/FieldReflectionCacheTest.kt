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
import kotlin.test.assertEquals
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
}
