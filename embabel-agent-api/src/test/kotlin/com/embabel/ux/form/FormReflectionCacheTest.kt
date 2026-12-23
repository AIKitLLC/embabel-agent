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
package com.embabel.ux.form

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

data class ReflectionCacheSample(
    @property:FormField("first-id")
    @property:Text("First Name")
    val firstName: String,

    val age: Int,
)

/**
 * Verifies that the form reflection metadata (member properties, declaration order,
 * generated controls) is computed once per class and reused, so repeated form
 * generation and binding hit cached metadata instead of re-running reflection.
 */
@DisplayName("Shared reflection metadata cache for forms")
class FormReflectionCacheTest {

    private fun submission(): FormSubmissionResult = FormSubmissionResult(
        submission = FormSubmission(
            formId = "reflection-test-form",
            values = mapOf(
                "first-id" to "Alice",
                "age" to 30,
            ),
        ),
        values = mapOf(
            "first-id" to ControlValue.TextValue("Alice"),
            "age" to ControlValue.NumberValue(30.0),
        ),
    )

    @Test
    @DisplayName("Property ordering metadata is resolved once per class and reused")
    fun propertyOrderingMetadataIsCached() {
        val first = getPropertiesInDeclarationOrder(ReflectionCacheSample::class)
        val second = getPropertiesInDeclarationOrder(ReflectionCacheSample::class)

        assertEquals(listOf("firstName", "age"), first.map { it.name })
        assertSame(first, second)
    }

    @Test
    @DisplayName("Repeated form generation reuses cached immutable controls")
    fun generatedControlsAreReused() {
        val first = SimpleFormGenerator.generateForm(ReflectionCacheSample::class, "Cached Form")
        val second = SimpleFormGenerator.generateForm(ReflectionCacheSample::class, "Cached Form")

        val firstFieldControls = first.controls.dropLast(1)
        val secondFieldControls = second.controls.dropLast(1)
        assertEquals(2, firstFieldControls.size)
        assertTrue(firstFieldControls[0] is TextField)
        assertEquals("first-id", firstFieldControls[0].id)
        assertEquals("First Name", (firstFieldControls[0] as TextField).label)
        assertSame(firstFieldControls[0], secondFieldControls[0])
        assertSame(firstFieldControls[1], secondFieldControls[1])
    }

    @Test
    @DisplayName("Repeated binding uses cached member properties and stays deterministic")
    fun repeatedBindingStaysDeterministic() {
        val first: ReflectionCacheSample = submission().bindTo()
        val second: ReflectionCacheSample = submission().bindTo()

        assertEquals("Alice", first.firstName)
        assertEquals(30, first.age)
        assertEquals(first, second)
    }
}
