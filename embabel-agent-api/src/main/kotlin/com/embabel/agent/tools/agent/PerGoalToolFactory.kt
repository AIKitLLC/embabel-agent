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
package com.embabel.agent.tools.agent

import com.embabel.agent.api.common.autonomy.AgentProcessExecution
import com.embabel.agent.api.common.autonomy.Autonomy
import com.embabel.agent.api.common.autonomy.ProcessWaitingException
import com.embabel.agent.api.event.AgenticEventListener
import com.embabel.agent.api.tool.Tool
import com.embabel.agent.api.tool.ToolNamingOptions
import com.embabel.agent.api.tool.ToolNamingStrategy
import com.embabel.agent.api.tool.ToolObject
import com.embabel.agent.core.Goal
import com.embabel.agent.core.support.safelyGetToolsFrom
import com.embabel.common.core.types.NamedAndDescribed
import org.slf4j.LoggerFactory

const val CONFIRMATION_TOOL_NAME = "_confirm"

const val FORM_SUBMISSION_TOOL_NAME = "submitFormAndResumeProcess"


/**
 * Communicator for awaiting user input.
 */
interface TextCommunicator {

    /**
     * Produce a response string for the given goal and ProcessWaitingException.
     */
    fun communicateAwaitable(
        goal: NamedAndDescribed,
        pwe: ProcessWaitingException,
    ): String

    /**
     * Communicate the result of an agent process execution.
     */
    fun communicateResult(
        agentProcessExecution: AgentProcessExecution,
    ): String

}

/**
 * Factory that creates tools for each goal in the agent platform.
 * Each invocation will result in a distinct AgentProcess being executed.
 * Multiple instances of this class can be created, each with different configuration,
 * for different purposes.
 * Tools can be exposed to actions or via an MCP server etc.
 * Return a tool for each goal taking user input.
 * If the goal specifies startingInputTypes,
 * add a tool for each of those input types.
 * Add a continue tool for any process that requires user input
 * and is waiting for a form submission.
 *
 * Naming examples (application name `myapp`):
 * - Default ([ToolNamingStrategy.LEGACY_NAME_ONLY]): `com.acme.AgentA.search` -> `myapp_AgentA_search`.
 * - [ToolNamingStrategy.FULLY_QUALIFIED]: `com.acme.AgentA.search` -> `AgentA-search`
 *   (or `AgentA-search-UserInput`, `AgentA-search-Order` for multi-input goals).
 * - Backward-compatibility options ([ToolNamingOptions.nameMappings] and [ToolNamingOptions.publishLegacyAliases]):
 *   pin specific published names or emit unambiguous legacy-named aliases alongside FQN tools during migration.
 */
class PerGoalToolFactory @JvmOverloads constructor(
    private val autonomy: Autonomy,
    applicationName: String,
    private val textCommunicator: TextCommunicator = PromptedTextCommunicator,
    private val goalToolNamingStrategy: GoalToolNamingStrategy = ApplicationNameGoalToolNamingStrategy(
        applicationName
    ),
    private val toolNamingOptions: ToolNamingOptions = ToolNamingOptions.DEFAULT,
) {

    constructor(
        autonomy: Autonomy,
        applicationName: String,
        textCommunicator: TextCommunicator = PromptedTextCommunicator,
        goalToolNamingStrategy: GoalToolNamingStrategy = ApplicationNameGoalToolNamingStrategy(
            applicationName
        ),
        toolNamingStrategy: ToolNamingStrategy,
    ) : this(
        autonomy = autonomy,
        applicationName = applicationName,
        textCommunicator = textCommunicator,
        goalToolNamingStrategy = goalToolNamingStrategy,
        toolNamingOptions = ToolNamingOptions(strategy = toolNamingStrategy),
    )

    private val logger = LoggerFactory.getLogger(PerGoalToolFactory::class.java)

    /**
     * Generic platform tools
     */
    val platformTools: List<Tool> = safelyGetToolsFrom(
        ToolObject(
            DefaultProcessCallbackTools(
                autonomy = autonomy,
                textCommunicator = textCommunicator,
            )
        )
    )

    private val platformToolNames: Set<String> = platformTools.mapTo(hashSetOf()) { it.definition.name }

    /**
     * Tools associated with goals.
     * @param remoteOnly if true, only include tools that are remote.
     * @param listeners additional listeners to be notified of events relating to the created process
     */
    fun goalTools(
        remoteOnly: Boolean,
        listeners: List<AgenticEventListener>,
    ): List<GoalTool<*>> {
        val candidates = mutableListOf<PublishedGoalTool>()
        for (source in goalsToPublish()) {
            val export = source.goal.export
            if (!export.local || (remoteOnly && !export.remote)) {
                continue
            }
            candidates += buildGoalTools(source.goal, listeners, source.ownerName)
        }
        if (candidates.isEmpty()) {
            logger.info("No goals found in agent platform, no tools will be published")
            return emptyList()
        }

        val goalTools = if (toolNamingOptions.isDefault()) {
            candidates.map { it.primaryTool }
        } else {
            assembleNamedGoalTools(candidates, listeners)
        }

        logger.info("{} goal tools found in agent platform: {}", goalTools.size, goalTools)
        return goalTools
    }

    /**
     * All tools including goal tools and platform tools.
     * Returns an empty list when no goal tools are present (callers that still need platform
     * HITL tools can inspect [platformTools] directly).
     *
     * @param remoteOnly if true, only include tools that are remote.
     * @param listeners additional listeners to be notified of events relating to the created process
     */
    fun allTools(
        remoteOnly: Boolean,
        listeners: List<AgenticEventListener>,
    ): List<Tool> {
        val goalTools = goalTools(remoteOnly, listeners)
        return if (goalTools.isEmpty()) {
            logger.warn("No goal tools found, no tools will be published")
            emptyList()
        } else {
            goalTools + platformTools
        }
    }

    /**
     * Create tools for the given goal.
     * There will be one tool for each starting input type of the goal.
     */
    fun toolsForGoal(
        goal: Goal,
        listeners: List<AgenticEventListener>,
    ): List<GoalTool<*>> {
        val ownerName = autonomy.agentPlatform.agents()
            .firstOrNull { agent -> agent.goals.any { it === goal } }
            ?.name
        val candidates = buildGoalTools(goal, listeners, ownerName)
        return if (toolNamingOptions.isDefault()) {
            candidates.map { it.primaryTool }
        } else {
            assembleNamedGoalTools(candidates, listeners)
        }
    }

    private fun buildGoalTools(
        goal: Goal,
        listeners: List<AgenticEventListener>,
        ownerName: String?,
    ): List<PublishedGoalTool> {
        val inputTypes = goal.export.startingInputTypes
        val qualifyInputType =
            toolNamingOptions.strategy == ToolNamingStrategy.FULLY_QUALIFIED && inputTypes.size > 1
        val discriminators = if (qualifyInputType) discriminatorNames(inputTypes) else emptyMap()
        val legacyBaseName = goal.export.name ?: goalToolNamingStrategy.nameForGoal(goal)
        return inputTypes.map { inputType ->
            val discriminator = discriminators[inputType]
            val primaryName = publishedName(goal, ownerName, discriminator, legacyBaseName)
            val primaryTool = GoalTool(
                autonomy = autonomy,
                name = primaryName,
                description = goal.description,
                goal = goal,
                inputType = inputType,
                listeners = listeners,
                textCommunicator = textCommunicator,
            )
            PublishedGoalTool(
                primaryTool = primaryTool,
                legacyName = legacyBaseName,
                goal = goal,
                inputType = inputType,
            )
        }
    }

    private fun assembleNamedGoalTools(
        candidates: List<PublishedGoalTool>,
        listeners: List<AgenticEventListener>,
    ): List<GoalTool<*>> {
        val primaryNames = linkedSetOf<String>()
        for (candidate in candidates) {
            val name = candidate.primaryTool.definition.name
            require(primaryNames.add(name)) {
                "Duplicate published goal tool name '$name' (goal='${candidate.goal.name}'). " +
                    "Use distinct export names or configure embabel.agent.platform.tools.name-mappings."
            }
        }

        val result = ArrayList<GoalTool<*>>(
            if (toolNamingOptions.publishLegacyAliases) candidates.size * 2 else candidates.size
        )
        for (candidate in candidates) {
            result += candidate.primaryTool
        }

        if (!toolNamingOptions.publishLegacyAliases) {
            return result
        }

        val aliasCandidates = candidates.filter { it.primaryTool.definition.name != it.legacyName }
        val legacyNameCounts = aliasCandidates.groupingBy { it.legacyName }.eachCount()
        for (candidate in aliasCandidates) {
            val legacy = candidate.legacyName
            when {
                legacy in primaryNames || legacy in platformToolNames -> {
                    logger.warn(
                        "Skipping backward-compatibility alias '{}' for '{}': name already claimed by a primary or platform tool",
                        legacy,
                        candidate.primaryTool.definition.name,
                    )
                }
                (legacyNameCounts[legacy] ?: 0) > 1 -> {
                    logger.warn(
                        "Skipping ambiguous backward-compatibility alias '{}' for '{}': multiple goals share this legacy name; " +
                            "use FQN names or configure an explicit embabel.agent.platform.tools.name-mappings entry",
                        legacy,
                        candidate.primaryTool.definition.name,
                    )
                }
                else -> {
                    result += GoalTool(
                        autonomy = autonomy,
                        name = legacy,
                        description = candidate.goal.description,
                        goal = candidate.goal,
                        inputType = candidate.inputType,
                        listeners = listeners,
                        textCommunicator = textCommunicator,
                    )
                }
            }
        }
        return result
    }

    /**
     * Compute the published name for a goal tool:
     * 1. Explicit [Goal.export] name is preserved (with `-$discriminator` for multi-input FQN goals).
     * 2. Otherwise [ToolNamingOptions.strategy] produces the legacy or FQN name.
     * 3. Explicit [ToolNamingOptions.nameMappings] overrides take final precedence (fail-fast validated).
     */
    private fun publishedName(
        goal: Goal,
        ownerName: String?,
        discriminator: String?,
        legacyBaseName: String,
    ): String {
        val exportName = goal.export.name
        val computed = when {
            discriminator == null && exportName != null -> validateExportName(exportName)
            discriminator == null -> when (toolNamingOptions.strategy) {
                ToolNamingStrategy.LEGACY_NAME_ONLY -> legacyBaseName
                ToolNamingStrategy.FULLY_QUALIFIED ->
                    ToolNamingStrategy.FULLY_QUALIFIED.nameFor(ownerName, goal.shortName())
            }
            exportName != null -> validateExportName("$exportName-$discriminator")
            else -> ToolNamingStrategy.FULLY_QUALIFIED.nameFor(
                ownerName = ownerName,
                toolName = "${goal.shortName()}-$discriminator",
            )
        }
        return toolNamingOptions.resolveMappedName(
            computedName = computed,
            legacyName = legacyBaseName,
            bareName = goal.shortName(),
        )
    }

    /** The owner already qualifies the name, so `com.acme.Wizard.done` publishes as `done`. */
    private fun Goal.shortName(): String = name.substringAfterLast('.')

    /** Enforce the MCP length limit without rewriting an explicitly configured export name. */
    private fun validateExportName(name: String): String {
        require(name.length <= ToolNamingStrategy.MAX_NAME_LENGTH) {
            "Published tool name '$name' exceeds maximum length of ${ToolNamingStrategy.MAX_NAME_LENGTH} characters"
        }
        return name
    }

    /**
     * Build readable discriminator segments for a goal's starting input types. Types sharing a
     * simple name fall back to a sanitized qualified class name.
     */
    private fun discriminatorNames(inputTypes: Set<Class<*>>): Map<Class<*>, String> {
        val simpleNameCounts = inputTypes.groupingBy { it.simpleName }.eachCount()
        return inputTypes.associateWith { type ->
            if (simpleNameCounts[type.simpleName] == 1 && type.simpleName.isNotBlank()) {
                type.simpleName
            } else {
                ToolNamingStrategy.sanitizeSegment(type.name)
            }
        }
    }

    private fun goalsToPublish(): List<GoalSource> =
        if (toolNamingOptions.strategy == ToolNamingStrategy.FULLY_QUALIFIED) {
            autonomy.agentPlatform.agents().flatMap { agent ->
                agent.goals.map { goal -> GoalSource(agent.name, goal) }
            }
        } else {
            autonomy.agentPlatform.goals.map { goal -> GoalSource(null, goal) }
        }

    private data class GoalSource(
        val ownerName: String?,
        val goal: Goal,
    )

    private data class PublishedGoalTool(
        val primaryTool: GoalTool<*>,
        val legacyName: String,
        val goal: Goal,
        val inputType: Class<*>,
    )
}
