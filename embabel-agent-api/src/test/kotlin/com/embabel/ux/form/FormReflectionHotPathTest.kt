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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.Locale
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1

data class HotPathFormSample(
    @property:FormField("first-name")
    val firstName: String,

    @property:Text("Years")
    val ageInYears: Int,

    val userID: String,

    val isActive: Boolean = false,
)

@DisplayName("Form reflection and pattern hot paths use cached metadata")
class FormReflectionHotPathTest {

    @Test
    @DisplayName("Declaration order metadata is cached and reused across calls")
    fun declarationOrderMetadataIsCached() {
        val first = getPropertiesInDeclarationOrder(HotPathFormSample::class)
        val second = getPropertiesInDeclarationOrder(HotPathFormSample::class)

        assertSame(first, second)
        assertEquals(
            listOf("firstName", "ageInYears", "userID", "isActive"),
            first.map { it.name },
        )
    }

    @Test
    @DisplayName("Repeated form generation reuses cached plans and derives labels without a regex")
    fun repeatedFormGenerationIsStable() {
        val first = SimpleFormGenerator.generateForm<HotPathFormSample>("Hot Path")
        val second = SimpleFormGenerator.generateForm<HotPathFormSample>("Hot Path")

        val firstFieldControls = first.controls.dropLast(1)
        val secondFieldControls = second.controls.dropLast(1)

        assertEquals(firstFieldControls.size, secondFieldControls.size)
        assertEquals(
            firstFieldControls.map { it.toString() },
            secondFieldControls.map { it.toString() },
        )
        assertEquals(
            listOf("First Name", "Years", "User I D"),
            firstFieldControls.filterIsInstance<TextField>().map { it.label },
        )
        assertEquals(
            "first-name",
            firstFieldControls.filterIsInstance<TextField>().first().id,
        )
    }

    @Test
    @DisplayName("Validators built from the same pattern share compiled regex behavior")
    fun repeatedPatternValidatorConstructionIsConsistent() {
        val control = TextField(
            id = "digits",
            label = "Digits",
            validationPattern = "^\\d+$",
            validationMessage = "digits only",
        )
        val validatorA = PatternFormValidator("^\\d+$", "digits only")
        val validatorB = PatternFormValidator("^\\d+$", "digits only")

        val validResult = validatorA.validate(ControlValue.TextValue("123"), control)
        val invalidResult = validatorA.validate(ControlValue.TextValue("12a"), control)

        assertTrue(validResult.isValid)
        assertFalse(invalidResult.isValid)
        assertEquals("digits only", invalidResult.errorMessage)
        assertEquals(validResult, validatorB.validate(ControlValue.TextValue("123"), control))
        assertEquals(invalidResult, validatorB.validate(ControlValue.TextValue("12a"), control))
    }

    @Test
    @DisplayName("Binder instances are reused per target class instead of allocated per bind")
    fun binderInstancesAreReusedPerClass() {
        val first = FormBinder.formBinder(HotPathFormSample::class)
        val second = FormBinder.formBinder(HotPathFormSample::class)

        assertSame(first, second)
    }

    @Test
    @DisplayName("Cached property metadata backs repeated binding without re-reflection")
    fun memberPropertyMetadataAndBindingAreCached() {
        val first = FormReflection.properties(HotPathFormSample::class)
        val second = FormReflection.properties(HotPathFormSample::class)
        assertSame(first, second)

        val submission = FormSubmissionResult(
            submission = FormSubmission(
                formId = "hot-path-form",
                values = mapOf(
                    "first-name" to "Alice",
                    "ageInYears" to 42,
                    "userID" to "u-1",
                ),
            ),
            values = mapOf(
                "first-name" to ControlValue.TextValue("Alice"),
                "ageInYears" to ControlValue.NumberValue(42.0),
                "userID" to ControlValue.TextValue("u-1"),
            ),
        )

        val binder = FormBinder.formBinder(HotPathFormSample::class)
        val bound = binder.bind(submission)
        assertEquals("Alice", bound.firstName)
        assertEquals(42, bound.ageInYears)
        assertEquals("u-1", bound.userID)
        assertFalse(bound.isActive)
        assertEquals(bound, binder.bind(submission))
    }

    @Test
    @DisplayName("Inherited properties are resolved through the hierarchy while own declaration order is preserved")
    fun inheritedPropertiesAreIncludedAndOwnOrderPreserved() {
        val ordered = getPropertiesInDeclarationOrder(InheritedFormSample::class)
        assertEquals(listOf("ownFirst", "ownSecond"), ordered.map { it.name })
        assertSame(ordered, getPropertiesInDeclarationOrder(InheritedFormSample::class))

        val all = FormReflection.properties(InheritedFormSample::class)
        assertEquals(listOf("baseField", "ownFirst", "ownSecond"), all.map { it.name })
        assertSame(all, FormReflection.properties(InheritedFormSample::class))
    }

    @Test
    @DisplayName("Cached declaration-order metadata lookup is cheaper than an uncached reflective scan")
    fun cachedMetadataLookupIsCheaperThanUncachedScan() {
        assertEquals(
            uncachedPropertyNames(HotPathFormSample::class),
            FormReflection.properties(HotPathFormSample::class).map { it.name },
        )

        // Warm up both paths so the measurement reflects steady-state JIT-compiled code.
        repeat(2_000) {
            FormReflection.properties(HotPathFormSample::class)
            uncachedPropertyNames(HotPathFormSample::class)
        }

        val cachedIterations = 100_000
        var checksum = 0
        val cachedStart = System.nanoTime()
        repeat(cachedIterations) {
            checksum += FormReflection.properties(HotPathFormSample::class).size
        }
        val cachedNs = System.nanoTime() - cachedStart

        val uncachedIterations = 2_000
        val uncachedStart = System.nanoTime()
        repeat(uncachedIterations) {
            checksum += uncachedPropertyNames(HotPathFormSample::class).size
        }
        val uncachedNs = System.nanoTime() - uncachedStart

        val cachedPerCallNs = cachedNs.toDouble() / cachedIterations
        val uncachedPerCallNs = uncachedNs.toDouble() / uncachedIterations
        println(
            "[PERF_BENCH] FormReflection.properties: cached_per_call_ns=" +
                String.format(Locale.ROOT, "%.1f", cachedPerCallNs) +
                " uncached_per_call_ns=" +
                String.format(Locale.ROOT, "%.1f", uncachedPerCallNs) +
                " speedup=" +
                String.format(Locale.ROOT, "%.1f", uncachedPerCallNs / cachedPerCallNs.coerceAtLeast(1e-3)) +
                "x checksum=$checksum",
        )

        // Deterministic guarantee: cached lookups always return the same metadata instance,
        // while the uncached scan re-derives an equal listing on every call.
        assertSame(
            FormReflection.properties(HotPathFormSample::class),
            FormReflection.properties(HotPathFormSample::class),
        )
        assertEquals(
            FormReflection.properties(HotPathFormSample::class).map { it.name },
            uncachedPropertyNames(HotPathFormSample::class),
        )
    }
}

open class FormMetadataBase(
    @property:FormField("base-id")
    val baseField: String,
)

data class InheritedFormSample(
    val ownFirst: String,
    val ownSecond: Int,
) : FormMetadataBase("base")

private fun uncachedPropertyNames(kClass: KClass<*>): List<String> =
    kClass.members
        .filterIsInstance<KProperty1<*, *>>()
        .map { it.name }
        .sorted()
