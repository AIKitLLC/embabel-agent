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
package com.embabel.common.ai.converters.schema.node

import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

private val jsonSchemaObjectMapper = JsonMapper.builder().build()

/**
 * Parse JSON Schema text into a [JsonNode].
 *
 * Returns `null` when the input is not valid JSON.
 */
fun parseJsonSchema(schema: String): JsonNode? =
    runCatching { jsonSchemaObjectMapper.readTree(schema) }.getOrNull()

/**
 * Return the schema `type` value if present.
 */
fun JsonNode.schemaType(): String? = get("type")?.let { if (it.isArray) null else it.asString() }

/**
 * Return the `properties` node if present.
 *
 * This is a raw JSON Schema access helper. It does not interpret provider rules.
 */
fun JsonNode.propertiesNode(): JsonNode? = get("properties")

/**
 * Return the `required` property names declared by the schema.
 *
 * Non-text entries are ignored.
 */
fun JsonNode.requiredFieldNames(): Set<String> {
    val required = get("required")?.takeIf { it.isArray } ?: return emptySet()
    val names = LinkedHashSet<String>(required.size() * 2)
    for (entry in required) {
        if (entry.isString) {
            names.add(entry.asString())
        }
    }
    return names
}

/**
 * Return the `additionalProperties` node if present.
 */
fun JsonNode.additionalPropertiesNode(): JsonNode? = get("additionalProperties")

/**
 * Return the `items` node if present.
 */
fun JsonNode.itemsNode(): JsonNode? = get("items")
