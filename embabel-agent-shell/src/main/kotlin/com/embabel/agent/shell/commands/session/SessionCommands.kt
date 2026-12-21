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
package com.embabel.agent.shell.commands.session

import com.embabel.agent.api.common.Asyncer
import com.embabel.agent.api.common.autonomy.Autonomy
import com.embabel.agent.api.tool.ToolCallContext
import com.embabel.agent.shell.TerminalServices
import com.embabel.agent.shell.commands.state.ShellState
import com.embabel.agent.spi.logging.ColorPalette
import com.embabel.agent.spi.logging.LoggingPersonality
import com.embabel.chat.Chatbot
import com.embabel.chat.agent.AgentProcessChatbot
import com.embabel.chat.agent.DefaultChatAgentBuilder
import com.embabel.chat.agent.MARVIN
import com.embabel.common.ai.model.LlmOptions
import com.embabel.common.util.color
import org.slf4j.Logger
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.SpringApplication
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.shell.core.command.annotation.Argument
import org.springframework.shell.core.command.annotation.Command
import org.springframework.stereotype.Component
import kotlin.system.exitProcess

/**
 * Session shell commands: blackboard/context lifecycle, chat and exit.
 */
@Component
class SessionCommands(
    private val autonomy: Autonomy,
    private val asyncer: Asyncer,
    private val terminalServices: TerminalServices,
    private val colorPalette: ColorPalette,
    loggingPersonality: LoggingPersonality,
    private val context: ConfigurableApplicationContext,
    private val shellState: ShellState,
    @param:Autowired(required = false)
    private val chatbot: Chatbot? = null,
) {
    private val logger: Logger = loggingPersonality.logger
    private val agentPlatform = autonomy.agentPlatform

    @Command(description = "Clear blackboard")
    fun clear(): String {
        shellState.blackboard = null
        return "Blackboard cleared"
    }

    @Command(
        description = "Set persistent tool call context as key=value pairs, passed to all tools during execution. Example: set-context tenantId=acme,apiKey=secret123",
        name = ["set-context"],
        alias = ["sc"],
    )
    fun setContext(
        @Argument(index = 0, description = "Comma-separated key=value pairs (e.g. tenantId=acme,apiKey=secret). Use 'clear' to reset.", defaultValue = "") context: String,
    ): String {
        if (context.isBlank() || context == "clear") {
            shellState.persistentToolCallContext = ToolCallContext.EMPTY
            return "Tool call context cleared".color(colorPalette.color2)
        }
        shellState.persistentToolCallContext = shellState.parseToolCallContext(context)
        return "Tool call context set: ${shellState.persistentToolCallContext.toMap()}".color(colorPalette.color2)
    }

    @Command(description = "Show current tool call context", name = ["show-context"])
    fun showContext(): String {
        val ctx = shellState.persistentToolCallContext.toMap()
        return if (ctx.isEmpty()) "Tool call context is empty" else "Tool call context: $ctx".color(colorPalette.color2)
    }

    private fun createDefaultChatbot(): Chatbot {
        val persona = MARVIN
        logger.info("Creating default chatbot with persona {}", persona.name)
        val chatAgent = DefaultChatAgentBuilder(autonomy = autonomy, llm = LlmOptions.withAutoLlm(), persona = persona).build()
        return AgentProcessChatbot(agentPlatform = agentPlatform, agentSource = { chatAgent })
    }

    @Command("Chat")
    fun chat(): String {
        fun runChat(): String {
            val chatbot = chatbot ?: createDefaultChatbot()
            val chatSession = chatbot.createSession(user = null, outputChannel = terminalServices.outputChannel(agentPlatform))
            return terminalServices.chat(chatSession = chatSession, welcome = null, colorPalette = colorPalette)
        }
        return if (shellState.redirectLogToFile) {
            val logRestorer = terminalServices.redirectLoggingToFile(filename = "chat-session", dir = System.getProperty("user.dir"))
            try { runChat() } finally { logRestorer() }
        } else runChat()
    }

    @Command(description = "Exit the application", name = ["exit"], alias = ["quit", "bye"])
    fun exit(): String {
        println("Exiting...".color(colorPalette.color2))
        logger.info("Shutting down application...")
        try {
            shellState.agentProcesses.clear()
            asyncer.async {
                Thread.sleep(100)
                exitProcess(SpringApplication.exit(context, { 0 }))
            }
            return "Goodbye!".color(colorPalette.color2)
        } catch (e: Exception) {
            logger.warn("Error during shutdown: ${e.message}")
            return "Goodbye! (with errors)".color(colorPalette.color2)
        }
    }
}
