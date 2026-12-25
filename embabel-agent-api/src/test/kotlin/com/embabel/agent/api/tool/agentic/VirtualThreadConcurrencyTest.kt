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
package com.embabel.agent.api.tool.agentic

import com.embabel.agent.api.tool.agentic.playbook.PlaybookState
import com.embabel.agent.api.tool.agentic.simple.DomainAwareSink
import com.embabel.agent.core.support.InMemoryBlackboard
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Deterministic concurrency coverage for the ReentrantLock-based state holders in the
 * agentic tool package. These locks replace monitors so virtual threads contending on
 * shared tool/artifact state never pin carrier threads.
 */
class VirtualThreadConcurrencyTest {

    @Test
    fun `artifact collector is thread-safe across virtual threads`() {
        val collector = ArtifactCollector()
        val threads = 32
        val perThread = 200
        val start = CountDownLatch(1)

        Executors.newVirtualThreadPerTaskExecutor().use { exec ->
            val tasks = (0 until threads).map { t ->
                exec.submit {
                    start.await()
                    for (i in 0 until perThread) {
                        collector.add("a-$t-$i")
                    }
                }
            }
            start.countDown()
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        }

        val artifacts = collector.artifacts
        assertThat(artifacts).hasSize(threads * perThread)
        assertThat(artifacts.toSet()).hasSize(threads * perThread)
        println(
            "[JAVA_BENCH] agentic-artifact-collector-vt: threads=$threads ops=${threads * perThread} collected=${artifacts.size}",
        )
    }

    @Test
    fun `domain tool tracker binds and reads safely across virtual threads`() {
        val tracker = DomainToolTracker(listOf(DomainToolSource(TestUser::class.java)))
        val threads = 16
        val perThread = 25
        val start = CountDownLatch(1)

        Executors.newVirtualThreadPerTaskExecutor().use { exec ->
            val tasks = (0 until threads).map { t ->
                exec.submit {
                    start.await()
                    for (i in 0 until perThread) {
                        tracker.tryBindArtifact(TestUser("$t-$i", "User $t-$i"))
                        tracker.getBoundInstance(TestUser::class.java)
                        tracker.hasBoundInstance(TestUser::class.java)
                    }
                }
            }
            start.countDown()
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        }

        assertThat(tracker.hasBoundInstance(TestUser::class.java)).isTrue()
        assertThat(tracker.getBoundInstance(TestUser::class.java)).isNotNull()
    }

    @Test
    fun `domain tool tracker auto-discovery keeps a single latest binding under concurrency`() {
        val tracker = DomainToolTracker.withAutoDiscovery()
        val threads = 16
        val start = CountDownLatch(1)

        Executors.newVirtualThreadPerTaskExecutor().use { exec ->
            val tasks = (0 until threads).map { t ->
                exec.submit {
                    start.await()
                    tracker.tryBindArtifact(TestUser("$t", "Auto $t"))
                    tracker.tryBindArtifact(TestOrder("order-$t"))
                    tracker.getBoundInstance(TestUser::class.java)
                    tracker.hasBoundInstance(TestOrder::class.java)
                }
            }
            start.countDown()
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        }

        // Auto-discovery clears previous bindings, so at most one binding remains.
        val bound = listOf(TestUser::class.java, TestOrder::class.java)
            .count { tracker.getBoundInstance(it) != null }
        assertThat(bound).isLessThanOrEqualTo(1)
    }

    @Test
    fun `playbook state records concurrent calls and artifacts`() {
        val state = PlaybookState(InMemoryBlackboard())
        val threads = 16
        val perThread = 50
        val start = CountDownLatch(1)

        Executors.newVirtualThreadPerTaskExecutor().use { exec ->
            val tasks = (0 until threads).map { t ->
                exec.submit {
                    start.await()
                    for (i in 0 until perThread) {
                        state.recordToolCall("tool-$t")
                        state.recordArtifact("artifact-$t-$i")
                    }
                }
            }
            start.countDown()
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        }

        assertThat(state.iterationCount).isEqualTo(threads * perThread)
        assertThat(state.calledToolNames).hasSize(threads)
        assertThat(state.artifacts).hasSize(threads * perThread)
        assertThat(state.toContext().iterationCount).isEqualTo(threads * perThread)
    }

    @Test
    fun `domain aware sink records artifacts concurrently`() {
        val backing = mutableListOf<Any>()
        val sink = DomainAwareSink(backing, null)
        val threads = 16
        val perThread = 50
        val start = CountDownLatch(1)

        Executors.newVirtualThreadPerTaskExecutor().use { exec ->
            val tasks = (0 until threads).map { t ->
                exec.submit {
                    start.await()
                    for (i in 0 until perThread) {
                        sink("sink-$t-$i")
                    }
                }
            }
            start.countDown()
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        }

        assertThat(sink.items()).hasSize(threads * perThread)
        assertThat(backing).hasSize(threads * perThread)
    }
}
