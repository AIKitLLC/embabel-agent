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
}
