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
package com.embabel.common.ai.decision.support

import com.embabel.common.ai.classification.ClassificationRequest
import com.embabel.common.ai.classification.ClassificationResult
import com.embabel.common.ai.classification.ClassificationSpec
import com.embabel.common.ai.classification.ModelProvenance
import com.embabel.common.ai.classification.classificationSpec
import com.embabel.common.ai.decision.Questions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Covers the optimized [StubDecisionService.classify] hot path, where the request's category ids are
 * collected in a single pass into a pre-sized set rather than a chained map/set pipeline.
 */
class StubDecisionServiceClassifyHotPathTest {

    private val provenance = ModelProvenance("stub-model", "stub")
    private val selected = ClassificationResult.Selected("support", provenance)

    private fun request(vararg categoryIds: String): ClassificationRequest =
        ClassificationRequest.of(
            "text",
            classificationSpec {
                asking("Which team?")
                for (id in categoryIds) {
                    category(id, "Category $id")
                }
            },
        )

    @Test
    fun `classify matches scripted category ids regardless of declaration order`() {
        val stub = StubDecisionService.builder("triage-stub")
            .classifying(setOf("billing", "support"), selected)
            .perQuestion()
            .build()

        assertEquals(selected, stub.classify(request("support", "billing")))
        assertEquals(listOf("classify"), stub.calls())
    }

    @Test
    fun `classify matches scripted category ids for many categories`() {
        val ids = (0 until 64).map { "category-$it" }
        val stub = StubDecisionService.builder("wide-stub")
            .classifying(ids.toSet(), selected)
            .perQuestion()
            .build()

        assertEquals(selected, stub.classify(request(*ids.toTypedArray())))
    }

    @Test
    fun `classify prefers the choice scripted for the question name`() {
        val stub = StubDecisionService.builder("triage-stub")
            .choice("team", selected)
            .perQuestion()
            .build()

        val question = Questions.named("team")
            .choice("Which team?")
            .option("support", "Help")
            .build()

        assertEquals(selected, stub.classify(ClassificationRequest.of("text", ClassificationSpec.of(question))))
    }

    @Test
    fun `classify reports the request category ids in declaration order when unscripted`() {
        val stub = StubDecisionService.builder("triage-stub").perQuestion().build()

        val error = assertThrows(IllegalStateException::class.java) {
            stub.classify(request("support", "billing"))
        }
        assertTrue(
            error.message!!.contains("category ids [support, billing]"),
            "Unexpected message: ${error.message}",
        )
    }
}
