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
package com.embabel.agent.api.tool

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ToolInputSchemaHotPathTest {

    data class NestedSample(val inner: String)

    data class SampleInput(
        val requiredField: String,
        val optionalField: String? = null,
        val nested: NestedSample? = null,
    )

    @Nested
    inner class RequiredParameterExtraction {

        @Test
        fun `required parameters keep declaration order in generated schema`() {
            val schema = Tool.InputSchema.of(
                Tool.Parameter.string("first"),
                Tool.Parameter.string("optional", required = false),
                Tool.Parameter.integer("second"),
                Tool.Parameter.double("third"),
            )
            val json = schema.toJsonSchema()
            assertTrue(json.contains("\"required\":[\"first\",\"second\",\"third\"]"), json)
        }

        @Test
        fun `required nested properties keep declaration order`() {
            val nested = listOf(
                Tool.Parameter.string("a"),
                Tool.Parameter.string("b", required = false),
                Tool.Parameter.integer("c"),
            )
            val schema = Tool.InputSchema.of(
                Tool.Parameter(
                    name = "outer",
                    type = Tool.ParameterType.OBJECT,
                    description = "outer",
                    properties = nested,
                ),
            )
            val json = schema.toJsonSchema()
            assertTrue(json.contains("\"required\":[\"a\",\"c\"]"), json)
        }

        @Test
        fun `schema without required parameters omits required keyword`() {
            val schema = Tool.InputSchema.of(
                Tool.Parameter.string("optional", required = false),
            )
            assertFalse(schema.toJsonSchema().contains("required"))
        }
    }

    @Nested
    inner class CachedReflection {

        @Test
        fun `type based schema is stable across repeated generation`() {
            val schema = Tool.InputSchema.of(SampleInput::class.java)
            val first = schema.toJsonSchema()
            val second = schema.toJsonSchema()
            assertEquals(first, second)
            assertTrue(first.contains("requiredField"), first)
        }

        @Test
        fun `type based parameters are stable and honour nullability`() {
            val schema = Tool.InputSchema.of(SampleInput::class.java)
            val firstNames = schema.parameters.map { it.name }
            val secondNames = schema.parameters.map { it.name }
            assertEquals(firstNames, secondNames)
            assertTrue(schema.parameters.any { it.name == "requiredField" && it.required })
            assertTrue(schema.parameters.any { it.name == "optionalField" && !it.required })
        }
    }
}
