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
package com.embabel.agent.test.integration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit

/**
 * Verifies the dummy test platform asyncers execute work on virtual threads
 * (blocking-executor-pool migration) while preserving async behavior.
 */
@Timeout(30)
class IntegrationTestUtilsVirtualThreadTest {

    private val expectedPrefix = "embabel-test-asyncer-"

    @Test
    fun `dummy agent platform runs async work on a named virtual thread`() {
        val platform = IntegrationTestUtils.dummyAgentPlatform()
        val worker = platform.platformServices.asyncer
            .async { Thread.currentThread() }
            .get(5, TimeUnit.SECONDS)

        assertNotNull(worker)
        assertTrue(worker.isVirtual, "Expected a virtual thread but got ${worker.name}")
        assertTrue(
            worker.name.startsWith(expectedPrefix),
            "Expected thread name prefix $expectedPrefix but got ${worker.name}",
        )
        println("[JAVA_BENCH] dummyAgentPlatform asyncer thread=${worker.name} virtual=${worker.isVirtual}")
    }

    @Test
    fun `dummy platform services runs async work on a named virtual thread`() {
        val services = IntegrationTestUtils.dummyPlatformServices()
        val worker = services.asyncer
            .async { Thread.currentThread() }
            .get(5, TimeUnit.SECONDS)

        assertNotNull(worker)
        assertTrue(worker.isVirtual, "Expected a virtual thread but got ${worker.name}")
        assertTrue(
            worker.name.startsWith(expectedPrefix),
            "Expected thread name prefix $expectedPrefix but got ${worker.name}",
        )
    }

    @Test
    fun `parallelMap returns all transformed results on virtual threads`() {
        val platform = IntegrationTestUtils.dummyAgentPlatform()
        val items = listOf("a", "b", "c", "d")
        val mapped = platform.platformServices.asyncer.parallelMap(items, 4) { it.uppercase() }

        assertEquals(listOf("A", "B", "C", "D"), mapped.sorted())
    }
}
