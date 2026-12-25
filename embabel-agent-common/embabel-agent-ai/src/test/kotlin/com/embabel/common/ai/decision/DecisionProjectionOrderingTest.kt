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
package com.embabel.common.ai.decision

import com.embabel.common.ai.classification.ModelProvenance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class DecisionProjectionOrderingTest {

    private fun proposition(name: String): PropositionQuestionSpec =
        Questions.named(name).proposition("Is $name true?").build()

    private val first = proposition("first")
    private val second = proposition("second")
    private val spec = DecisionSpec.of(first, second)

    @Test
    fun `answeredValues keeps answer order and cannot be modified`() {
        val provenance = ModelProvenance("jev-latest", "typesafe")
        val response = DecisionResponse.builder(spec)
            .answer(first, PropositionResult.Answered(true, provenance, 0.9))
            .answer(second, PropositionResult.Answered(false, provenance, 0.8))
            .build()

        val values = DecisionProjection.answeredValues(response)

        assertEquals(listOf("first", "second"), values.keys.toList())
        assertEquals(mapOf("first" to true, "second" to false), values)
        @Suppress("UNCHECKED_CAST")
        val mutable = values as MutableMap<String, Any>
        assertThrows(UnsupportedOperationException::class.java) { mutable["third"] = "x" }
    }
}
