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
import kotlin.reflect.jvm.jvmErasure

private val formGenerationPlanCache = ConcurrentHashMap<KClass<*>, FormGenerationPlan>()

/**
 * Simple form generator that uses FormField annotations
 */
object SimpleFormGenerator : FormGenerator {

    /**
     * Generate a form from any class with FormField annotations
     */
    override fun <T : Any> generateForm(dataClass: KClass<T>, title: String): Form {
        val plan = formGenerationPlanCache[dataClass]
            ?: formGenerationPlanCache.computeIfAbsent(dataClass) { buildFormGenerationPlan(it) }
        // Controls are immutable, so the cached per-class template can be copied per form
        val templateControls = plan.controls
        val controls = ArrayList<Control>(templateControls.size + 1)
        controls.addAll(templateControls)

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
        val autoPopulatedParams: Set<String> = try {
            val parameters = dataClass.constructors
                .maxByOrNull { it.parameters.size }
                ?.parameters
            if (parameters.isNullOrEmpty()) {
                emptySet()
            } else {
                // Single pass over the constructor parameters avoids intermediate lists and sets
                val names = HashSet<String>(parameters.size)
                for (parameter in parameters) {
                    if (parameter.isOptional && !parameter.type.isMarkedNullable) {
                        parameter.name?.let { names.add(it) }
                    }
                }
                names
            }
        } catch (_: Exception) {
            emptySet()
        }

        val properties = getPropertiesInDeclarationOrder(dataClass)
        val fieldPlans = ArrayList<FieldPlan>(properties.size)
        for (property in properties) {
            if (property.name in autoPopulatedParams) continue

            // Single pass over the property annotations avoids three separate reflection scans
            var excluded = false
            var declaredControlId: String? = null
            var declaredLabel: String? = null
            for (annotation in property.annotations) {
                when (annotation) {
                    is NoFormField -> {
                        excluded = true
                        break
                    }

                    is FormField -> if (declaredControlId == null) declaredControlId = annotation.controlId
                    is Text -> if (declaredLabel == null) declaredLabel = annotation.label
                }
            }
            if (excluded) continue

            val controlId = declaredControlId ?: property.name
            val label = declaredLabel ?: humanizePropertyName(property.name)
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
        val controls = ArrayList<Control>(fieldPlans.size)
        for (fieldPlan in fieldPlans) {
            controls.add(createControlForProperty(fieldPlan))
        }
        return FormGenerationPlan(controls)
    }

    /**
     * Derives a human readable label from a camelCase property name without compiling
     * or running a regular expression: a space is inserted before every uppercase letter,
     * the result is trimmed and the first letter is capitalized.
     */
    private fun humanizePropertyName(name: String): String {
        val builder = StringBuilder(name.length + 4)
        for (ch in name) {
            if (ch in 'A'..'Z') {
                builder.append(' ')
            }
            builder.append(ch)
        }
        return builder.toString().trim().replaceFirstChar { it.uppercase() }
    }
}

/**
 * Cached reflection metadata for generating a form for a class.
 */
private class FormGenerationPlan(
    val controls: List<Control>,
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
fun <T : Any> getPropertiesInDeclarationOrder(kClass: KClass<T>): List<KProperty<*>> =
    FormReflection.propertiesInDeclarationOrder(kClass)
