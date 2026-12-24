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

import com.embabel.agent.api.tool.Tool
import com.embabel.agent.core.*
import tools.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory

/**
 * Creates a curried [Tool] from an [Action] based on current blackboard state.
 *
 * This implements function currying for actions: if an action requires parameters
 * (Person, Ai, ComplicatedThing) and ComplicatedThing is already on the blackboard,
 * the tool only exposes Person as a parameter. Ai is always handled automatically
 * as an AI-injected parameter.
 *
 * The exposed tool parameters are determined by:
 * 1. Starting with action's input bindings (already excludes AI-injected types like Ai, OperationContext)
 * 2. Filtering out bindings whose values are already available on the blackboard
 *
 * @param action The action to wrap as a tool
 * @param blackboard The blackboard to check for existing values
 * @param objectMapper Object mapper for JSON parsing
 */
internal class CurriedActionTool(
    private val action: Action,
    private val blackboard: Blackboard,
    private val objectMapper: ObjectMapper,
) : Tool {

    private val logger = LoggerFactory.getLogger(CurriedActionTool::class.java)

    /**
     * Input bindings that still need values (not yet on blackboard).
     * This is computed at construction time based on current blackboard state.
     */
    private val requiredInputs: Set<IoBinding> = computeRequiredInputs()

    /**
     * Mapping from tool parameter names (as exposed to LLM) to IoBinding objects.
     * This handles the case where multiple bindings have the default name "it" -
     * we derive unique names from their types for the tool schema.
     */
    private val parameterNameToBinding: Map<String, IoBinding> by lazy { computeParameterNameMapping() }

    private fun computeRequiredInputs(): Set<IoBinding> {
        // Single-pass collection of available values (map values + objects), deduplicating
        // while preserving order without allocating intermediate lists.
        val allValues = LinkedHashSet<Any>()
        for (value in blackboard.expressionEvaluationModel().values) {
            if (value != null) {
                allValues.add(value)
            }
        }
        allValues.addAll(blackboard.objects)

        val required = LinkedHashSet<IoBinding>()
        for (input in action.inputs) {
            // Check if a value of this type exists on the blackboard
            var existsOnBlackboard = false
            for (value in allValues) {
                if (Companion.isCompatibleType(value, input.type)) {
                    existsOnBlackboard = true
                    break
                }
            }
            if (existsOnBlackboard) {
                logger.debug(
                    "Action '{}' input '{}' of type '{}' already on blackboard - currying out",
                    action.shortName(),
                    input.name,
                    input.type
                )
            } else {
                required.add(input)
            }
        }
        return required
    }


    override val definition: Tool.Definition = object : Tool.Definition {
        override val name: String = action.shortName()
        override val description: String = buildDescription()
        override val inputSchema: Tool.InputSchema = buildInputSchema()
    }

    override val metadata: Tool.Metadata = Tool.Metadata.DEFAULT

    private fun buildDescription(): String {
        val baseDescription = action.description.ifBlank { "Execute action ${action.shortName()}" }
        return if (requiredInputs.isEmpty()) {
            "$baseDescription (all inputs available on blackboard)"
        } else if (requiredInputs.size < action.inputs.size) {
            val curriedOut = action.inputs.size - requiredInputs.size
            "$baseDescription ($curriedOut inputs already on blackboard)"
        } else {
            baseDescription
        }
    }

    /**
     * Compute unique parameter names for tool schema, mapping them back to IoBindings.
     */
    private fun computeParameterNameMapping(): Map<String, IoBinding> {
        val usedNames = mutableSetOf<String>()
        val mapping = mutableMapOf<String, IoBinding>()

        for (input in requiredInputs) {
            // Derive a unique parameter name. If the binding name is the default "it",
            // use a type-derived name to avoid duplicate parameter names in tool schema.
            val baseName = if (input.name == IoBinding.DEFAULT_BINDING) {
                // Use simple class name in camelCase as parameter name
                input.type.substringAfterLast(".").replaceFirstChar { it.lowercase() }
            } else {
                input.name
            }
            // Ensure uniqueness by appending suffix if needed
            var uniqueName = baseName
            var suffix = 2
            while (usedNames.contains(uniqueName)) {
                uniqueName = "$baseName$suffix"
                suffix++
            }
            usedNames.add(uniqueName)
            mapping[uniqueName] = input
        }
        return mapping
    }

    private fun buildInputSchema(): Tool.InputSchema {
        val parameters = ArrayList<Tool.Parameter>(parameterNameToBinding.size)
        for ((paramName, input) in parameterNameToBinding) {
            parameters.add(
                Tool.Parameter(
                    name = paramName,
                    type = mapToToolParameterType(input.type),
                    description = "Input of type ${input.type}",
                    required = true,
                )
            )
        }
        return Tool.InputSchema.of(*parameters.toTypedArray())
    }

    private fun mapToToolParameterType(typeName: String): Tool.ParameterType {
        return when {
            typeName == "kotlin.Int" || typeName == "java.lang.Integer" || typeName == "int" ->
                Tool.ParameterType.INTEGER

            typeName == "kotlin.Long" || typeName == "java.lang.Long" || typeName == "long" ->
                Tool.ParameterType.INTEGER

            typeName == "kotlin.Double" || typeName == "java.lang.Double" || typeName == "double" ||
                    typeName == "kotlin.Float" || typeName == "java.lang.Float" || typeName == "float" ->
                Tool.ParameterType.NUMBER

            typeName == "kotlin.Boolean" || typeName == "java.lang.Boolean" || typeName == "boolean" ->
                Tool.ParameterType.BOOLEAN

            typeName == "kotlin.String" || typeName == "java.lang.String" ->
                Tool.ParameterType.STRING

            else -> Tool.ParameterType.OBJECT
        }
    }

    override fun call(input: String): Tool.Result {
        logger.info("CurriedActionTool called for action '{}' with input: {}", action.name, input)

        val agentProcess = AgentProcess.get()
            ?: return Tool.Result.error("No agent process context available")

        // Parse input and bind values to blackboard
        if (requiredInputs.isNotEmpty() && input.isNotBlank()) {
            try {
                parseAndBindInputs(input, agentProcess)
            } catch (e: Exception) {
                logger.warn("Failed to parse tool input: {}", e.message)
                return Tool.Result.error("Failed to parse input: ${e.message}")
            }
        }

        // Execute the action
        val result = action.execute(agentProcess.processContext)

        return when (result.status) {
            ActionStatusCode.SUCCEEDED -> {
                val lastResult = agentProcess.lastResult()
                Tool.Result.text("Action '${action.shortName()}' succeeded. Result: $lastResult")
            }

            ActionStatusCode.FAILED -> {
                Tool.Result.error("Action '${action.shortName()}' failed")
            }

            else -> {
                Tool.Result.text("Action '${action.shortName()}' returned status: ${result.status}")
            }
        }
    }

    private fun parseAndBindInputs(
        toolInput: String,
        agentProcess: AgentProcess,
    ) {
        @Suppress("UNCHECKED_CAST")
        val inputMap = objectMapper.readValue(toolInput, Map::class.java) as Map<String, Any>

        // Use the parameter name mapping to find values by their tool schema names
        for ((paramName, binding) in parameterNameToBinding) {
            val value = inputMap[paramName]
            if (value != null) {
                // Try to convert the value to the expected type
                val convertedValue = convertToType(value, binding.type)
                // Bind using the original binding name (may be "it" or a specific name)
                agentProcess[binding.name] = convertedValue
                logger.debug(
                    "Bound input '{}' (param '{}') = {} (type: {})",
                    binding.name,
                    paramName,
                    convertedValue,
                    binding.type
                )
            }
        }
    }

    private fun convertToType(
        value: Any,
        targetType: String,
    ): Any {
        // If already the right type, return as-is
        if (Companion.isCompatibleType(value, targetType)) {
            return value
        }

        // Try to convert using ObjectMapper, reusing cached class lookups
        return try {
            val targetClass = resolveClass(targetType)
            if (targetClass == null) {
                logger.warn("Could not convert {} to {}, using as-is", value, targetType)
                value
            } else {
                objectMapper.convertValue(value, targetClass)
            }
        } catch (e: Exception) {
            logger.warn("Could not convert {} to {}, using as-is", value, targetType)
            value
        }
    }

    companion object {

        private val MISSING_CLASS = Any()
        private val classCache = java.util.concurrent.ConcurrentHashMap<String, Any>()

        /**
         * Resolve a class by name, caching both successful loads and missing names
         * so repeated compatibility checks don't re-run Class.forName.
         */
        private fun resolveClass(name: String): Class<*>? {
            val cached = classCache[name]
            if (cached != null) {
                return if (cached === MISSING_CLASS) null else cached as Class<*>
            }
            return try {
                val loaded = Class.forName(name)
                classCache[name] = loaded
                loaded
            } catch (e: ClassNotFoundException) {
                classCache[name] = MISSING_CLASS
                null
            }
        }

        /**
         * Create curried tools for all actions based on current blackboard state.
         *
         * @param actions The actions to create tools for
         * @param blackboard The current blackboard state
         * @param objectMapper Object mapper for JSON handling
         * @return List of curried tools, with tools that have all inputs available first
         */
        @JvmStatic
        fun createTools(
            actions: List<Action>,
            blackboard: Blackboard,
            objectMapper: ObjectMapper,
        ): List<Tool> {
            // Build tools in a single pass, then sort in place.
            // The stable sort preserves action order for tools with the same required-input count.
            val tools = ArrayList<Tool>(actions.size)
            for (action in actions) {
                tools.add(CurriedActionTool(action, blackboard, objectMapper))
            }
            // Put tools with fewer required inputs first (more "ready" to run)
            tools.sortBy { tool -> (tool as CurriedActionTool).requiredInputs.size }
            return tools
        }

        /**
         * Check if a tool is ready to execute (all inputs available on blackboard).
         */
        @JvmStatic
        fun isReady(tool: Tool): Boolean {
            return tool is CurriedActionTool && tool.requiredInputs.isEmpty()
        }

        /**
         * Check if a value is compatible with the expected type.
         */
        @JvmStatic
        fun isCompatibleType(
            value: Any,
            expectedType: String,
        ): Boolean {
            val valueClass = value::class.java
            val expectedClass = resolveClass(expectedType)
            return if (expectedClass != null) {
                expectedClass.isAssignableFrom(valueClass)
            } else {
                valueClass.name == expectedType
            }
        }
    }
}
