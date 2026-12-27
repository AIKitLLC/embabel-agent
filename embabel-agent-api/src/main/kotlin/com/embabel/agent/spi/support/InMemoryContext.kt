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
package com.embabel.agent.spi.support

import com.embabel.agent.core.Blackboard
import com.embabel.agent.core.Context
import com.embabel.common.util.indent
import com.embabel.common.util.indentLines
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * Simple in-memory implementation of [Context].
 */
class InMemoryContext(
    override var id: String,
) : Context {

    private val _map: MutableMap<String, Any> = ConcurrentHashMap()
    private val _entries: MutableList<Any> = mutableListOf()

    /**
     * Guards [_entries]. A [ReentrantLock] is used instead of a `synchronized` monitor
     * so that virtual threads are never pinned while adding entries or taking a snapshot.
     */
    private val entriesLock = ReentrantLock()

    override fun bind(
        key: String,
        value: Any,
    ) {
        _map[key] = value
        entriesLock.lock()
        try {
            _entries.add(value)
        } finally {
            entriesLock.unlock()
        }
    }

    override fun addObject(value: Any) {
        entriesLock.lock()
        try {
            _entries.add(value)
        } finally {
            entriesLock.unlock()
        }
    }

    private fun snapshotEntries(): List<Any> {
        entriesLock.lock()
        try {
            return _entries.toList() // Return a snapshot to avoid concurrent modification
        } finally {
            entriesLock.unlock()
        }
    }

    override val objects: List<Any>
        get() = snapshotEntries()

    override fun infoString(
        verbose: Boolean?,
        indent: Int,
    ): String {
        // Create snapshots for thread-safe iteration (avoid Kotlin toMap()'s size==1 TOCTOU race)
        val mapSnapshot = HashMap(_map)
        val objectsSnapshot = snapshotEntries()

        return """
            |${javaClass.simpleName}: id=$id
            |map:
            |${mapSnapshot.entries.joinToString(", ").indent(1)}
            |entries:
            |${objectsSnapshot.joinToString(", ").indent(1)}
            |"""
            .trimMargin()
            .indentLines(indent)
    }

    override fun populate(blackboard: Blackboard) {
        // Snapshot _entries before _map to match bind()'s write order (_map then _entries),
        // preventing a concurrently bound value from leaking as an unbound standalone object.
        val entriesSnapshot = snapshotEntries()
        val mapSnapshot = HashMap(_map)
        mapSnapshot.forEach { (k, v) -> blackboard[k] = v }
        val boundValues = mapSnapshot.values.toHashSet()
        entriesSnapshot.filterNot { it in boundValues }.forEach { blackboard.addObject(it) }
    }
}
