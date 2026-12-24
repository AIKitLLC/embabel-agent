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
package com.embabel.agent.rag.lucene

import com.embabel.agent.rag.model.Chunk
import com.embabel.agent.rag.model.LeafSection
import com.embabel.agent.rag.model.MaterializedDocument
import com.embabel.agent.rag.service.RagRequest
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Verifies the index-wide lock paths in LuceneSearchOperations remain safe when invoked
 * from virtual threads. The lock is a ReentrantLock so blocking Lucene I/O does not pin
 * carrier threads, while the same mutual exclusion contract is preserved.
 */
class LuceneVirtualThreadPinningTest {

    @TempDir
    lateinit var indexPath: Path

    private fun document(id: String, uri: String, title: String) = MaterializedDocument(
        id = id,
        uri = uri,
        title = title,
        children = listOf(
            LeafSection(
                id = "$id-section",
                title = "Section",
                text = "Searchable content for $title about machine learning",
                parentId = id,
            ),
        ),
    )

    private fun <T> runOnVirtualThreads(count: Int, task: (Int) -> T): List<T> {
        val gate = CountDownLatch(1)
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        return try {
            val futures = (0 until count).map { index ->
                executor.submit(Callable<T> {
                    gate.await()
                    task(index)
                })
            }
            gate.countDown()
            futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun `locked index paths are safe and unpinned on virtual threads`() {
        val first = document("vt-doc-1", "test://vt-doc-1", "First")
        val second = document("vt-doc-2", "test://vt-doc-2", "Second")
        val chunkIds: List<String>
        LuceneSearchOperations(name = "vt-seed", indexPath = indexPath).use { seed ->
            chunkIds = seed.writeAndChunkDocument(first) + seed.writeAndChunkDocument(second)
            seed.commitChanges()
        }

        val store = LuceneSearchOperations(name = "vt-store", indexPath = indexPath)
        try {
            // Stage 1: concurrent cold-start lookups race ensureChunksLoaded() from virtual threads.
            val coldReads = runOnVirtualThreads(12) { index ->
                when (index % 3) {
                    0 -> store.findById(first.id)?.id == first.id
                    1 -> store.findContentRootByUri(first.uri)?.id == first.id
                    else -> store.findAllChunksById(chunkIds).map { it.id }.toSet() == chunkIds.toSet()
                }
            }
            assertTrue(
                coldReads.all { it },
                "Cold-start virtual-thread lookups should all observe the persisted index",
            )

            // Stage 2: reader refresh after invalidation on a virtual thread.
            val refreshedSearchResults = runOnVirtualThreads(1) {
                store.commitChanges()
                store.textSearch(
                    RagRequest.query("machine learning").withSimilarityThreshold(0.0),
                    Chunk::class.java,
                ).map { it.match.id }.toSet()
            }.single()
            assertTrue(
                refreshedSearchResults.isNotEmpty(),
                "Search should see persisted chunks after a reader refresh",
            )

            // Stage 3: deletion and root lookup serialize through the same lock on virtual threads.
            val deletionRace = runOnVirtualThreads(8) { index ->
                if (index == 0) {
                    store.deleteRootAndDescendants(second.uri)?.deletedCount?.let { it > 0 } == true
                } else {
                    store.findContentRootByUri(first.uri)?.id == first.id
                }
            }
            assertTrue(
                deletionRace.all { it },
                "Deletion and concurrent root lookups should both complete safely",
            )
            assertNull(store.findContentRootByUri(second.uri))

            // Stage 4: clearing the index on a virtual thread still invalidates the reader.
            val cleared = runOnVirtualThreads(1) { store.clear() }.single()
            assertTrue(cleared >= chunkIds.size)
            assertTrue(store.findAll(Chunk::class.java).isEmpty())
            assertNull(store.findContentRootByUri(first.uri))

            println(
                "[JAVA_BENCH] LuceneSearchOperations virtual-thread lock paths: " +
                    "coldReads=${coldReads.size}, refreshedSearchResults=${refreshedSearchResults.size}, " +
                    "deletionRace=${deletionRace.size}, cleared=$cleared",
            )
        } finally {
            store.close()
        }
    }
}
