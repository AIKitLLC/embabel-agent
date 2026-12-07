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
package com.embabel.agent.spi.support.persistence

import com.embabel.agent.core.AgentProcessStatusCode
import com.embabel.agent.core.Budget
import com.embabel.agent.core.EmbeddingInvocation
import com.embabel.agent.core.LlmInvocation
import com.embabel.agent.core.ProcessOptions
import com.embabel.agent.core.Usage
import com.embabel.agent.core.hitl.ConfirmationRequest
import com.embabel.agent.core.persistence.AgentProcessPersistenceException
import com.embabel.agent.core.support.ConcurrentAgentProcess
import com.embabel.agent.core.support.DslWaitingAgent
import com.embabel.agent.core.support.InMemoryBlackboard
import com.embabel.agent.core.support.SimpleAgentProcess
import com.embabel.agent.domain.io.UserInput
import com.embabel.agent.spi.support.DefaultPlannerFactory
import com.embabel.agent.test.integration.IntegrationTestUtils.dummyPlatformServices
import com.embabel.common.ai.model.EmbeddingServiceMetadata
import com.embabel.common.ai.model.LlmMetadata
import com.embabel.common.ai.model.PricingModel
import com.embabel.common.util.EmbabelObjectMapperHolder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class AgentProcessSnapshotRestorerTest {

    private val objectMapper = EmbabelObjectMapperHolder.createDefault().get()
    private val blackboardSnapshotter = InMemoryBlackboardSnapshotter(
        BlackboardEntrySerializerResolver(
            serializers = emptyList(),
            fallback = JacksonBlackboardEntrySerializer(objectMapper),
        )
    )
    private val snapshotFactory = AgentProcessSnapshotFactory(blackboardSnapshotter)
    private val restorer = AgentProcessSnapshotRestorer(blackboardSnapshotter)

    @Test
    fun `restores simple process state and blackboard`() {
        val original = waitingProcess()
        val snapshot = snapshotFactory.snapshot(original, version = 1)

        val restored = restorer.restore(
            snapshot = snapshot,
            agents = listOf(DslWaitingAgent),
            platformServices = dummyPlatformServices(),
        )

        assertEquals(snapshot.processId, restored.id)
        assertEquals(snapshot.parentId, restored.parentId)
        assertEquals(DslWaitingAgent.name, restored.agent.name)
        assertEquals(AgentProcessStatusCode.WAITING, restored.status)
        assertEquals(snapshot.history, restored.history)
        assertTrue(restored.blackboard.objects.any { it is ConfirmationRequest<*> })
    }

    @Test
    fun `restores concurrent process implementation`() {
        val original = waitingConcurrentProcess()
        val snapshot = snapshotFactory.snapshot(original, version = 1)

        val restored = restorer.restore(
            snapshot = snapshot,
            agents = listOf(DslWaitingAgent),
            platformServices = dummyPlatformServices(),
        )

        assertTrue(restored is ConcurrentAgentProcess)
        assertEquals(snapshot.processImplementationClassName, restored.javaClass.name)
        assertEquals(AgentProcessStatusCode.WAITING, restored.status)
        assertEquals(snapshot.history, restored.history)
    }

    @Test
    fun `rejects unknown agent`() {
        val snapshot = snapshotFactory.snapshot(waitingProcess(), version = 1)

        assertThrows(AgentProcessPersistenceException::class.java) {
            restorer.restore(
                snapshot = snapshot.copy(agentName = "missing"),
                agents = emptyList(),
                platformServices = dummyPlatformServices(),
            )
        }
    }

    @Test
    fun `rejects unsupported process implementation`() {
        val snapshot = snapshotFactory.snapshot(waitingProcess(), version = 1)

        assertThrows(AgentProcessPersistenceException::class.java) {
            restorer.restore(
                snapshot = snapshot.copy(processImplementationClassName = "example.UnsupportedProcess"),
                agents = listOf(DslWaitingAgent),
                platformServices = dummyPlatformServices(),
            )
        }
    }

    @Test
    fun `restored process retains prior LLM and embedding cost and enforces budget`() {
        val original = waitingProcess(processOptions = ProcessOptions(budget = Budget(cost = 1.0)))
        original.recordLlmInvocation(llmInvocation(costUsd = 0.85))
        original.recordEmbeddingInvocation(embeddingInvocation(costUsd = 0.05))
        assertEquals(0.90, original.totalCost(), 1e-9)

        val serializer = JacksonAgentProcessStateSerializer(objectMapper)
        val roundTripped = serializer.deserialize(serializer.serialize(snapshotFactory.snapshot(original, version = 1)))

        val restored = restorer.restore(
            snapshot = roundTripped,
            agents = listOf(DslWaitingAgent),
            platformServices = dummyPlatformServices(),
        )

        assertEquals(0.90, restored.totalCost(), 1e-9)
        assertNull(restored.processOptions.processControl.earlyTerminationPolicy.shouldTerminate(restored))

        restored.recordLlmInvocation(llmInvocation(costUsd = 0.15))
        assertEquals(1.05, restored.totalCost(), 1e-9)
        assertNotNull(
            restored.processOptions.processControl.earlyTerminationPolicy.shouldTerminate(restored),
            "Combined spend ($1.05) should trigger the $1.00 budget limit after restore",
        )
    }

    @Test
    fun `cost accumulates across multiple snapshot and restore cycles`() {
        val original = waitingProcess()
        original.recordLlmInvocation(llmInvocation(costUsd = 0.30))

        val restoredOnce = restorer.restore(
            snapshot = snapshotFactory.snapshot(original, version = 1),
            agents = listOf(DslWaitingAgent),
            platformServices = dummyPlatformServices(),
        )
        restoredOnce.recordLlmInvocation(llmInvocation(costUsd = 0.20))
        restoredOnce.recordEmbeddingInvocation(embeddingInvocation(costUsd = 0.05))

        val restoredTwice = restorer.restore(
            snapshot = snapshotFactory.snapshot(restoredOnce, version = 2),
            agents = listOf(DslWaitingAgent),
            platformServices = dummyPlatformServices(),
        )

        assertEquals(0.55, restoredTwice.totalCost(), 1e-9)
    }

    @Test
    fun `parent and child snapshots preserve own cost without double counting`() {
        val originalPlatform = dummyPlatformServices()
        val parent = waitingProcess(id = "parent-1", platformServices = originalPlatform)
        val child = waitingProcess(id = "child-1", parentId = parent.id, platformServices = originalPlatform)
        originalPlatform.agentProcessRepository.save(parent)
        originalPlatform.agentProcessRepository.save(child)

        parent.recordLlmInvocation(llmInvocation(costUsd = 0.40))
        child.recordLlmInvocation(llmInvocation(costUsd = 0.50))
        assertEquals(0.90, parent.totalCost(), 1e-9)

        val parentSnapshot = snapshotFactory.snapshot(parent, version = 1)
        val childSnapshot = snapshotFactory.snapshot(child, version = 1)
        assertEquals(0.40, parentSnapshot.priorCost, 1e-9, "Parent snapshot should store only its own spend")
        assertEquals(0.50, childSnapshot.priorCost, 1e-9, "Child snapshot should store only its own spend")

        val restoredPlatform = dummyPlatformServices()
        val restoredParent = restorer.restore(parentSnapshot, listOf(DslWaitingAgent), restoredPlatform)
        val restoredChild = restorer.restore(childSnapshot, listOf(DslWaitingAgent), restoredPlatform)
        restoredPlatform.agentProcessRepository.save(restoredParent)
        restoredPlatform.agentProcessRepository.save(restoredChild)

        assertEquals(0.50, restoredChild.totalCost(), 1e-9)
        assertEquals(0.90, restoredParent.totalCost(), 1e-9)
    }

    @Test
    fun `legacy snapshot JSON without priorCost deserializes as zero`() {
        val original = waitingProcess()
        val serializer = JacksonAgentProcessStateSerializer(objectMapper)
        val serialized = serializer.serialize(snapshotFactory.snapshot(original, version = 1))
        val legacyJson = String(serialized.payload, Charsets.UTF_8)
            .replace(Regex(""""priorCost"\s*:\s*[^,}]+,?\s*"""), "")
            .replace(",}", "}")
        assertTrue(!legacyJson.contains("priorCost"))

        val deserialized = serializer.deserialize(serialized.copy(payload = legacyJson.toByteArray(Charsets.UTF_8)))
        assertEquals(0.0, deserialized.priorCost, 1e-9)

        val restored = restorer.restore(deserialized, listOf(DslWaitingAgent), dummyPlatformServices())
        assertEquals(0.0, restored.totalCost(), 1e-9)
    }

    @Test
    fun `rejects negative or non-finite priorCost on restore`() {
        val snapshot = snapshotFactory.snapshot(waitingProcess(), version = 1)

        assertThrows(IllegalArgumentException::class.java) {
            restorer.restore(snapshot.copy(priorCost = -0.1), listOf(DslWaitingAgent), dummyPlatformServices())
        }
        assertThrows(IllegalArgumentException::class.java) {
            restorer.restore(snapshot.copy(priorCost = Double.NaN), listOf(DslWaitingAgent), dummyPlatformServices())
        }
    }

    private fun llmInvocation(costUsd: Double): LlmInvocation =
        LlmInvocation(
            llmMetadata = LlmMetadata.create(
                name = "test-llm",
                provider = "Test",
                knowledgeCutoffDate = null,
                pricingModel = PricingModel.usdPer1MTokens(costUsd, 0.0),
            ),
            usage = Usage(1_000_000, 0, null),
            timestamp = Instant.now(),
            runningTime = Duration.ZERO,
        )

    private fun embeddingInvocation(costUsd: Double): EmbeddingInvocation =
        EmbeddingInvocation(
            embeddingMetadata = EmbeddingServiceMetadata(
                name = "test-embedding",
                provider = "Test",
                pricingModel = PricingModel.usdPer1MTokens(costUsd, 0.0),
            ),
            usage = Usage(1_000_000, 0, null),
            agentName = DslWaitingAgent.name,
            timestamp = Instant.now(),
            runningTime = Duration.ZERO,
        )

    private fun waitingProcess(
        id: String = "p1",
        parentId: String? = null,
        processOptions: ProcessOptions = ProcessOptions(),
        platformServices: com.embabel.agent.api.common.PlatformServices = dummyPlatformServices(),
    ): SimpleAgentProcess {
        val blackboard = InMemoryBlackboard()
        blackboard += UserInput("Rod")
        return SimpleAgentProcess(
            id = id,
            parentId = parentId,
            agent = DslWaitingAgent,
            processOptions = processOptions,
            blackboard = blackboard,
            platformServices = platformServices,
            plannerFactory = DefaultPlannerFactory,
        ).also {
            assertEquals(AgentProcessStatusCode.WAITING, it.run().status)
        }
    }

    private fun waitingConcurrentProcess(): ConcurrentAgentProcess {
        val blackboard = InMemoryBlackboard()
        blackboard += UserInput("Rod")
        return ConcurrentAgentProcess(
            id = "p-concurrent",
            parentId = null,
            agent = DslWaitingAgent,
            processOptions = ProcessOptions(),
            blackboard = blackboard,
            platformServices = dummyPlatformServices(),
            plannerFactory = DefaultPlannerFactory,
        ).also {
            assertEquals(AgentProcessStatusCode.WAITING, it.run().status)
        }
    }
}
