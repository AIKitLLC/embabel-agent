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
package com.embabel.agent.api.tool

import com.fasterxml.jackson.annotation.JsonPropertyDescription
import org.springframework.util.ReflectionUtils
import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.KProperty1
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.javaField
import kotlin.reflect.jvm.javaGetter
import kotlin.reflect.jvm.javaType
import java.lang.reflect.Field
import java.util.concurrent.ConcurrentHashMap

/**
 * InputSchema implementation that generates JSON schema from a Class type.
 * Uses reflection to extract properties and their types, honouring top-level
 * [JsonPropertyDescription] annotations for descriptions and delegating schema
 * generation for property types to [VictoolsSchemaGenerator].
 */
class TypeBasedInputSchema(
    private val type: Class<*>,
) : Tool.InputSchema {

    companion object {
        // Reflection metadata is expensive and type-derived data is immutable for a given
        // KClass/Class, so cache it once per type instead of re-resolving on every schema build.
        private val memberPropertiesCache =
            ConcurrentHashMap<KClass<*>, List<KProperty1<*, *>>>()
        private val declaredFieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()
        private val methodsByNameCache =
            ConcurrentHashMap<Class<*>, Map<String, java.lang.reflect.Method>>()

        private fun cachedNoArgMethodsByName(type: Class<*>): Map<String, java.lang.reflect.Method> =
            methodsByNameCache.computeIfAbsent(type) { t ->
                val methods = t.methods
                val byName = HashMap<String, java.lang.reflect.Method>(methods.size * 2)
                for (method in methods) {
                    if (method.parameterCount == 0 && !byName.containsKey(method.name)) {
                        byName[method.name] = method
                    }
                }
                byName
            }
        private val constructorParametersCache =
            ConcurrentHashMap<KClass<*>, Map<String, KParameter>>()

        // Fully resolved schema metadata is immutable per input type, so cache it once per
        // Class instead of re-running annotation lookups and rebuilding lists for every
        // TypeBasedInputSchema instance created for the same type.
        private val parametersCache = ConcurrentHashMap<Class<*>, List<Tool.Parameter>>()
        private val parameterInfosCache =
            ConcurrentHashMap<Class<*>, List<VictoolsSchemaGenerator.ParameterInfo>>()

        // Equivalent to KClass.memberProperties (all non-extension properties declared in this
        // class and its supertypes) but derived from the already-resolved member set, so the
        // expensive full memberProperties view is never materialised or re-copied.
        private fun cachedMemberProperties(kClass: KClass<*>): List<KProperty1<*, *>> =
            memberPropertiesCache.computeIfAbsent(kClass) { k ->
                val properties = ArrayList<KProperty1<*, *>>()
                for (member in k.members) {
                    if (member !is KProperty1<*, *>) continue
                    val parameters = member.parameters
                    if (parameters.isNotEmpty() &&
                        parameters[0].kind == KParameter.Kind.EXTENSION_RECEIVER
                    ) {
                        continue
                    }
                    properties.add(member)
                }
                properties
            }

        // Equivalent to Class.declaredFields: only this class's own fields, in declaration
        // order. Spring's ReflectionUtils memoizes the raw reflective member arrays, so the
        // reflective array is resolved once per class instead of on every schema build.
        private fun cachedDeclaredFields(type: Class<*>): List<Field> =
            declaredFieldsCache.computeIfAbsent(type) { t ->
                val fields = ArrayList<Field>()
                ReflectionUtils.doWithFields(
                    t,
                    ReflectionUtils.FieldCallback { field -> fields.add(field) },
                    ReflectionUtils.FieldFilter { field -> field.declaringClass == t },
                )
                fields
            }

        private fun constructorParameterNamed(kClass: KClass<*>, name: String): KParameter? =
            constructorParametersCache.computeIfAbsent(kClass) { k ->
                val parameters = k.primaryConstructor?.parameters ?: emptyList()
                val byName = HashMap<String, KParameter>(parameters.size)
                for (parameter in parameters) {
                    val parameterName = parameter.name
                    if (parameterName != null && !byName.containsKey(parameterName)) {
                        byName[parameterName] = parameter
                    }
                }
                byName
            }[name]

        private fun cachedParameters(type: Class<*>): List<Tool.Parameter> =
            parametersCache.computeIfAbsent(type) { t ->
                val params = ArrayList<Tool.Parameter>()
                try {
                    // Skip Kotlin reflection for Java records - go straight to fallback
                    if (t.isRecord) {
                        throw UnsupportedOperationException("Java records require fallback reflection")
                    }

                    val kClass = t.kotlin
                    for (prop in cachedMemberProperties(kClass)) {
                        val propType = (prop.returnType.javaType as? Class<*>) ?: Any::class.java
                        params.add(
                            Tool.Parameter(
                                name = prop.name,
                                type = mapPropertyTypeToParameterType(propType),
                                description = findPropertyDescription(prop, kClass),
                                required = !prop.returnType.isMarkedNullable,
                            )
                        )
                    }
                } catch (e: Exception) {
                    // Fallback for non-Kotlin classes
                    for (field in cachedDeclaredFields(t)) {
                        if (java.lang.reflect.Modifier.isStatic(field.modifiers) || field.isSynthetic) continue
                        params.add(
                            Tool.Parameter(
                                name = field.name,
                                type = mapPropertyTypeToParameterType(field.type),
                                description = findFieldDescription(field, t),
                                required = true,
                            )
                        )
                    }
                }
                params
            }

        private fun cachedParameterInfos(type: Class<*>): List<VictoolsSchemaGenerator.ParameterInfo> =
            parameterInfosCache.computeIfAbsent(type) { t ->
                val parameterInfos = ArrayList<VictoolsSchemaGenerator.ParameterInfo>()
                try {
                    // Skip Kotlin reflection for Java records - go straight to fallback
                    if (t.isRecord) {
                        throw UnsupportedOperationException("Java records require fallback reflection")
                    }

                    val kClass = t.kotlin
                    for (prop in cachedMemberProperties(kClass)) {
                        // Use javaType to get the full generic type (e.g., List<String> not just List)
                        val javaType = prop.returnType.javaType
                        parameterInfos.add(
                            VictoolsSchemaGenerator.ParameterInfo(
                                name = prop.name,
                                type = javaType,
                                description = findPropertyDescription(prop, kClass),
                                required = !prop.returnType.isMarkedNullable,
                            )
                        )
                    }
                } catch (e: Exception) {
                    // Fallback for non-Kotlin classes or reflection failures
                    // For Java classes, try to get generic type info from fields
                    for (field in cachedDeclaredFields(t)) {
                        if (java.lang.reflect.Modifier.isStatic(field.modifiers) || field.isSynthetic) continue
                        parameterInfos.add(
                            VictoolsSchemaGenerator.ParameterInfo(
                                name = field.name,
                                type = field.genericType, // Use genericType for full type info
                                description = findFieldDescription(field, t),
                                required = true,
                            )
                        )
                    }
                }
                parameterInfos
            }

        @JvmStatic
        fun of(type: Class<*>): TypeBasedInputSchema = TypeBasedInputSchema(type)

        @JvmStatic
        fun of(type: KClass<*>): TypeBasedInputSchema = TypeBasedInputSchema(type.java)

        /**
         * Resolves the description for a Kotlin property, checking for [JsonPropertyDescription].
         *
         * If a non-empty description is found, it overrides the default property name.
         * Otherwise, it falls back to the property name itself.
         *
         * Example:
         * ```kotlin
         * data class SearchInput(
         *     // Default target is constructor parameter
         *     @JsonPropertyDescription("Search keyword")
         *     val query: String,
         *     // Explicit getter target
         *     @get:JsonPropertyDescription("Max items to return")
         *     val limit: Int,
         * )
         * ```
         */
        private fun findPropertyDescription(prop: KProperty1<*, *>, kClass: KClass<*>): String {
            val description =
                // 1. Check explicit getter use-site target, e.g. @get:JsonPropertyDescription("...")
                prop.getter.findAnnotation<JsonPropertyDescription>()?.value
                    // 2. Check property declaration target, e.g. @property:JsonPropertyDescription("...")
                    ?: prop.findAnnotation<JsonPropertyDescription>()?.value
                    // 3. Check backing field target, e.g. @field:JsonPropertyDescription("...")
                    ?: prop.javaField?.getAnnotation(JsonPropertyDescription::class.java)?.value
                    // 4. Check Java getter method if present in bytecode
                    ?: prop.javaGetter?.getAnnotation(JsonPropertyDescription::class.java)?.value
                    // 5. In Kotlin data classes without a use-site prefix (e.g. data class Foo(@JsonPropertyDescription(...) val bar: String)),
                    // Kotlin applies the annotation to the primary constructor parameter by default.
                    ?: constructorParameterNamed(kClass, prop.name)
                        ?.findAnnotation<JsonPropertyDescription>()?.value

            // Annotation description overrides property name; fallback to property name if absent or blank
            return if (!description.isNullOrEmpty()) description else prop.name
        }

        /**
         * Resolves the description for a Java field or record component, checking for [JsonPropertyDescription].
         *
         * If a non-empty description is found, it overrides the default field name.
         * Otherwise, it falls back to the field name itself.
         *
         * Example:
         * ```java
         * public record UserRecord(
         *     @JsonPropertyDescription("User ID") String id
         * ) {}
         * ```
         */
        private fun findFieldDescription(field: Field, type: Class<*>): String {
            // 1. For Java records, check annotations on the record component or its accessor method
            if (type.isRecord) {
                val recordComponent = type.recordComponents?.firstOrNull { it.name == field.name }
                val componentDesc = recordComponent?.getAnnotation(JsonPropertyDescription::class.java)?.value
                if (!componentDesc.isNullOrEmpty()) return componentDesc

                val accessorDesc = recordComponent?.accessor?.getAnnotation(JsonPropertyDescription::class.java)?.value
                if (!accessorDesc.isNullOrEmpty()) return accessorDesc
            }

            // 2. Check field annotation directly (e.g. @JsonPropertyDescription private String name;)
            val fieldDesc = field.getAnnotation(JsonPropertyDescription::class.java)?.value
            if (!fieldDesc.isNullOrEmpty()) return fieldDesc

            // 3. Check standard getter methods (e.g. getName() or isEnabled())
            try {
                val fieldName = field.name
                val capitalized = fieldName.replaceFirstChar { it.uppercase() }
                val getterName = "get$capitalized"
                val booleanGetterName = "is$capitalized"
                val noArgMethods = cachedNoArgMethodsByName(type)
                val getter = noArgMethods[getterName]
                    ?: noArgMethods[booleanGetterName]
                    ?: noArgMethods[fieldName]
                val getterDesc = getter?.getAnnotation(JsonPropertyDescription::class.java)?.value
                if (!getterDesc.isNullOrEmpty()) return getterDesc
            } catch (_: Exception) {}

            // Annotation description overrides field name; fallback to field name if absent or blank
            return field.name
        }

        private fun mapPropertyTypeToParameterType(type: Class<*>): Tool.ParameterType = when {
            type == String::class.java || type == java.lang.String::class.java ->
                Tool.ParameterType.STRING

            type == Int::class.java || type == Integer::class.java ||
                    type == Long::class.java || type == java.lang.Long::class.java ->
                Tool.ParameterType.INTEGER

            type == Double::class.java || type == java.lang.Double::class.java ||
                    type == Float::class.java || type == java.lang.Float::class.java ->
                Tool.ParameterType.NUMBER

            type == Boolean::class.java || type == java.lang.Boolean::class.java ->
                Tool.ParameterType.BOOLEAN

            type.isArray || List::class.java.isAssignableFrom(type) ->
                Tool.ParameterType.ARRAY

            else -> Tool.ParameterType.OBJECT
        }
    }

    override val parameters: List<Tool.Parameter> by lazy {
        extractParameters()
    }

    override fun toJsonSchema(): String = cachedJsonSchema

    private val cachedJsonSchema: String by lazy {
        // Use victools to generate schema with proper generic handling
        VictoolsSchemaGenerator.generateToolInputSchema(cachedParameterInfos(type))
    }

    private fun extractParameters(): List<Tool.Parameter> = cachedParameters(type)
}
