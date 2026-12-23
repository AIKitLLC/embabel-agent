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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

data class MetadataCacheUser(
    @property:FormField("name-id")
    val name: String,

    @property:FormField("age-id")
    val age: Int,

    @property:FormField("bio-id")
    val bio: String? = null,
)

data class MetadataCacheOtherUser(
    @property:FormField("name-id")
    val name: String,
)

/**
 * Non-data class, so binding goes through the Java reflection path and the cached
 * Java constructor plan rather than the Kotlin primary-constructor plan.
 */
class MetadataCachePlainClass(
    @FormField("name-id")
    val name: String,

    @FormField("age-id")
    val age: Int,
)

@DisplayName("Cached reflection metadata behavior")
class FormMetadataCacheTest {

    private fun submission(): FormSubmissionResult = FormSubmissionResult(
        submission = FormSubmission(
            formId = "test-form",
            values = mapOf(
                "name-id" to "Alice",
                "age-id" to 30,
            ),
        ),
        values = mapOf(
            "name-id" to ControlValue.TextValue("Alice"),
            "age-id" to ControlValue.NumberValue(30.0),
        ),
    )

    @Test
    @DisplayName("Repeated binding reuses cached metadata and stays deterministic")
    fun repeatedBindingIsDeterministic() {
        val first: MetadataCacheUser = submission().bindTo()
        val second: MetadataCacheUser = submission().bindTo()

        assertEquals("Alice", first.name)
        assertEquals(30, first.age)
        assertEquals(null, first.bio)
        assertEquals(first, second)
    }

    @Test
    @DisplayName("Cached metadata is not shared between unrelated classes")
    fun cachedMetadataIsIsolatedPerClass() {
        val other: MetadataCacheOtherUser = submission().bindTo()
        assertEquals("Alice", other.name)

        val user: MetadataCacheUser = submission().bindTo()
        assertEquals("Alice", user.name)
        assertEquals(30, user.age)
    }

    @Test
    @DisplayName("Repeated binding of a non-data class reuses the cached constructor plan and stays deterministic")
    fun repeatedNonDataClassBindingIsDeterministic() {
        val first: MetadataCachePlainClass = submission().bindTo()
        val second: MetadataCachePlainClass = submission().bindTo()

        assertEquals("Alice", first.name)
        assertEquals(30, first.age)
        assertEquals(first.name, second.name)
        assertEquals(first.age, second.age)
    }

    @Test
    @DisplayName("Repeated form generation produces identical non-random controls")
    fun repeatedFormGenerationIsDeterministic() {
        val first = SimpleFormGenerator.generateForm<MetadataCacheUser>("Test Form")
        val second = SimpleFormGenerator.generateForm<MetadataCacheUser>("Test Form")

        assertEquals("Test Form", first.title)
        assertEquals(first.controls.size, second.controls.size)

        // Last control is the submit button with a random id; compare the field controls only.
        val firstFieldControls = first.controls.dropLast(1)
        val secondFieldControls = second.controls.dropLast(1)
        assertEquals(
            firstFieldControls.map { it.toString() },
            secondFieldControls.map { it.toString() },
        )
        assertEquals(3, firstFieldControls.size)
        assertTrue(firstFieldControls[0] is TextField)
    }

    @Test
    @DisplayName("Property ordering metadata is reused and stable")
    fun propertyOrderingMetadataIsStable() {
        val first = getPropertiesInDeclarationOrder(MetadataCacheUser::class)
        val second = getPropertiesInDeclarationOrder(MetadataCacheUser::class)

        assertEquals(listOf("name", "age", "bio"), first.map { it.name })
        assertEquals(first, second)
    }
}
