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
package com.embabel.agent.mcpserver.export

import com.embabel.agent.api.reference.LlmReference
import com.embabel.agent.api.tool.ToolObject
import com.embabel.agent.core.support.safelyGetTools
import com.embabel.agent.spi.support.springai.toSpringToolCallback
import com.embabel.common.util.StringTransformer
import com.embabel.common.util.loggerFor
import org.springframework.ai.tool.ToolCallback
import org.springframework.ai.tool.definition.ToolDefinition

/**
 * Programmatically export MCP tools from Embabel [ToolObject] or [LlmReference].
 */
interface McpToolExport : McpExportToolCallbackPublisher {

    companion object {

        @JvmStatic
        fun fromToolObject(toolObject: ToolObject): McpToolExport =
            fromToolObjects(listOf(toolObject))

        @JvmStatic
        @JvmOverloads
        fun fromToolObjects(
            toolObjects: List<ToolObject>,
            namingStrategy: StringTransformer = StringTransformer.IDENTITY,
        ): McpToolExport {
            val effectiveToolObjects = toolObjects.map { toolObject ->
                toolObject.copy(
                    namingStrategy = StringTransformer(toolObject.namingStrategy, namingStrategy)
                )
            }
            return McpToolExportImpl(
                toolCallbacks = safelyGetTools(effectiveToolObjects)
                    .map { decorate(it.toSpringToolCallback()) },
            )
        }

        @JvmStatic
        @JvmOverloads
        fun fromLlmReference(
            llmReference: LlmReference,
            namingStrategy: StringTransformer = StringTransformer.IDENTITY,
        ): McpToolExport {
            val toolObject = ToolObject(
                objects = llmReference.tools(),
                namingStrategy = llmReference.namingStrategy,
            )
            return fromToolObjects(listOf(toolObject), namingStrategy)
        }

        @JvmStatic
        @JvmOverloads
        fun fromLlmReferences(
            llmReferences: List<LlmReference>,
            namingStrategy: StringTransformer = StringTransformer.IDENTITY,
        ): McpToolExport {
            val toolObjects = llmReferences.map { ref ->
                ToolObject(
                    objects = ref.tools(),
                    namingStrategy = ref.namingStrategy,
                )
            }
            return fromToolObjects(toolObjects, namingStrategy)
        }

        private fun decorate(toolCallback: ToolCallback): ToolCallback {
            return LoggingToolCallback(delegate = toolCallback)
        }

        private class LoggingToolCallback(private var delegate: ToolCallback) : ToolCallback {

            override fun getToolDefinition(): ToolDefinition = delegate.toolDefinition

            override fun call(toolInput: String): String {
                loggerFor<McpToolExport>().info("Calling tool ${delegate.toolDefinition.name()}($toolInput)")
                return delegate.call(toolInput)
            }
        }
    }
}

private class McpToolExportImpl(
    override val toolCallbacks: List<ToolCallback>,
) : McpToolExport {
    override fun infoString(
        verbose: Boolean?,
        indent: Int,
    ): String {
        return "McpToolExportCallbackPublisher with ${toolCallbacks.size} tool callbacks"
    }
}
