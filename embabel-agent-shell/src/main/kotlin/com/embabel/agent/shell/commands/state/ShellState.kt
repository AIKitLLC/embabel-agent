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
package com.embabel.agent.shell.commands.state

import com.embabel.agent.api.tool.ToolCallContext
import com.embabel.agent.core.AgentProcess
import com.embabel.agent.core.Blackboard
import com.embabel.agent.core.ProcessOptions
import com.embabel.agent.core.Verbosity
import com.embabel.agent.shell.config.ShellProperties
import org.springframework.stereotype.Component

/**
 * Mutable session state shared by shell command helpers.
 */
@Component
class ShellState(shellProperties: ShellProperties) {

    constructor() : this(ShellProperties())

    val lineLength: Int = shellProperties.lineLength

    val redirectLogToFile: Boolean = shellProperties.redirectLogToFile

    val agentProcesses: MutableList<AgentProcess> = mutableListOf()

    var blackboard: Blackboard? = null

    var openMode: Boolean = false

    var persistentToolCallContext: ToolCallContext = ToolCallContext.EMPTY

    var defaultProcessOptions: ProcessOptions = ProcessOptions(
        verbosity = Verbosity(
            debug = false,
            showPrompts = false,
            showLlmResponses = false,
            showPlanning = true,
        )
    )

    fun recordAgentProcess(agentProcess: AgentProcess) {
        agentProcesses.add(agentProcess)
        blackboard = agentProcess.processContext.blackboard
    }

    /**
     * Parse a comma-separated "key=value" string into a [ToolCallContext].
     */
    fun parseToolCallContext(input: String): ToolCallContext {
        if (input.isBlank()) return ToolCallContext.EMPTY
        val map = input.split(",")
            .map { it.trim() }
            .filter { it.contains("=") }
            .associate { entry ->
                val (key, value) = entry.split("=", limit = 2)
                key.trim() to value.trim()
            }
        return ToolCallContext.of(map)
    }
}
