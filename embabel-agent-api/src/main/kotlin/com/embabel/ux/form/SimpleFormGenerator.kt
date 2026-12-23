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
private val formGenerationPlanCache = ConcurrentHashMap<KClass<*>, FormGenerationPlan>()

/**
 * Simple form generator that uses FormField annotations
 */
object SimpleFormGenerator : FormGenerator {

    /**
     * Generate a form from any class with FormField annotations
     */
    private val capitalLetterRegex = "([A-Z])".toRegex()

    override fun <T : Any> generateForm(dataClass: KClass<T>, title: String): Form {
        val plan = formGenerationPlanCache[dataClass]
            ?: buildFormGenerationPlan(dataClass).also { formGenerationPlanCache[dataClass] = it }
        val fieldPlans = plan.fieldPlans
        val controls = ArrayList<Control>(fieldPlans.size + 1)

        for (i in fieldPlans.indices) {
            controls.add(createControlForProperty(fieldPlans[i]))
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
     * Create an appropriate control for a property using cached metadata
     */
    private fun createControlForProperty(fieldPlan: FieldPlan): Control {
        val controlId = fieldPlan.controlId
        val label = fieldPlan.label
        val isRequired = fieldPlan.required

        // Create appropriate control based on property type
        return when (fieldPlan.jvmErasure) {
            String::class -> TextField(
                id = controlId,
                label = label,
                placeholder = fieldPlan.textPlaceholder,
                required = isRequired
            )

            Int::class -> TextField(
                id = controlId,
                label = label,
                placeholder = "Enter a number",
                validationPattern = "^\\d+$",
                validationMessage = "Please enter a valid integer",
                required = isRequired
            )

            Long::class -> TextField(
                id = controlId,
                label = label,
                placeholder = "Enter a number",
                validationPattern = "^\\d+$",
                validationMessage = "Please enter a valid number",
                required = isRequired
            )

            Double::class, Float::class -> TextField(
                id = controlId,
                label = label,
                placeholder = "Enter a decimal number",
                validationPattern = "^\\d+(\\.\\d+)?$",
                validationMessage = "Please enter a valid decimal number",
                required = isRequired
            )

            Boolean::class -> Checkbox(
                id = controlId,
                label = label,
                checked = false,
                required = isRequired
            )

            LocalDate::class -> DatePicker(
                id = controlId,
                label = label,
                required = isRequired
            )

            LocalTime::class -> TimePicker(
                id = controlId,
                label = label,
                required = isRequired
            )

            List::class -> {
                // For simplicity, we'll use a text area for lists
                TextArea(
                    id = controlId,
                    label = label,
                    placeholder = "Enter comma-separated values",
                    required = isRequired
                )
            }

            else -> {
                // Default to text field for unknown types
                TextField(
                    id = controlId,
                    label = label,
                    placeholder = "Enter value",
                    required = isRequired
                )
            }
        }
    }

    /**
     * Computes the reflection metadata needed to generate a form once per [KClass],
     * so repeated generation avoids per-call annotation and type inspection.
     */
    private fun <T : Any> buildFormGenerationPlan(dataClass: KClass<T>): FormGenerationPlan {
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
        val fieldPlans = ArrayList<FieldPlan>(properties.size)
        for (property in properties) {
            if (property.hasAnnotation<NoFormField>()) continue
            if (property.name in autoPopulatedParams) continue

            val controlId = property.findAnnotation<FormField>()?.controlId ?: property.name
            val textField = property.findAnnotation<Text>()
            val label = textField?.label ?: property.name
                .replace(capitalLetterRegex, " $1") // Add spaces before capitals
                .trim()
                .replaceFirstChar { it.uppercase() } // Capitalize first letter
            val returnType = property.returnType
            fieldPlans.add(
                FieldPlan(
                    controlId = controlId,
                    label = label,
                    required = !returnType.isMarkedNullable,
                    jvmErasure = returnType.jvmErasure,
                    textPlaceholder = "Enter ${label.lowercase()}",
                )
            )
        }
        return FormGenerationPlan(fieldPlans)
    }
}

/**
 * Cached reflection metadata for generating a form for a class.
 */
private class FormGenerationPlan(
    val fieldPlans: List<FieldPlan>,
)

/**
 * Cached reflection metadata for a single form field.
 */
private class FieldPlan(
    val controlId: String,
    val label: String,
    val required: Boolean,
    val jvmErasure: KClass<*>,
    val textPlaceholder: String,
)

// TODO move to reflection utils
fun <T : Any> getPropertiesInDeclarationOrder(kClass: KClass<T>): List<KProperty<*>> {
    return propertiesInDeclarationOrderCache.computeIfAbsent(kClass) { kc ->
        // Index Kotlin properties by name once, sized to avoid rehashing
        val memberProperties = kc.memberProperties
        val kotlinProperties = HashMap<String, KProperty<*>>(memberProperties.size * 2)
        for (property in memberProperties) {
            kotlinProperties[property.name] = property
        }
        // Get Java fields in declaration order
        val javaFields = kc.java.declaredFields
        // Return Kotlin properties in the same order as Java fields, single pass
        val ordered = ArrayList<KProperty<*>>(javaFields.size)
        for (field in javaFields) {
            val property = kotlinProperties[field.name]
            if (property != null) {
                ordered.add(property)
            }
        }
        ordered
    }
}
