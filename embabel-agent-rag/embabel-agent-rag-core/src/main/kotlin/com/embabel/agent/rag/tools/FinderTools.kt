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
package com.embabel.agent.rag.tools

import com.embabel.agent.api.annotation.LlmTool
import com.embabel.agent.rag.model.Retrievable
import com.embabel.agent.rag.service.FinderOperations
import com.embabel.agent.rag.tools.model.SearchTools
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * Tools to retrieve items by ID from the store.
 */
internal class FinderTools(
    private val finderOperations: FinderOperations,
) : SearchTools {

    private val logger: Logger = LoggerFactory.getLogger(javaClass)

    @LlmTool(description = "Retrieve an item by its ID. Provide the type as a simple class name.")
    fun findById(
        @LlmTool.Param(description = "The ID of the item to retrieve") id: String,
        @LlmTool.Param(description = "The type name (usually simple class name) of the item") typeName: String,
    ): String {
        logger.info("Finding retrievable by id='{}', type='{}'", id, typeName)

        if (!finderOperations.supportsType(typeName)) {
            return "Type '$typeName' is not supported by this store"
        }

        val result = finderOperations.findById<Retrievable>(id, typeName)
        return if (result != null) {
            "Found ${result.javaClass.simpleName} with id '$id': ${result.infoString(verbose = true)}"
        } else {
            "No item found with id '$id' of type '$typeName'"
        }
    }
}
