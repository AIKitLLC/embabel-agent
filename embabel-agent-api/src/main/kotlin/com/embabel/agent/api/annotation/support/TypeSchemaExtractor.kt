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
package com.embabel.agent.api.annotation.support

import com.embabel.agent.core.Action
import com.embabel.agent.core.Blackboard
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass

/**
 * Extracts type schema information for supervisor prompts.
 *
 * This helps the LLM understand what each action produces and what
 * artifacts are available, enabling informed composition decisions
 * without strict type-based constraints.
 */
object TypeSchemaExtractor {

    /**
     * Extract a human-readable schema description for a type.
     * Shows field names and their types.
     */
    private val schemaByTypeName = ConcurrentHashMap<String, String>()
    private val schemaByClass = ConcurrentHashMap<KClass<*>, String>()

    @JvmStatic
    fun extractSchema(typeName: String): String = schemaByTypeName.computeIfAbsent(typeName) { name ->
        try {
            extractSchema(Class.forName(name).kotlin)
        } catch (e: ClassNotFoundException) {
            name.substringAfterLast(".")
        }
    }

    /**
     * Extract schema from a Kotlin class.
     */
    @JvmStatic
    fun extractSchema(klass: KClass<*>): String =
        schemaByClass.computeIfAbsent(klass) { kClass -> extractSchemaUncached(kClass) }

    private fun extractSchemaUncached(klass: KClass<*>): String {
        // Derive property metadata from the general member list, filtered down to properties.
        // extractSchema already caches per class, so this reflection runs at most once per type.
        val properties = klass.members.filterIsInstance<kotlin.reflect.KProperty1<*, *>>()
        if (properties.isEmpty()) {
            return klass.simpleName ?: "Unknown"
        }

        return buildString(properties.size * 32) {
            append("{ ")
            var first = true
            for (prop in properties) {
                if (first) {
                    first = false
                } else {
                    append(", ")
                }
                append(prop.name)
                append(": ")
                append(formatTypeName(prop.returnType.toString()))
            }
            append(" }")
        }
    }

    /**
     * Format a type name to be more readable.
     */
    private fun formatTypeName(typeName: String): String {
        return typeName
            .replace("kotlin.", "")
            .replace("java.lang.", "")
            .replace("java.util.", "")
    }

    /**
     * Build action signature with schema info for the LLM.
     */
    @JvmStatic
    fun buildActionSignature(action: Action): String {
        val inputStr = buildString {
            var first = true
            for (input in action.inputs) {
                if (isInjectedType(input.type)) continue
                if (first) {
                    first = false
                } else {
                    append(", ")
                }
                append(input.name)
                append(": ")
                append(input.type.substringAfterLast("."))
            }
        }

        val firstOutput = action.outputs.firstOrNull()
        val outputType = firstOutput?.type?.substringAfterLast(".") ?: "Unit"
        val outputSchema = firstOutput?.let { extractSchema(it.type) } ?: ""
        val schemaStr = if (outputSchema.isNotEmpty() && outputSchema != outputType) {
            "\n    Schema: $outputSchema"
        } else {
            ""
        }

        return "${action.shortName()}($inputStr) -> $outputType$schemaStr"
    }

    /**
     * Check if a type is an injected type (Ai, OperationContext, etc.)
     */
    private val injectedTypes = setOf(
        "com.embabel.agent.api.common.Ai",
        "com.embabel.agent.api.common.OperationContext",
        "com.embabel.agent.core.AgentProcess",
        "com.embabel.agent.core.ProcessContext",
    )

    private fun isInjectedType(typeName: String): Boolean = typeName in injectedTypes

    /**
     * Build a summary of current artifacts on the blackboard.
     */
    @JvmStatic
    fun buildArtifactsSummary(
        blackboard: Blackboard,
        objectMapper: ObjectMapper,
        maxValueLength: Int = 500,
    ): String {
        val artifacts = ArrayList<String>()
        val mapValueSet = HashSet<Any>()

        // Named values from map (single pass, skipping system types without intermediate copies)
        for ((key, value) in blackboard.expressionEvaluationModel()) {
            if (isSystemType(value)) continue
            mapValueSet.add(value)
            val typeName = value::class.simpleName ?: "Unknown"
            val valueStr = formatValue(value, objectMapper, maxValueLength)
            artifacts.add("- $key ($typeName): $valueStr")
        }

        // Anonymous objects (not already in map)
        for (obj in blackboard.objects) {
            if (isSystemType(obj) || obj in mapValueSet) continue
            val typeName = obj::class.simpleName ?: "Unknown"
            val valueStr = formatValue(obj, objectMapper, maxValueLength)
            artifacts.add("- ($typeName): $valueStr")
        }

        if (artifacts.isEmpty()) {
            return "No artifacts yet"
        }

        return artifacts.joinToString("\n")
    }

    /**
     * Format a value for display in the prompt.
     */
    private fun formatValue(value: Any, objectMapper: ObjectMapper, maxLength: Int): String {
        return try {
            val json = objectMapper.writeValueAsString(value)
            if (json.length > maxLength) {
                json.take(maxLength) + "..."
            } else {
                json
            }
        } catch (e: Exception) {
            value.toString().take(maxLength)
        }
    }

    /**
     * Check if an object is a system/framework type that shouldn't be shown.
     * Domain types (even in test packages) should be shown.
     */
    private val frameworkPrefixes = arrayOf(
        "com.embabel.agent.core.",
        "com.embabel.agent.spi.",
        "com.embabel.agent.api.common.",
        "com.embabel.agent.api.event.",
    )

    private fun isSystemType(obj: Any): Boolean {
        // Always filter out primitive wrappers and scalar types first,
        // avoiding reflective class-name resolution entirely for these.
        if (obj is Boolean || obj is Number || obj is String) return true

        val className = obj::class.qualifiedName ?: return false

        // Filter Java/Kotlin standard library types
        if (className.startsWith("java.") || className.startsWith("kotlin.")) return true

        // Filter framework internal types, but not domain types in test packages
        // Note: com.embabel.agent.domain.io (UserInput, etc.) should NOT be filtered
        // as these contain user-provided data the LLM needs to see
        for (prefix in frameworkPrefixes) {
            if (className.startsWith(prefix)) return true
        }
        return false
    }
}
