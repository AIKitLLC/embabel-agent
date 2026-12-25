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
package com.embabel.agent.spi.expression.spel

import com.embabel.agent.core.Blackboard
import com.embabel.agent.core.expression.LogicalExpression
import com.embabel.common.util.loggerFor
import com.embabel.plan.common.condition.ConditionDetermination
import org.slf4j.event.Level
import org.springframework.expression.Expression
import org.springframework.expression.ExpressionParser
import org.springframework.context.expression.MapAccessor
import org.springframework.expression.spel.SpelEvaluationException
import org.springframework.expression.spel.SpelMessage
import org.springframework.expression.spel.standard.SpelExpressionParser
import org.springframework.expression.spel.support.StandardEvaluationContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Matches variable references that are not preceded by a dot or '#' character and are
 * followed by a property access, whitespace, or a comparison/assignment operator.
 * Compiled once at class-load time rather than on every evaluation.
 */
private val variableReferencePattern =
    Regex("(?<![.#])\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\.|\\s|[><=!])")

private const val MAX_CACHED_EXPRESSIONS = 1024

internal class SpelLogicalExpression(
    private val expression: String,
) : LogicalExpression {

    override fun evaluate(blackboard: Blackboard): ConditionDetermination {
        return try {
            val model = blackboard.expressionEvaluationModel().toMutableMap()

            // Add objects from blackboard by their simple class names (lowercase)
            // This allows expressions like "elephant.age > 20" to work
            blackboard.objects.forEach { obj ->
                val simpleName = obj::class.simpleName?.replaceFirstChar { it.lowercase() }
                if (simpleName != null && !model.containsKey(simpleName)) {
                    model[simpleName] = obj
                }
            }

            val context = StandardEvaluationContext()
            // Allow dot-notation property access on Map objects (e.g., DynamicType payloads)
            context.addPropertyAccessor(mapAccessor)
            // Add all entries as variables to the context in a single copy
            context.setVariables(model)

            // Prefix variables with # in SpEL, so convert expression
            // Only replace the first identifier if it's a variable we know about
            // For example: "elephant.age > 20" becomes "#elephant.age > 20"
            // Track whether any referenced variable is missing from the model —
            // if so, the condition cannot be satisfied and is FALSE.
            var hasMissingVariable = false
            val spelExpression = if (!expression.startsWith("#")) {
                // Find variable references that are not preceded by a dot (property access)
                expression.replace(variableReferencePattern) { matchResult ->
                    val varName = matchResult.value
                    // Check if this is a variable name we have in the model
                    if (model.containsKey(varName)) {
                        "#$varName"
                    } else {
                        hasMissingVariable = true
                        varName
                    }
                }
            } else {
                expression
            }

            // If the expression references variables not on the blackboard,
            // the condition is definitively FALSE — the object doesn't exist,
            // so the condition can't be satisfied. This avoids UNKNOWN results
            // that confuse the GOAP planner when unrelated actions have SpEL
            // preconditions referencing objects not relevant to the current goal.
            if (hasMissingVariable) {
                logger.debug(
                    "SpEL expression '{}' references variable(s) not on blackboard — evaluating as FALSE",
                    expression,
                )
                return ConditionDetermination.FALSE
            }

            when (val result = parse(spelExpression).getValue(context)) {
                is Boolean -> if (result) ConditionDetermination.TRUE else ConditionDetermination.FALSE
                null -> ConditionDetermination.UNKNOWN
                else -> ConditionDetermination.UNKNOWN
            }
        } catch (e: SpelEvaluationException) {
            // If evaluation fails, return UNKNOWN
            val level = when (e.messageCode) {
                SpelMessage.PROPERTY_OR_FIELD_NOT_READABLE_ON_NULL -> {
                    // This is not an error, just means something was null
                    Level.DEBUG
                }

                else -> Level.WARN
            }
            logger.atLevel(level).log(
                "Failed to evaluate SpEL expression '{}': {}",
                expression,
                e.message,
                e,
            )
            ConditionDetermination.UNKNOWN
        } catch (e: Exception) {
            logger.warn(
                "Failed to evaluate SpEL expression '{}': {}",
                expression,
                e.message,
                e,
            )
            ConditionDetermination.UNKNOWN
        }
    }

    companion object {
        private val logger = loggerFor<SpelLogicalExpression>()

        private val parser: ExpressionParser = SpelExpressionParser()

        /**
         * Stateless and thread-safe, so a single instance can be shared across evaluations.
         */
        private val mapAccessor = MapAccessor()

        /**
         * Parsed SpEL expressions are immutable and safe to evaluate concurrently against
         * different evaluation contexts, so they can be reused instead of re-parsed per call.
         * The cache is bounded: past the cap, expressions are parsed without being cached
         * rather than evicting entries (eviction would thrash on hot paths).
         */
        private val parsedExpressions = ConcurrentHashMap<String, Expression>(64)

        private fun parse(spelExpression: String): Expression {
            parsedExpressions[spelExpression]?.let { return it }
            val parsed = parser.parseExpression(spelExpression)
            if (parsedExpressions.size < MAX_CACHED_EXPRESSIONS) {
                parsedExpressions.putIfAbsent(spelExpression, parsed)?.let { return it }
            }
            return parsed
        }
    }
}
