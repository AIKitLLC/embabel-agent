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
package com.embabel.agent.api.common.scope

import com.embabel.agent.api.annotation.support.AgentMetadataReader
import com.embabel.agent.api.common.StuckHandler
import com.embabel.agent.core.Action
import com.embabel.agent.core.AgentPlatform
import com.embabel.agent.core.AgentScope
import com.embabel.agent.core.Condition
import com.embabel.agent.core.Goal

/**
 * Implement by types that can emit agent scope
 */
interface AgentScopeBuilder {

    /**
     * Emit an AgentScope
     */
    fun createAgentScope(): AgentScope

    companion object {

        /**
         * Create an AgentScopeBuilder from an instance of a class annotated with @Agent or @EmbabelComponent
         */
        @JvmStatic
        fun fromInstance(instance: Any): AgentScopeBuilder {
            return FromInstanceAgentScopeBuilder(instance)
        }

        /**
         * Create an AgentScopeBuilder from multiple instances of classes annotated with @Agent or @EmbabelComponent.
         * Combines all actions, goals, and conditions from the provided instances.
         */
        @JvmStatic
        fun fromInstances(vararg instances: Any): AgentScopeBuilder {
            return FromInstancesAgentScopeBuilder(instances.toList())
        }
    }
}

private class FromInstanceAgentScopeBuilder(
    private val instance: Any,
) : AgentScopeBuilder {

    override fun createAgentScope(): AgentScope {
        return AgentMetadataReader().createAgentMetadata(instance)
            ?: throw IllegalArgumentException("$instance does not have agent metadata: @Agent or @EmbabelComponent annotation required")
    }
}

private class FromInstancesAgentScopeBuilder(
    private val instances: List<Any>,
) : AgentScopeBuilder {

    override fun createAgentScope(): AgentScope {
        val reader = AgentMetadataReader()
        // Single pass over the instances: fuses the metadata reads and the
        // flatMap/mapNotNull/toSet pipelines, avoiding intermediate lists and copies.
        val actions = ArrayList<Action>()
        val goals = LinkedHashSet<Goal>()
        val conditions = LinkedHashSet<Condition>()
        var stuckHandlers: MutableList<StuckHandler>? = null

        for (instance in instances) {
            val scope = reader.createAgentMetadata(instance)
                ?: throw IllegalArgumentException("$instance does not have agent metadata: @Agent or @EmbabelComponent annotation required")
            actions.addAll(scope.actions)
            goals.addAll(scope.goals)
            conditions.addAll(scope.conditions)
            val handler = scope.stuckHandler
            if (handler != null) {
                var handlerList = stuckHandlers
                if (handlerList == null) {
                    handlerList = ArrayList(instances.size)
                    stuckHandlers = handlerList
                }
                handlerList.add(handler)
            }
        }

        // Collect all non-null stuck handlers from scopes
        val handlers = stuckHandlers
        val combinedStuckHandler: StuckHandler? = if (handlers == null) {
            null
        } else if (handlers.size == 1) {
            handlers[0]
        } else {
            StuckHandler(*handlers.toTypedArray())
        }

        return AgentScope(
            name = "combined-scope",
            description = "Combined scope from ${instances.size} instances",
            actions = actions,
            goals = goals,
            conditions = conditions,
            stuckHandler = combinedStuckHandler,
        )
    }
}

private class FromPlatformAgentScopeBuilder(
    private val agentPlatform: AgentPlatform,
) : AgentScopeBuilder {

    override fun createAgentScope(): AgentScope {
        return agentPlatform
    }
}
