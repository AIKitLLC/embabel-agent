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

import java.time.LocalDate
import java.time.LocalTime
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import kotlin.reflect.KProperty
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.hasAnnotation
import kotlin.reflect.full.memberProperties
import kotlin.reflect.jvm.jvmErasure

private val propertiesInDeclarationOrderCache = ConcurrentHashMap<KClass<*>, List<KProperty<*>>>()

/**
 * Simple form generator that uses FormField annotations
 */
object SimpleFormGenerator : FormGenerator {

    /**
     * Generate a form from any class with FormField annotations
     */
    private val capitalLetterRegex = Regex("([A-Z])")

    override fun <T : Any> generateForm(dataClass: KClass<T>, title: String): Form {
        val controls = mutableListOf<Control>()

        // Skip non-nullable constructor parameters with defaults (e.g., timestamp = Instant.now())
        // as these are auto-populated, not user input. Nullable params with defaults (e.g., bio: String? = null)
        // are optional user fields and should still appear on the form.
        val autoPopulatedParams = try {
            dataClass.constructors
                .maxByOrNull { it.parameters.size }
                ?.parameters
                ?.filter { it.isOptional && !it.type.isMarkedNullable }
                ?.mapNotNull { it.name }
                ?.toSet()
                ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }

        val properties = getPropertiesInDeclarationOrder(dataClass)
            .filterNot { it.hasAnnotation<NoFormField>() }
            .filterNot { it.name in autoPopulatedParams }

        properties.forEach { property ->
            controls.add(createControlForProperty(property))
        }

        // Add submit button
        controls.add(
            Button(
                id = UUID.randomUUID().toString(),
                label = "Submit"
            )
        )

        return Form(
            title = title,
            controls = controls
        )
    }

    /**
     * Create an appropriate control for a property
     */
    private fun createControlForProperty(property: KProperty<*>): Control {
        // Check if property has a FormField annotation
        val formField = property.findAnnotation<FormField>()
        val controlId = formField?.controlId ?: property.name

        val textField = property.findAnnotation<Text>()
        // Generate a user-friendly label from the property name
        val label = textField?.label ?: property.name
            .replace(capitalLetterRegex, " $1") // Add spaces before capitals
            .trim()
            .replaceFirstChar { it.uppercase() } // Capitalize first letter

        // Create appropriate control based on property type
        return when (property.returnType.jvmErasure) {
            String::class -> TextField(
                id = controlId,
                label = label,
                placeholder = "Enter ${label.lowercase()}",
                required = !property.returnType.isMarkedNullable
            )

            Int::class -> TextField(
                id = controlId,
                label = label,
                placeholder = "Enter a number",
                validationPattern = "^\\d+$",
                validationMessage = "Please enter a valid integer",
                required = !property.returnType.isMarkedNullable
            )

            Long::class -> TextField(
                id = controlId,
                label = label,
                placeholder = "Enter a number",
                validationPattern = "^\\d+$",
                validationMessage = "Please enter a valid number",
                required = !property.returnType.isMarkedNullable
            )

            Double::class, Float::class -> TextField(
                id = controlId,
                label = label,
                placeholder = "Enter a decimal number",
                validationPattern = "^\\d+(\\.\\d+)?$",
                validationMessage = "Please enter a valid decimal number",
                required = !property.returnType.isMarkedNullable
            )

            Boolean::class -> Checkbox(
                id = controlId,
                label = label,
                checked = false,
                required = !property.returnType.isMarkedNullable
            )

            LocalDate::class -> DatePicker(
                id = controlId,
                label = label,
                required = !property.returnType.isMarkedNullable
            )

            LocalTime::class -> TimePicker(
                id = controlId,
                label = label,
                required = !property.returnType.isMarkedNullable
            )

            List::class -> {
                // For simplicity, we'll use a text area for lists
                TextArea(
                    id = controlId,
                    label = label,
                    placeholder = "Enter comma-separated values",
                    required = !property.returnType.isMarkedNullable
                )
            }

            else -> {
                // Default to text field for unknown types
                TextField(
                    id = controlId,
                    label = label,
                    placeholder = "Enter value",
                    required = !property.returnType.isMarkedNullable
                )
            }
        }
    }
}

// TODO move to reflection utils
fun <T : Any> getPropertiesInDeclarationOrder(kClass: KClass<T>): List<KProperty<*>> {
    return propertiesInDeclarationOrderCache.computeIfAbsent(kClass) { kc ->
        // Get Java fields in declaration order
        val javaFields = kc.java.declaredFields
        val kotlinProperties = kc.memberProperties.associateBy { it.name }
        // Return Kotlin properties in the same order as Java fields
        javaFields.mapNotNull { field -> kotlinProperties[field.name] }
    }
}
