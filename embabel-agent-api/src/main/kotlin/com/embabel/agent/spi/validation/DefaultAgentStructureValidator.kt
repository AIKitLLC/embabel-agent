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
package com.embabel.agent.spi.validation

import com.embabel.agent.api.annotation.Action
import com.embabel.agent.api.annotation.Agent
import com.embabel.agent.api.annotation.Condition
import com.embabel.agent.core.AgentScope
import com.embabel.common.core.validation.ValidationError
import com.embabel.common.core.validation.ValidationErrorCodes
import com.embabel.common.core.validation.ValidationLocation
import com.embabel.common.core.validation.ValidationResult
import com.embabel.common.core.validation.ValidationSeverity
import com.embabel.common.util.loggerFor
import org.springframework.beans.factory.InitializingBean
import org.springframework.beans.factory.getBeansWithAnnotation
import org.springframework.context.ApplicationContext
import org.springframework.stereotype.Component
import org.springframework.util.ReflectionUtils
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Validator that checks the fundamental structure of agent definitions.
 *
 * Ensures that each agent has at least one goal, action, or condition defined,
 * and validates that action and condition method signatures are correct and conform to expected patterns.
 *
 * Specific checks include:
 * - Detecting empty agents (no actions, conditions, or goals)
 * - Enforcing that agents have at least one goal
 * - Verifying that action and condition methods have valid parameter signatures
 *
 * Reports detailed validation errors for structural issues, helping ensure that only well-formed
 * agents are registered or used in the system.
 */
@Component
class DefaultAgentStructureValidator(
    val context: ApplicationContext,
) : InitializingBean, AgentStructureAgentValidator {

    private val logger = loggerFor<DefaultAgentStructureValidator>()

    /**
     * Immutable per-class reflection metadata, memoized so reflective scans
     * happen at most once per class rather than on every validation call.
     */
    private class ClassStructure(
        val annotatedActionMethodCount: Int,
        val annotatedConditionMethodCount: Int,
        val hasGoalsField: Boolean,
        val hasGoalsMethod: Boolean,
    )

    private val structureCache = ConcurrentHashMap<Class<*>, ClassStructure>()
    private val declaredMethodsByNameCache = ConcurrentHashMap<Class<*>, Map<String, Method>>()

    private fun structureOf(clazz: Class<*>): ClassStructure =
        structureCache.computeIfAbsent(clazz) { key ->
            val declaredMethods = ReflectionUtils.getDeclaredMethods(key)
            var actionCount = 0
            var conditionCount = 0
            declaredMethods.forEach { method ->
                if (method.isAnnotationPresent(Action::class.java)) {
                    actionCount++
                }
                if (method.isAnnotationPresent(Condition::class.java)) {
                    conditionCount++
                }
            }
            ClassStructure(
                annotatedActionMethodCount = actionCount,
                annotatedConditionMethodCount = conditionCount,
                hasGoalsField = hasDeclaredFieldNamed(key, "goals"),
                hasGoalsMethod = key.methods.any { it.name == "getGoals" },
            )
        }

    /**
     * First declared method per name, preserving [Class.getDeclaredMethods] ordering
     * so lookups are equivalent to a linear `find { it.name == name }` scan.
     */
    private fun declaredMethodsByName(clazz: Class<*>): Map<String, Method> =
        declaredMethodsByNameCache.computeIfAbsent(clazz) { key ->
            val declaredMethods = ReflectionUtils.getDeclaredMethods(key)
            val byName = HashMap<String, Method>(declaredMethods.size + 1)
            declaredMethods.forEach { method ->
                if (!byName.containsKey(method.name)) {
                    byName[method.name] = method
                }
            }
            byName
        }

    /**
     * O(1) lookup for a field declared directly on [clazz], avoiding a full field scan.
     */
    private fun hasDeclaredFieldNamed(clazz: Class<*>, name: String): Boolean =
        try {
            clazz.getDeclaredField(name)
            true
        } catch (_: NoSuchFieldException) {
            false
        }

    override fun afterPropertiesSet() {
        val agentBeans = context.getBeansWithAnnotation<Agent>()
        agentBeans.values.forEach { bean ->
            val clazz = getOriginalClass(bean.javaClass)
            val structure = structureOf(clazz)
            val hasGoals = structure.hasGoalsField || structure.hasGoalsMethod

            if (structure.annotatedActionMethodCount == 0 && structure.annotatedConditionMethodCount == 0 && !hasGoals) {
                val error = ValidationError(
                    code = ValidationErrorCodes.EMPTY_AGENT_STRUCTURE,
                    message = "Agent class '${clazz.name}' has no @Action or @Condition methods and no goals defined. This agent will NOT be registered!",
                    severity = ValidationSeverity.ERROR,
                    location = ValidationLocation(
                        type = "Agent",
                        name = clazz.name,
                        agentName = clazz.name,
                        component = clazz.name
                    )
                )
                logger.debug(error.toString())
            }
        }
    }

    override fun validate(agentScope: AgentScope): ValidationResult {
        val errors = mutableListOf<ValidationError>()

        // Check for methods and goals
        if (agentScope.actions.isEmpty() && agentScope.conditions.isEmpty() && agentScope.goals.isEmpty()) {
            errors.add(
                ValidationError(
                    code = ValidationErrorCodes.EMPTY_AGENT_STRUCTURE,
                    message = "Agent '${agentScope.name}' has no actions, conditions, or goals defined",
                    severity = ValidationSeverity.ERROR,
                    location = ValidationLocation(
                        type = "Agent",
                        name = agentScope.name,
                        agentName = agentScope.name,
                        component = agentScope.name
                    )
                )
            )
        }

        // Validate that the agent has at least one goal
        if (agentScope.goals.isEmpty()) {
            errors.add(
                ValidationError(
                    code = ValidationErrorCodes.MISSING_GOALS,
                    message = "Agent '${agentScope.name}' must have at least one goal defined",
                    severity = ValidationSeverity.ERROR,
                    location = ValidationLocation(
                        type = "Agent",
                        name = agentScope.name,
                        agentName = agentScope.name,
                        component = agentScope.name
                    )
                )
            )
        }

        // Check for duplicate action names in a single pass, preserving first-occurrence order
        val actionNameCounts = LinkedHashMap<String, Int>()
        agentScope.actions.forEach { action ->
            actionNameCounts[action.name] = (actionNameCounts[action.name] ?: 0) + 1
        }
        actionNameCounts.forEach { (name, count) ->
            if (count > 1) {
                errors.add(
                    ValidationError(
                        code = ValidationErrorCodes.DUPLICATE_ACTION_NAME,
                        message = "Agent '${agentScope.name}' has more than one action named '$name'",
                        severity = ValidationSeverity.ERROR,
                        location = ValidationLocation(
                            type = "Action",
                            name = name,
                            agentName = agentScope.name,
                            component = agentScope.name
                        )
                    )
                )
            }
        }

        // Resolve the original class and its declared methods once for all signature checks
        val clazz = getOriginalClass(agentScope.javaClass)
        val declaredMethodsByName = declaredMethodsByName(clazz)

        // Validate action signatures
        agentScope.actions.forEach { action ->
            // Check if the action has any preconditions that require multiple parameters
            val preconditionsWithMultipleParams = action.preconditions.any { (preconditionName, _) ->
                val method = declaredMethodsByName[preconditionName]
                (method?.parameterCount ?: 0) > 1
            }

            if (preconditionsWithMultipleParams) {
                errors.add(
                    ValidationError(
                        code = ValidationErrorCodes.INVALID_ACTION_SIGNATURE,
                        message = "Action '${action.name}' has preconditions with multiple parameters",
                        severity = ValidationSeverity.ERROR,
                        location = ValidationLocation(
                            type = "Action",
                            name = action.name,
                            agentName = agentScope.name,
                            component = agentScope.name
                        )
                    )
                )
            }
        }

        // Validate conditions
        agentScope.conditions.forEach { condition ->
            val method = declaredMethodsByName[condition.name]

            if ((method?.parameterCount ?: 0) > 1) {
                errors.add(
                    ValidationError(
                        code = ValidationErrorCodes.INVALID_CONDITION_SIGNATURE,
                        message = "Condition '${condition.name}' must have at most one parameter",
                        severity = ValidationSeverity.ERROR,
                        location = ValidationLocation(
                            type = "Condition",
                            name = condition.name,
                            agentName = agentScope.name,
                            component = agentScope.name
                        )
                    )
                )
            }
        }

        return ValidationResult(errors.isEmpty(), errors)
    }

    // Unwraps proxy if needed (for classes proxied by Spring)
    private fun getOriginalClass(clazz: Class<*>): Class<*> {
        return if (clazz.name.contains("\$Proxy") || clazz.name.contains("CGLIB")) {
            clazz.superclass ?: clazz
        } else clazz
    }
}
