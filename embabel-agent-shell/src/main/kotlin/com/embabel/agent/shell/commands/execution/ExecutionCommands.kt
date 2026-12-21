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
package com.embabel.agent.shell.commands.execution

import com.embabel.agent.api.common.autonomy.*
import com.embabel.agent.api.tool.ToolCallContext
import com.embabel.agent.core.*
import com.embabel.agent.domain.io.UserInput
import com.embabel.agent.shell.TerminalServices
import com.embabel.agent.shell.commands.info.InfoCommands
import com.embabel.agent.shell.commands.state.ShellState
import com.embabel.agent.shell.render.formatProcessOutput
import com.embabel.agent.spi.logging.ColorPalette
import com.embabel.agent.spi.logging.LoggingPersonality
import com.embabel.common.util.EmbabelObjectMapperHolder
import com.embabel.common.util.color
import org.slf4j.Logger
import org.springframework.shell.core.command.annotation.Argument
import org.springframework.shell.core.command.annotation.Command
import org.springframework.shell.core.command.annotation.Option
import org.springframework.stereotype.Component

/**
 * Execution shell commands: applying process options and running agent processes.
 */
@Component
class ExecutionCommands(
    private val autonomy: Autonomy,
    private val terminalServices: TerminalServices,
    private val embabelObjectMapperHolder: EmbabelObjectMapperHolder,
    private val colorPalette: ColorPalette,
    private val shellState: ShellState,
    private val infoCommands: InfoCommands,
    loggingPersonality: LoggingPersonality,
) {

    private val logger: Logger = loggingPersonality.logger
    private val agentPlatform: AgentPlatform = autonomy.agentPlatform

    fun applyOptions(
        open: Boolean,
        showPrompts: Boolean,
        showLlmResponses: Boolean,
        debug: Boolean,
        useState: Boolean,
        toolDelay: Boolean,
        operationDelay: Boolean,
        showPlanning: Boolean,
    ) {
        shellState.openMode = open
        val verbosity = Verbosity(
            debug = debug,
            showPrompts = showPrompts,
            showLlmResponses = showLlmResponses,
            showPlanning = showPlanning,
        )
        shellState.defaultProcessOptions = ProcessOptions(
            blackboard = if (useState) shellState.blackboard else null,
            verbosity = verbosity,
            processControl = ProcessControl(
                earlyTerminationPolicy = EarlyTerminationPolicy.maxActions(40),
                toolDelay = if (toolDelay) Delay.LONG else Delay.NONE,
                operationDelay = if (operationDelay) Delay.MEDIUM else Delay.NONE,
            )
        )
    }

    @Command("Set options")
    fun setOptions(
        @Option(shortName = 'o', longName = "open", description = "run in open mode, choosing a goal and using all actions that can help achieve it") open: Boolean = false,
        @Option(shortName = 't', longName = "test", description = "run in help mode") test: Boolean = false,
        @Option(shortName = 'p', longName = "showPrompts", description = "show prompts to LLMs") showPrompts: Boolean,
        @Option(shortName = 'r', longName = "showResponses", description = "show LLM responses") showLlmResponses: Boolean = false,
        @Option(shortName = 'd', longName = "debug", description = "show debug info") debug: Boolean = false,
        @Option(shortName = 's', longName = "state", description = "Use existing blackboard") state: Boolean = false,
        @Option(longName = "toolDelay", description = "Tool delay") toolDelay: Boolean = false,
        @Option(longName = "operationDelay", description = "Operation delay") operationDelay: Boolean = false,
        @Option(shortName = 'P', longName = "showPlanning", description = "show detailed planning info", defaultValue = "true") showPlanning: Boolean = true,
    ): String {
        applyOptions(open = open, showPrompts = showPrompts, showLlmResponses = showLlmResponses, debug = debug, useState = state, toolDelay = toolDelay, operationDelay = operationDelay, showPlanning = showPlanning)
        return "Options updated:\nOpen mode:${shellState.openMode}\n${infoCommands.showOptions()}".color(colorPalette.color2)
    }

    @Command("Execute a task. Put the task in double quotes. For example:\n\tx \"Lynda is a scorpio. Find news for her\" -p", name = ["execute"], alias = ["x"])
    fun execute(
        @Argument(index = 0, description = "what the agent system should do") intent: String,
        @Option(shortName = 'o', longName = "open", description = "run in open mode, choosing a goal and using all actions that can help achieve it") open: Boolean = false,
        @Option(shortName = 'p', longName = "showPrompts", description = "show prompts to LLMs") showPrompts: Boolean,
        @Option(shortName = 'r', longName = "showResponses", description = "show LLM responses") showLlmResponses: Boolean = false,
        @Option(shortName = 'd', longName = "debug", description = "show debug info") debug: Boolean = false,
        @Option(shortName = 's', longName = "state", description = "Use existing blackboard") state: Boolean = false,
        @Option(longName = "toolDelay", description = "Tool delay") toolDelay: Boolean = false,
        @Option(longName = "operationDelay", description = "Operation delay") operationDelay: Boolean = false,
        @Option(shortName = 'P', longName = "showPlanning", description = "show detailed planning info", defaultValue = "true") showPlanning: Boolean = true,
        @Option(shortName = 'c', longName = "context", description = "Tool call context as comma-separated key=value pairs (e.g. tenantId=acme,apiKey=secret). Merged with persistent context set via set-context; these values win on conflict.") context: String? = null,
    ): String {
        setOptions(open = open, showPrompts = showPrompts, showLlmResponses = showLlmResponses, debug = debug, state = state, toolDelay = toolDelay, operationDelay = operationDelay, showPlanning = showPlanning)
        val effectiveContext = if (context != null) shellState.persistentToolCallContext.merge(shellState.parseToolCallContext(context)) else shellState.persistentToolCallContext
        val processOptions = if (effectiveContext != ToolCallContext.EMPTY) {
            logger.info("ToolCallContext: {}".color(colorPalette.highlight), effectiveContext.toMap())
            shellState.defaultProcessOptions.withToolCallContext(effectiveContext)
        } else shellState.defaultProcessOptions
        return executeIntent(processOptions = processOptions, intent = intent)
    }

    fun executeIntent(processOptions: ProcessOptions, intent: String): String {
        val opt = if (processOptions.verbosity.debug) {
            embabelObjectMapperHolder.get().writerWithDefaultPrettyPrinter().writeValueAsString(processOptions)
        } else {
            embabelObjectMapperHolder.get().writeValueAsString(processOptions)
        }
        logger.info("Created process options: $opt".color(colorPalette.highlight))
        return runProcess(verbosity = processOptions.verbosity, basis = intent) {
            if (shellState.openMode) {
                logger.info("Executing in open mode: Trying to find appropriate goal and using all actions known to platform that can help achieve it")
                autonomy.chooseAndAccomplishGoal(
                    processOptions = processOptions,
                    goalChoiceApprover = GoalChoiceApprover.APPROVE_ALL,
                    agentScope = agentPlatform,
                    bindings = mapOf("userInput" to UserInput(intent)),
                    goalSelectionOptions = GoalSelectionOptions(),
                )
            } else {
                logger.info("Executing in closed mode: Trying to find appropriate agent")
                autonomy.chooseAndRunAgent(intent = intent, processOptions = processOptions)
            }
        }
    }

    fun runProcess(verbosity: Verbosity, basis: Any, run: () -> AgentProcessExecution): String {
        val errorMessageCannotDoIt = "I'm sorry. I don't know how to do that.\n"
        try {
            val result = run()
            logger.debug("Result: {}\n", result)
            shellState.recordAgentProcess(result.agentProcess)
            return formatProcessOutput(result, colorPalette, embabelObjectMapperHolder.get(), shellState.lineLength)
        } catch (ngf: NoGoalFound) {
            if (verbosity.debug) {
                logger.info("Failed to choose goal: Rankings were: [${ngf.goalRankings.infoString()}] Cutoff was ${autonomy.properties.goalConfidenceCutOff}".color(0xbfb8b8))
            }
            return errorMessageCannotDoIt
        } catch (gna: GoalNotApproved) {
            if (verbosity.debug) {
                logger.info("Goal not approved: Rankings were: [${gna.goalRankings.infoString()}] Cutoff was ${autonomy.properties.goalConfidenceCutOff}".color(0xbfb8b8))
            }
            return errorMessageCannotDoIt
        } catch (naf: NoAgentFound) {
            if (verbosity.debug) {
                logger.info("Failed to choose agent: Rankings were: [${naf.agentRankings.infoString()}] Cutoff was ${autonomy.properties.agentConfidenceCutOff}".color(0xbfb8b8))
            }
            return errorMessageCannotDoIt
        } catch (pese: ProcessExecutionStuckException) {
            pese.agentProcess?.let { shellState.recordAgentProcess(it) }
            return "I'm sorry. I don't know how to proceed.\n"
        } catch (pete: ProcessExecutionTerminatedException) {
            pete.agentProcess?.let { shellState.recordAgentProcess(it) }
            return "The process was terminated. Not my fault.\n\t${pete.detail.color(colorPalette.color2)}\n"
        } catch (pwe: ProcessWaitingException) {
            shellState.recordAgentProcess(pwe.agentProcess)
            val awaitableResponse = terminalServices.handleAwaitable(pwe.awaitable) ?: return "Operation cancelled.\n"
            pwe.awaitable.onResponse(response = awaitableResponse, agentProcess = pwe.agentProcess)
            return runProcess(verbosity, basis) {
                AgentProcessExecution.fromProcessStatus(basis = basis, agentProcess = pwe.agentProcess.run())
            }
        }
    }
}
