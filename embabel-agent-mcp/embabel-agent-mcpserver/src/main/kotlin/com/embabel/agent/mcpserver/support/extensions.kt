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
package com.embabel.agent.mcpserver.support

import io.modelcontextprotocol.server.McpAsyncServer
import io.modelcontextprotocol.server.McpServerFeatures
import io.modelcontextprotocol.server.McpSyncServer
import org.slf4j.LoggerFactory
import java.lang.invoke.MethodHandles

private val logger = LoggerFactory.getLogger(McpAsyncServer::class.java)

private const val TOOLS_FIELD_NAME = "tools"

/**
 * Get the names of the tools registered with the given MCP async server.
 *
 * The MCP SDK keeps registered tool specifications in a private `tools` field and only exposes
 * an asynchronous `listTools()` stream, so the field is read via a [MethodHandles] private
 * lookup. Unlike `AccessibleObject.setAccessible(true)`, private lookups stay legal under strong
 * encapsulation (JEP 500 / JDK 26+) and never mutate the field.
 *
 * If the field cannot be read, an empty list is returned and a warning is logged.
 */
fun McpAsyncServer.toolNames(): List<String> {
    try {
        val lookup = MethodHandles.privateLookupIn(javaClass, MethodHandles.lookup())
        val toolsField = javaClass.getDeclaredField(TOOLS_FIELD_NAME)
        val getter = lookup.unreflectGetter(toolsField)
        return toolNamesOf(getter.invokeWithArguments(this))
    } catch (t: Throwable) {
        logger.warn("Failed to get tools from MCP async server: {}", t.message, t)
    }
    return emptyList()
}

/**
 * Extracts registered tool names from the raw contents of the MCP async server `tools` field,
 * which may be either an [Iterable] or a [Map] of
 * [McpServerFeatures.AsyncToolSpecification] instances.
 *
 * Exposed for deterministic verification without needing a live MCP server instance.
 */
fun toolNamesOf(tools: Any?): List<String> = when (tools) {
    is Iterable<*> -> tools.mapNotNull { toolNameOf(it) }
    is Map<*, *> -> tools.values.mapNotNull { toolNameOf(it) }
    else -> emptyList()
}

private fun toolNameOf(specification: Any?): String? =
    (specification as? McpServerFeatures.AsyncToolSpecification)?.tool?.name()

/**
 * Retrieves the names of tools registered with this MCP sync server.
 *
 * Delegates to the underlying async server's `toolNames()` extension.
 *
 * @return a list of tool names registered with the async server
 */
fun McpSyncServer.toolNames(): List<String> = this.asyncServer.toolNames()
