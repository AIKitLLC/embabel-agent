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
package com.embabel.agent.tools.file

import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import javax.annotation.concurrent.ThreadSafe

/**
 * Tracks access context
 */
interface FileAccessLog {
    fun getPathsAccessed(): List<String>
}

/**
 * Represents reads of a file
 */
data class FileReads(
    val path: String,
    val reads: List<Instant> = emptyList(),
    val bytesReceived: Long = 0,
) {

    /** Timestamps of successful reads of this file. */
    val readTimestamps: List<Instant>
        get() = reads

    fun count() = readTimestamps.size
}

/**
 * The FileReadLog can be useful for stats
 * and to understand the context that has been accessed
 */
interface FileReadLog {

    fun flushReads()

    fun recordRead(path: String)

    fun recordRead(
        path: String,
        bytesReceived: Long,
    ) = recordRead(path)

    fun getReads(): List<FileReads>

    fun getPathsRead(): List<String> = getReads().map { it.path }
}

/**
 * In-memory read history grouped by path.
 * An optional backing map must not be modified outside this log.
 */
@ThreadSafe
class DefaultFileReadLog(
    reads: MutableMap<String, FileReads> = mutableMapOf(),
) : FileReadLog {

    private val readHistoryByPath = reads

    private val historyLock = ReentrantLock()

    override fun flushReads() {
        historyLock.lock()
        try {
            readHistoryByPath.clear()
        } finally {
            historyLock.unlock()
        }
    }

    override fun recordRead(path: String) {
        recordRead(path, 0)
    }

    override fun recordRead(
        path: String,
        bytesReceived: Long,
    ) {
        historyLock.lock()
        try {
            val currentReads = readHistoryByPath[path] ?: FileReads(path)
            readHistoryByPath[path] = currentReads.copy(
                reads = currentReads.readTimestamps + Instant.now(),
                bytesReceived = currentReads.bytesReceived + bytesReceived,
            )
        } finally {
            historyLock.unlock()
        }
    }

    override fun getReads(): List<FileReads> {
        historyLock.lock()
        val snapshot = try {
            readHistoryByPath.values.toList()
        } finally {
            historyLock.unlock()
        }
        return snapshot.sortedBy { it.path }
    }
}
