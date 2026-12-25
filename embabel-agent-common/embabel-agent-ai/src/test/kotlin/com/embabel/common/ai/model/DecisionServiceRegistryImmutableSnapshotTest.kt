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
package com.embabel.common.ai.model

import com.embabel.common.ai.classification.ClassificationRequest
import com.embabel.common.ai.classification.ClassificationResult
import com.embabel.common.ai.classification.ClassificationService
import com.embabel.common.ai.decision.DecisionService
import com.embabel.common.ai.decision.PropositionRequest
import com.embabel.common.ai.decision.PropositionResult
import com.embabel.common.ai.model.ServiceSelectionException.Reason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies the registry snapshots keep registration and role insertion order after the
 * legacy collections wrappers were replaced with Kotlin read-only map copies.
 */
class DecisionServiceRegistryImmutableSnapshotTest {

    private class StubDecision(override val name: String, override val provider: String = "TypeSafe") : DecisionService {
        override fun classify(request: ClassificationRequest): ClassificationResult = error("not called")
        override fun assess(request: PropositionRequest): PropositionResult = error("not called")
    }

    private class StubClassifier(override val name: String, override val provider: String = "acme") : ClassificationService {
        override fun classify(request: ClassificationRequest): ClassificationResult = error("not called")
    }

    @Test
    fun `snapshots keep registration and role order`() {
        val first = StubDecision("first-model")
        val second = StubDecision("second-model", "OpenAI")
        val classifier = StubClassifier("clf-1")
        val registry = DecisionServiceRegistry.builder()
            .register("z", first)
            .register("a", second)
            .register("m", classifier)
            .decisionRole("support-triage", "a")
            .decisionRole("review", "z")
            .build()

        assertEquals(listOf("z", "a", "m"), registry.registrationNames())
        assertEquals(listOf("first-model", "second-model", "clf-1"), registry.listServices().map { it.name })

        val error = assertThrows(ServiceSelectionException::class.java) { registry.decisions().byRole("missing") }
        assertEquals(Reason.UNKNOWN_ROLE, error.reason)
        assertTrue(
            error.message!!.contains("Decision roles: {support-triage=a, review=z}"),
            error.message,
        )

        println(
            "[JAVA_BENCH] decision-registry-snapshot: names=${registry.registrationNames()} " +
                "order-preserved=true",
        )
    }

    @Test
    fun `empty registry snapshots stay read only`() {
        val empty = DecisionServiceRegistry.empty()
        assertTrue(empty.registrationNames().isEmpty())
        assertTrue(empty.listServices().isEmpty())
        assertThrows(UnsupportedOperationException::class.java) {
            @Suppress("UNCHECKED_CAST")
            (empty.registrationNames() as MutableList<String>).add("nope")
        }
    }
}
