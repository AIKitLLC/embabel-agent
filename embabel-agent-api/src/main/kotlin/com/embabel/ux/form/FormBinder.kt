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

import com.embabel.ux.form.FormBinder.Companion.formBinder
import org.springframework.core.KotlinDetector
import org.springframework.lang.Nullable
import java.lang.reflect.Constructor
import java.lang.reflect.RecordComponent
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.KProperty1
import kotlin.reflect.full.primaryConstructor

/**
 * Indicates that this is a form field. Only necessary for renaming and other customization.
 * IMPORTANT: In Kotlin this annotation must be on the property, as in @property:FormField("controlId") myProperty: String
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
annotation class FormField(val controlId: String)

/**
 * Indicates that this is not a form field
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
annotation class NoFormField

/**
 * Form binder system that maps form submission values.
 */
interface FormBinder<T : Any> {

    class FormBindingException(message: String) : Exception(message)

    class ValidationException(val errors: Map<String, String>) : Exception("Form validation failed")

    /**
     * Binds a FormSubmissionResult to the target data class
     * @throws FormBindingException if there's an error mapping values
     * @throws ValidationException if the form submission has validation errors
     */
    fun bind(submissionResult: FormSubmissionResult): T

    companion object {

        /**
         * Binders are stateless (all reflection metadata lives in per-class caches), so a
         * single instance per target class can be reused instead of allocating a new binder
         * plus re-running the Kotlin-type detection on every bind call.
         */
        private val binderCache = ConcurrentHashMap<Class<*>, FormBinder<*>>()

        /**
         * Return a [FormBinder] for the given Kotlin class.
         */
        fun <T : Any> formBinder(kotlinClass: KClass<T>): FormBinder<T> = formBinder(kotlinClass.java)

        /**
         * Return a [FormBinder] for the given Java class.
         */
        @JvmStatic
        fun <T : Any> formBinder(javaClass: Class<T>): FormBinder<T> {
            val cached = binderCache[javaClass]
            if (cached != null) {
                @Suppress("UNCHECKED_CAST")
                return cached as FormBinder<T>
            }
            val created: FormBinder<T> =
                if (KotlinDetector.isKotlinReflectPresent() && KotlinDetector.isKotlinType(javaClass)) {
                    KotlinFormBinder(javaClass.kotlin)
                } else {
                    JavaFormBinder(javaClass)
                }
            val existing = binderCache.putIfAbsent(javaClass, created)
            @Suppress("UNCHECKED_CAST")
            return (existing ?: created) as FormBinder<T>
        }
    }

}

/**
 * Java implementation of the [FormBinder] interface, capable of binding to records and plain classes.
 */
internal open class JavaFormBinder<T : Any>(
    private val javaClass: Class<T>
) : FormBinder<T> {


    companion object {
        private val recordPlanCache = ConcurrentHashMap<Class<*>, JavaRecordPlan>()
        private val constructorPlansCache = ConcurrentHashMap<Class<*>, List<JavaConstructorPlan>>()

        private fun buildRecordPlan(javaClass: Class<*>): JavaRecordPlan {
            val recordComponents = javaClass.recordComponents
                ?: throw FormBinder.FormBindingException(
                    "Failed to get record components for ${javaClass.simpleName}"
                )
            val constructor = try {
                javaClass.declaredConstructors.first().also { it.trySetAccessible() }
            } catch (e: Exception) {
                throw FormBinder.FormBindingException("Failed to construct Java record ${javaClass.simpleName}: ${e.message}")
            }
            val componentPlans = ArrayList<JavaRecordComponentPlan>(recordComponents.size)
            for (component in recordComponents) {
                // We need to look on the field for the annotations, not the component itself
                val field = javaClass.getDeclaredField(component.name)
                val formFieldAnnotation = field.getAnnotation(FormField::class.java)
                componentPlans.add(
                    JavaRecordComponentPlan(
                        component = component,
                        targetType = component.type,
                        controlId = formFieldAnnotation?.controlId ?: component.name,
                        formFieldAnnotation = formFieldAnnotation,
                        noFormFieldAnnotation = field.getAnnotation(NoFormField::class.java),
                    )
                )
            }
            return JavaRecordPlan(constructor, componentPlans)
        }

        private fun buildConstructorPlans(javaClass: Class<*>): List<JavaConstructorPlan> {
            // Find constructors and try them in order of parameter count (prefer more specific)
            val constructors = javaClass.declaredConstructors.sortedByDescending { it.parameterCount }
            val plans = ArrayList<JavaConstructorPlan>(constructors.size)
            for (constructor in constructors) {
                constructor.trySetAccessible()
                val parameters = constructor.parameters
                val parameterPlans = ArrayList<JavaParameterPlan>(parameters.size)
                for (parameter in parameters) {
                    val formFieldAnnotation = parameter.getAnnotation(FormField::class.java)
                    parameterPlans.add(
                        JavaParameterPlan(
                            name = parameter.name,
                            controlId = formFieldAnnotation?.controlId ?: parameter.name,
                            type = parameter.type,
                            isPrimitive = parameter.type.isPrimitive,
                            isNullable = parameter.isAnnotationPresent(Nullable::class.java),
                            noFormField = parameter.getAnnotation(NoFormField::class.java) != null,
                        )
                    )
                }
                plans.add(JavaConstructorPlan(constructor, parameterPlans))
            }
            return plans
        }
    }

    override fun bind(submissionResult: FormSubmissionResult): T {
        if (!submissionResult.valid) {
            throw FormBinder.ValidationException(submissionResult.validationErrors)
        }
        return if (javaClass.isRecord) {
            bindJavaRecord(submissionResult)
        } else {
            bindJavaConstructor(submissionResult)
        }
    }

    private fun bindJavaRecord(submissionResult: FormSubmissionResult): T {
        val plan = recordPlanCache.computeIfAbsent(javaClass) { buildRecordPlan(it) }
        val components = plan.components
        val parameterValues = ArrayList<Any?>(components.size)

        for (i in components.indices) {
            val componentPlan = components[i]

            if (componentPlan.noFormFieldAnnotation != null) {
                throw FormBinder.FormBindingException("Record component ${componentPlan.component.name} is marked with @NoFormField but is required")
            }

            val controlId = componentPlan.controlId
            val controlValue = submissionResult.values[controlId]
                ?: throw FormBinder.FormBindingException(
                    "No value found for control id '$controlId' in form submission binding to Java record ${
                        javaClass.name
                    }: formFieldAnnotation=${componentPlan.formFieldAnnotation}, noFormFieldAnnotation=${componentPlan.noFormFieldAnnotation}, component=${componentPlan.component}"
                )

            parameterValues.add(convertToJavaType(controlValue, componentPlan.targetType))
        }

        return try {
            plan.constructor.newInstance(*parameterValues.toTypedArray()) as T
        } catch (e: Exception) {
            throw FormBinder.FormBindingException("Failed to construct Java record ${javaClass.simpleName}: ${e.message}")
        }
    }

    private fun bindJavaConstructor(submissionResult: FormSubmissionResult): T {
        val constructorPlans = constructorPlansCache[javaClass]
            ?: constructorPlansCache.computeIfAbsent(javaClass) { buildConstructorPlans(it) }

        for (plan in constructorPlans) {
            try {
                val parameterPlans = plan.parameters
                val parameterValues = ArrayList<Any?>(parameterPlans.size)
                var allParametersFound = true

                for (i in parameterPlans.indices) {
                    val parameterPlan = parameterPlans[i]
                    if (parameterPlan.noFormField) {
                        throw FormBinder.FormBindingException("Constructor parameter ${parameterPlan.name} is marked with @NoFormField but is required")
                    }

                    val controlValue = submissionResult.values[parameterPlan.controlId]

                    if (controlValue == null) {
                        // Check if parameter is nullable or has default value
                        if (parameterPlan.isPrimitive || !parameterPlan.isNullable) {
                            allParametersFound = false
                            break
                        }
                        parameterValues.add(null)
                    } else {
                        parameterValues.add(convertToJavaType(controlValue, parameterPlan.type))
                    }
                }

                if (allParametersFound) {
                    return plan.constructor.newInstance(*parameterValues.toTypedArray()) as T
                }
            } catch (_: Exception) {
                // Try next constructor
                continue
            }
        }

        throw FormBinder.FormBindingException("No suitable constructor found for Java class ${javaClass.simpleName}")
    }

    private fun convertToJavaType(
        controlValue: ControlValue,
        targetType: Class<*>
    ): Any? {
        return when (controlValue) {
            is ControlValue.TextValue -> convertJavaTextValue(controlValue.value, targetType)
            is ControlValue.BooleanValue -> {
                when (targetType) {
                    Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType -> controlValue.value
                    String::class.java -> controlValue.value.toString()
                    else -> controlValue.value
                }
            }

            is ControlValue.NumberValue -> convertJavaNumberValue(controlValue.value, targetType)
            is ControlValue.DateValue -> {
                when (targetType) {
                    LocalDate::class.java -> controlValue.value
                    String::class.java -> controlValue.value.toString()
                    else -> controlValue.value
                }
            }

            is ControlValue.TimeValue -> {
                when (targetType) {
                    LocalTime::class.java -> controlValue.value
                    String::class.java -> controlValue.value.toString()
                    else -> controlValue.value
                }
            }

            is ControlValue.OptionValue -> controlValue.value
            is ControlValue.MultiOptionValue -> {
                when {
                    targetType.isAssignableFrom(List::class.java) -> controlValue.values
                    targetType.isArray -> {
                        controlValue.values.toTypedArray()
                    }
                    else -> controlValue.values
                }
            }

            is ControlValue.FileValue -> controlValue.fileIds
            is ControlValue.EmptyValue -> null
        }
    }

    private fun convertJavaTextValue(value: String, targetType: Class<*>): Any? {
        return when (targetType) {
            String::class.java -> value
            Int::class.javaPrimitiveType, Int::class.javaObjectType -> value.toIntOrNull()
            Long::class.javaPrimitiveType, Long::class.javaObjectType -> value.toLongOrNull()
            Double::class.javaPrimitiveType, Double::class.javaObjectType -> value.toDoubleOrNull()
            Float::class.javaPrimitiveType, Float::class.javaObjectType -> value.toFloatOrNull()
            Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType -> value.toBoolean()
            LocalDate::class.java -> LocalDate.parse(value)
            LocalTime::class.java -> LocalTime.parse(value)
            else -> value
        }
    }

    private fun convertJavaNumberValue(value: Double, targetType: Class<*>): Any {
        return when (targetType) {
            Int::class.javaPrimitiveType, Int::class.javaObjectType -> value.toInt()
            Long::class.javaPrimitiveType, Long::class.javaObjectType -> value.toLong()
            Float::class.javaPrimitiveType, Float::class.javaObjectType -> value.toFloat()
            Double::class.javaPrimitiveType, Double::class.javaObjectType -> value
            String::class.java -> value.toString()
            else -> value
        }
    }

}


/**
 * Kotlin implementation of the [FormBinder] interface, capable of binding to Kotlin data classes, as well as Java
 * records and plain classes.
 */
internal class KotlinFormBinder<T : Any>(
    private val kotlinClass: KClass<T>
) : JavaFormBinder<T>(kotlinClass.java) {

    companion object {
        private val bindingPlanCache = ConcurrentHashMap<KClass<*>, BindingPlan>()
    }

    override fun bind(submissionResult: FormSubmissionResult): T {
        if (!submissionResult.valid) {
            throw FormBinder.ValidationException(submissionResult.validationErrors)
        }
        return if (kotlinClass.isData)
            bindKotlinDataClass(submissionResult)
        else
            super.bind(submissionResult)
    }

    private fun bindKotlinDataClass(submissionResult: FormSubmissionResult): T {
        // Resolve the cached binding plan so reflection runs once per class
        val plan = bindingPlanCache[kotlinClass]
            ?: bindingPlanCache.computeIfAbsent(kotlinClass) { buildBindingPlan(it) }
        val constructor = plan.constructor

        // Map to hold parameter values for the constructor
        val planFields = plan.fields
        val parameterValues = HashMap<KParameter, Any?>(planFields.size + 1)

        // Map each cached field entry to its parameter and value from the form submission
        for (i in planFields.indices) {
            val field = planFields[i]
            val controlId = field.controlId
            val controlValue = submissionResult.values[controlId]

            val parameter = field.parameter
                ?: throw FormBinder.FormBindingException("No matching constructor parameter for property: ${field.propertyName}")

            if (controlValue == null) {
                // If the parameter is optional (has a default), skip it so callBy() uses the default
                if (parameter.isOptional) continue
                throw FormBinder.FormBindingException("No value found for control id '$controlId' in form submission: $submissionResult")
            }

            // Convert the ControlValue to the appropriate type for the parameter
            parameterValues[parameter] = convertToParameterType(controlValue, parameter)
        }

        // Check if all required parameters are provided
        if (plan.requiredParameters.isNotEmpty()) {
            throw FormBinder.FormBindingException("Missing required parameter: ${plan.requiredParameters.first().name}")
        }

        // Create instance of the data class using the constructor
        return try {
            constructor.callBy(parameterValues) as T
        } catch (e: Exception) {
            throw FormBinder.FormBindingException("Failed to construct ${kotlinClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Converts a ControlValue to the appropriate type for the parameter
     */
    private fun convertToParameterType(controlValue: ControlValue, parameter: KParameter): Any? {
        return when (controlValue) {
            is ControlValue.TextValue -> convertTextValue(controlValue.value, parameter)
            is ControlValue.BooleanValue -> controlValue.value
            is ControlValue.NumberValue -> convertNumberValue(controlValue.value, parameter)
            is ControlValue.DateValue -> controlValue.value
            is ControlValue.TimeValue -> controlValue.value
            is ControlValue.OptionValue -> controlValue.value
            is ControlValue.MultiOptionValue -> controlValue.values
            is ControlValue.FileValue -> controlValue.fileIds
            is ControlValue.EmptyValue -> null
        }
    }

    /**
     * Converts text values to appropriate types based on parameter type
     */
    private fun convertTextValue(value: String, parameter: KParameter): Any? {
        return when (parameter.type.classifier) {
            String::class -> value
            Int::class -> value.toIntOrNull()
            Long::class -> value.toLongOrNull()
            Double::class -> value.toDoubleOrNull()
            Float::class -> value.toFloatOrNull()
            Boolean::class -> value.toBoolean()
            LocalDate::class -> LocalDate.parse(value)
            LocalTime::class -> LocalTime.parse(value)
            else -> value
        }
    }

    /**
     * Converts number values to appropriate numeric types
     */
    private fun convertNumberValue(value: Double, parameter: KParameter): Any {
        return when (parameter.type.classifier) {
            Int::class -> value.toInt()
            Long::class -> value.toLong()
            Float::class -> value.toFloat()
            Double::class -> value
            String::class -> value.toString()
            else -> value
        }
    }

    /**
     * Gets properties in declaration order for consistent binding
     */
    private fun getPropertiesInDeclarationOrder(kClass: KClass<*>): List<KProperty1<*, *>> =
        FormReflection.properties(kClass)

    /**
     * Builds the reflective binding metadata for [kClass] once, so repeated bind calls
     * avoid per-call annotation scanning and parameter map construction.
     */
    private fun buildBindingPlan(kClass: KClass<*>): BindingPlan {
        val constructor = kClass.primaryConstructor
            ?: throw IllegalArgumentException("Target class ${kClass.simpleName} must be a data class with a primary constructor")

        val parameterMap = constructor.parameters.associateBy { it.name }
        val properties = getPropertiesInDeclarationOrder(kClass)
        val fields = ArrayList<BindingFieldPlan>(properties.size)
        val coveredParameterNames = HashSet<String>(properties.size)

        properties.forEach { property ->
            // Single pass over the property annotations avoids allocating intermediate lists
            var excluded = false
            var declaredControlId: String? = null
            for (annotation in property.annotations) {
                when (annotation) {
                    is NoFormField -> {
                        excluded = true
                        break
                    }

                    is FormField -> if (declaredControlId == null) declaredControlId = annotation.controlId
                }
            }
            if (excluded) return@forEach
            val controlId = declaredControlId ?: property.name
            val parameter = parameterMap[property.name]
            if (parameter != null) {
                coveredParameterNames.add(property.name)
            }
            fields.add(BindingFieldPlan(property.name, controlId, parameter))
        }

        val requiredParameters = ArrayList<KParameter>(2)
        for (parameter in constructor.parameters) {
            if (!parameter.isOptional && parameter.name !in coveredParameterNames) {
                requiredParameters.add(parameter)
            }
        }
        return BindingPlan(constructor, fields, requiredParameters)
    }
}

/**
 * Cached reflection metadata for binding a Kotlin data class.
 */
private class BindingPlan(
    val constructor: KFunction<*>,
    val fields: List<BindingFieldPlan>,
    val requiredParameters: List<KParameter>,
)

/**
 * Cached reflection metadata for a single bindable property.
 */
private class BindingFieldPlan(
    val propertyName: String,
    val controlId: String,
    val parameter: KParameter?,
)

/**
 * Cached reflection metadata for binding a Java record.
 */
private class JavaRecordPlan(
    val constructor: Constructor<*>,
    val components: List<JavaRecordComponentPlan>,
)

/**
 * Cached reflection metadata for a single Java record component.
 */
private class JavaRecordComponentPlan(
    val component: RecordComponent,
    val targetType: Class<*>,
    val controlId: String,
    val formFieldAnnotation: FormField?,
    val noFormFieldAnnotation: NoFormField?,
)

/**
 * Cached reflection metadata for binding a Java class through one of its constructors.
 */
private class JavaConstructorPlan(
    val constructor: Constructor<*>,
    val parameters: List<JavaParameterPlan>,
)

/**
 * Cached reflection metadata for a single Java constructor parameter.
 */
private class JavaParameterPlan(
    val name: String,
    val controlId: String,
    val type: Class<*>,
    val isPrimitive: Boolean,
    val isNullable: Boolean,
    val noFormField: Boolean,
)


/**
 * Extension function to make binding more convenient
 */
inline fun <reified T : Any> FormSubmissionResult.bindTo(): T {
    return formBinder(T::class).bind(this)
}

/**
 * Extension function for Java class binding
 */
fun <T : Any> FormSubmissionResult.bindTo(javaClass: Class<T>): T {
    return formBinder(javaClass).bind(this)
}
