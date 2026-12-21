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
package com.embabel.agent.shell.commands.info

import com.embabel.agent.api.common.ToolsStats
import com.embabel.agent.api.common.autonomy.*
import com.embabel.agent.core.*
import com.embabel.agent.shell.commands.state.ShellState
import com.embabel.agent.spi.logging.ColorPalette
import com.embabel.common.ai.model.ModelProvider
import com.embabel.common.util.EmbabelObjectMapperHolder
import com.embabel.common.util.bold
import com.embabel.common.util.color
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.shell.core.command.annotation.Argument
import org.springframework.shell.core.command.annotation.Command
import org.springframework.stereotype.Component

/**
 * Read-only informational shell commands: listings, platform info and options display.
 */
@Component
class InfoCommands(
    private val autonomy: Autonomy,
    private val environment: ConfigurableEnvironment,
    private val toolsStats: ToolsStats,
    private val modelProvider: ModelProvider,
    private val embabelObjectMapperHolder: EmbabelObjectMapperHolder,
    private val colorPalette: ColorPalette,
    private val state: ShellState,
) {

    private val agentPlatform: AgentPlatform = autonomy.agentPlatform

    @Command(description = "Show recent agent process runs. This is what actually happened, not just what was planned.")
    fun runs(): String {
        val plans = state.agentProcesses.map {
            "[${it.id}] Goal: ${it.agent.goals.map { g -> g.name }}; usage - ${it.costInfoString(verbose = false)}\n\t\t" +
                    it.history.joinToString("\n\t\t") { h -> h.infoString() }
        }
        return "Recent runs:\n\t${plans.joinToString("\n\t")}"
    }

    @Command(description = "List all active Spring profiles")
    fun profiles(): String {
        val profiles = environment.activeProfiles
        return "Active profiles: ${profiles.joinToString()}"
    }

    @Command("List agents")
    fun agents(): String {
        val agents = agentPlatform.agents()
        if (agents.isEmpty()) {
            return "No agents registered"
        }
        val detail = "${"Agents:".bold()}\n${
            agents
                .joinToString(separator = "\n${"-".repeat(state.lineLength)}\n") {
                    it.infoString(verbose = true, indent = 1)
                }
        }"
        return detail + "\n\nSummary\n${agents.joinToString("\n") { "${it.name}: ${it.description}" }}"
    }

    @Command("List actions")
    fun actions(): String {
        val detail = "${"Actions:".bold()}\n${
            agentPlatform.actions
                .joinToString(separator = "\n") { it.infoString(verbose = true, indent = 1) }
        }"
        return detail + "\n\nSummary\n${agentPlatform.actions.joinToString("\n") { "${it.name}: ${it.description}" }}"
    }

    @Command("List conditions")
    fun conditions(): String {
        return "${"Conditions:".bold()}\n${
            agentPlatform.conditions
                .joinToString(separator = "\n") { it.infoString(verbose = true, indent = 1) }
        }"
    }

    @Command("List goals")
    fun goals(): String {
        return "${"Goals:".bold()}\n${
            agentPlatform.goals
                .joinToString(separator = "\n") { it.infoString(verbose = true, indent = 1) }
        }"
    }

    @Command("Try to choose a goal for a given intent. Show all goal rankings")
    fun chooseGoal(@Argument(index = 0, description = "what the agent system should do") intent: String): String {
        try {
            val goalSeeker = autonomy.createGoalSeeker(
                intent = intent,
                agentScope = agentPlatform,
                goalChoiceApprover = GoalChoiceApprover approveWithScoreOver .8,
                goalSelectionOptions = GoalSelectionOptions(),
            )
            val fmt = goalSeeker.rankings.rankings().joinToString("\n") {
                it.infoString(verbose = true)
            }
            return fmt.color(colorPalette.color2) + "\n" + goalSeeker.agent.infoString(verbose = true)
        } catch (gna: GoalNotApproved) {
            return "Goal not approved. Rankings were:\n${gna.goalRankings.infoString(verbose = true)}"
        } catch (ngf: NoGoalFound) {
            return "No goal found. Rankings were:\n${ngf.goalRankings.infoString(verbose = true)}"
        }
    }

    @Command("Information about the AgentPlatform")
    fun platform(): String = "AgentPlatform: ${agentPlatform.name}"

    @Command(description = "Show last blackboard: The final state of a previous operation", name = ["blackboard"], alias = ["bb"])
    fun blackboard(): String {
        return if (state.blackboard == null) {
            "No blackboard available. Please run a command first."
        } else state.blackboard!!.infoString(verbose = true)
    }

    @Command("List available tool groups")
    fun tools(): String {
        val tgr = agentPlatform.toolGroupResolver
        return String.format(
            "%s: %s: %d available tool groups: %s",
            tgr.javaClass.name,
            tgr.name,
            tgr.availableToolGroups().size,
            "\n\t" + tgr.availableToolGroups()
                .map { tgr.resolveToolGroup(ToolGroupRequirement(it.role)) }
                .mapNotNull { it.resolvedToolGroup }
                .sortedBy { it.metadata.role }
                .joinToString("\n\t") { it.infoString(verbose = true) },
        )
    }

    @Command("Show tool stats")
    fun toolStats(): String {
        return toolsStats.infoString(verbose = true)
    }

    @Command("List available models")
    fun models(): String =
        modelProvider.infoString(true)

    @Command("Show options")
    fun showOptions(): String {
        return embabelObjectMapperHolder.get().writerWithDefaultPrettyPrinter().writeValueAsString(
            state.defaultProcessOptions.copy(blackboard = null)
        ).replace(
            """
            "blackboard" : null
        """.trimIndent(), """
            "blackboard" : <${state.blackboard?.let { "${it.objects.size} entries" } ?: "empty"}>
        """.trimIndent())
            .color(colorPalette.color2)
    }
}
