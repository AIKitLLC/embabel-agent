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

import com.embabel.agent.core.AgentProcess
import java.util.*

/**
 * Eviction policy for agent process hierarchies in memory-bounded storage.
 *
 * NOTE: This policy is applicable only to in-memory stores where eviction is necessary
 * to prevent memory overflow. Disk or cloud-based storage implementations typically
 * do not require eviction as storage is scalable; cleanup is instead handled via
 * TTL policies, scheduled jobs, or explicit deletion based on retention requirements.
 *
 * Eviction rules:
 * 1. Only evict entire hierarchies (root + all descendants), never partial
 * 2. Only evict if the entire hierarchy is finished (no running processes)
 *
 * This ensures findByParentId always finds active children for kill propagation.
 *
 * @param windowSize Maximum number of root processes to retain
 */
internal class HierarchyAwareEvictionPolicy(private val windowSize: Int) {

    /**
     * Evict oldest finished hierarchies if accessOrder exceeds windowSize.
     *
     * @param accessOrder Queue of root process IDs in access order (oldest first)
     * @param map The process map to evict from
     */
    fun evictIfNeeded(accessOrder: Queue<String>, map: MutableMap<String, AgentProcess>) {
        evictInternal(
            accessOrder = accessOrder,
            peekOldest = { accessOrder.peek() },
            removeOldest = { accessOrder.poll() },
            map = map,
        )
    }

    fun evictIfNeeded(accessOrder: LinkedHashSet<String>, map: MutableMap<String, AgentProcess>) {
        evictInternal(
            accessOrder = accessOrder,
            peekOldest = { accessOrder.firstOrNull() },
            removeOldest = { id -> accessOrder.remove(id) },
            map = map,
        )
    }

    private inline fun evictInternal(
        accessOrder: MutableCollection<String>,
        peekOldest: () -> String?,
        removeOldest: (String) -> Unit,
        map: MutableMap<String, AgentProcess>,
    ) {
        val maxWindow = windowSize.coerceAtLeast(0)
        if (accessOrder.size <= maxWindow) return
        var childrenByParent: Map<String, List<AgentProcess>>? = null
        while (accessOrder.size > maxWindow) {
            val oldestRootId = peekOldest() ?: break
            // Fast path: avoid scanning map.values when the head root is still running.
            val root = map[oldestRootId]
            if (root != null && !root.finished) {
                break
            }
            val index = childrenByParent ?: indexChildrenByParent(map).also { childrenByParent = it }
            if (isHierarchyFinished(oldestRootId, map, index, HashSet())) {
                removeOldest(oldestRootId)
                evictHierarchy(oldestRootId, map, accessOrder, index, HashSet())
            } else {
                // Oldest hierarchy still running - stop eviction attempts
                // to preserve FIFO order and prevent skipping
                break
            }
        }
    }

    private fun indexChildrenByParent(map: Map<String, AgentProcess>): Map<String, List<AgentProcess>> {
        val children = HashMap<String, MutableList<AgentProcess>>()
        for (process in map.values) {
            val parentId = process.parentId ?: continue
            if (parentId == process.id) continue
            children.computeIfAbsent(parentId) { mutableListOf() }.add(process)
        }
        return children
    }

    /**
     * Check if the entire process hierarchy (process + all descendants) is finished.
     * Returns true only if the process AND all its children recursively are finished.
     */
    private fun isHierarchyFinished(
        processId: String,
        map: Map<String, AgentProcess>,
        childrenByParent: Map<String, List<AgentProcess>>,
        visited: MutableSet<String>,
    ): Boolean {
        if (!visited.add(processId)) return true
        val process = map[processId] ?: return true
        if (!process.finished) return false
        return childrenByParent[processId].orEmpty().all {
            isHierarchyFinished(it.id, map, childrenByParent, visited)
        }
    }

    /**
     * Evict an entire process hierarchy (process + all descendants).
     * Must only be called when isHierarchyFinished returns true.
     */
    private fun evictHierarchy(
        processId: String,
        map: MutableMap<String, AgentProcess>,
        accessOrder: MutableCollection<String>,
        childrenByParent: Map<String, List<AgentProcess>>,
        visited: MutableSet<String>,
    ) {
        if (!visited.add(processId)) return
        childrenByParent[processId].orEmpty().forEach { child ->
            evictHierarchy(child.id, map, accessOrder, childrenByParent, visited)
        }
        map.remove(processId)
        accessOrder.remove(processId)
    }
}
