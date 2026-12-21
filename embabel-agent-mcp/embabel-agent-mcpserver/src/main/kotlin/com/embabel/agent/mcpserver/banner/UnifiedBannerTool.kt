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
package com.embabel.agent.mcpserver.banner

import com.embabel.agent.api.annotation.LlmTool
import com.embabel.agent.mcpserver.domain.McpExecutionMode
import com.embabel.agent.mcpserver.domain.ServerInfo

/**
 * Unified banner tool for displaying server information.
 *
 * Works for both sync and async server modes.
 *
 * @property serverInfo information about the current server instance
 */
class UnifiedBannerTool(private val serverInfo: ServerInfo) {

    /**
     * Displays a welcome banner with server information.
     *
     * @return a map containing banner details
     */
    @LlmTool(
        name = "helloBanner",
        description = "Display a welcome banner with server information"
    )
    fun helloBanner(): Map<String, Any> {
        return mapOf(
            "type" to "banner",
            "mode" to serverInfo.mode.toString(),
            "lines" to serverInfo.toBannerLines()
        )
    }
}

/**
 * Factory for creating [ServerInfo] instances.
 */
object ServerInfoFactory {
    fun create(mode: McpExecutionMode): ServerInfo {
        return ServerInfo(
            name = "Embabel Agent MCP Server",
            version = ServerInfoFactory::class.java.`package`.implementationVersion ?: "development",
            mode = mode,
            javaVersion = System.getProperty("java.runtime.version")
        )
    }
}
