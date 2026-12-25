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
package com.embabel.common.ai.converters

import com.embabel.common.ai.converters.schema.hasUnsupportedJsonSchemaKeywords as schemaHasUnsupportedJsonSchemaKeywords
import com.embabel.common.ai.converters.schema.node.additionalPropertiesNode as nodeAdditionalPropertiesNode
import com.embabel.common.ai.converters.schema.node.itemsNode as nodeItemsNode
import com.embabel.common.ai.converters.schema.node.parseJsonSchema as nodeParseJsonSchema
import com.embabel.common.ai.converters.schema.node.propertiesNode as nodePropertiesNode
import com.embabel.common.ai.converters.schema.node.requiredFieldNames as nodeRequiredFieldNames
import com.embabel.common.ai.converters.schema.node.schemaType as nodeSchemaType
import tools.jackson.databind.JsonNode

typealias JsonResponseText = com.embabel.common.ai.converters.text.JsonResponseText

typealias JsonSchemaProvider = com.embabel.common.ai.converters.output.JsonSchemaProvider

typealias RequiredFieldNormalization = com.embabel.common.ai.converters.output.RequiredFieldNormalization

typealias JacksonOutputConverter<T> = com.embabel.common.ai.converters.output.JacksonOutputConverter<T>

typealias FilteringJacksonOutputConverter<T> = com.embabel.common.ai.converters.output.FilteringJacksonOutputConverter<T>

typealias SchemaGeneratorCustomizer = com.embabel.common.ai.converters.output.SchemaGeneratorCustomizer

typealias EnumAsOneOf = com.embabel.common.ai.converters.output.EnumAsOneOf

typealias EnumConstantDescriptionProvider = com.embabel.common.ai.converters.output.EnumConstantDescriptionProvider

fun parseJsonSchema(schema: String): JsonNode? = nodeParseJsonSchema(schema)

fun JsonNode.schemaType(): String? = this.nodeSchemaType()

fun JsonNode.propertiesNode(): JsonNode? = this.nodePropertiesNode()

fun JsonNode.requiredFieldNames(): Set<String> = this.nodeRequiredFieldNames()

fun JsonNode.additionalPropertiesNode(): JsonNode? = this.nodeAdditionalPropertiesNode()

fun JsonNode.itemsNode(): JsonNode? = this.nodeItemsNode()

fun JsonNode.hasUnsupportedJsonSchemaKeywords(): Boolean = this.schemaHasUnsupportedJsonSchemaKeywords()
