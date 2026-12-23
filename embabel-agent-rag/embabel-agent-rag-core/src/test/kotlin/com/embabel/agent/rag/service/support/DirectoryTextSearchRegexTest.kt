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
package com.embabel.agent.rag.service.support

import com.embabel.agent.rag.model.Chunk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * Deterministic coverage for the regexSearch hot path of [DirectoryTextSearch]:
 * match positions are extracted in a single pass and files without matches are skipped.
 */
class DirectoryTextSearchRegexTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `regexSearch returns only files containing a match`() {
        Files.writeString(tempDir.resolve("a.txt"), "hello foo bar")
        Files.writeString(tempDir.resolve("b.txt"), "nothing to see")

        val search = DirectoryTextSearch(
            tempDir.toString(),
            DirectoryTextSearch.Config(chunkSize = 0),
        )
        val results = search.regexSearch("foo".toRegex(), 10, Chunk::class.java)

        assertEquals(1, results.size)
        assertEquals("a.txt", results.single().match.id)
        assertEquals(1.0, results.single().score)
    }

    @Test
    fun `regexSearch chunks each distinct match position in order`() {
        val filler = "x".repeat(600)
        val content = filler + "foo" + filler + "foo" + filler
        Files.writeString(tempDir.resolve("big.txt"), content)

        val search = DirectoryTextSearch(
            tempDir.toString(),
            DirectoryTextSearch.Config(chunkSize = 200, chunkOverlap = 20),
        )
        val results = search.regexSearch("foo".toRegex(), 10, Chunk::class.java)

        assertEquals(2, results.size)
        assertEquals(listOf("big.txt#0", "big.txt#1"), results.map { it.match.id })
    }
}
