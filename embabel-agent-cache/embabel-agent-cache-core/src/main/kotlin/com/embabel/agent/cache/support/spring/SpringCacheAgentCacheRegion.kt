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
package com.embabel.agent.cache.support.spring

import com.embabel.agent.cache.AgentCacheIndex
import com.embabel.agent.cache.AgentCacheRegion
import com.embabel.agent.cache.CacheCapability
import com.embabel.agent.cache.CachedValue
import org.springframework.cache.Cache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * [AgentCacheRegion] over a single Spring [Cache].
 *
 * Index entries share the underlying cache with data entries and are namespaced
 * by [INDEX_KEY_PREFIX], which is therefore reserved.
 */
internal class SpringCacheAgentCacheRegion(
    private val cache: Cache,
) : AgentCacheRegion {

    override val name: String get() = cache.name

    override val capabilities: Set<CacheCapability> = setOf(CacheCapability.SECONDARY_INDEX)

    /**
     * Per-key locks making read-modify-write correct within this JVM. Cross-node
     * races remain possible; see the provider documentation.
     */
    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    override fun get(key: String): CachedValue? =
        cache.get(key, CachedValue::class.java)

    override fun put(key: String, value: CachedValue) {
        cache.put(key, value)
    }

    override fun replace(
        key: String,
        expectedVersion: Long?,
        value: CachedValue,
    ): Boolean {
        val lock = locks.computeIfAbsent(key) { ReentrantLock() }
        lock.lock()
        return try {
            if (get(key)?.version != expectedVersion) {
                false
            } else {
                put(key, value)
                true
            }
        } finally {
            lock.unlock()
        }
    }

    override fun remove(key: String) {
        cache.evict(key)
        locks.remove(key)
    }

    override fun clear() {
        cache.clear()
        locks.clear()
    }

    override fun index(name: String): AgentCacheIndex = SpringCacheAgentCacheIndex(name)

    /**
     * Set-valued index emulated as one companion entry per index key.
     */
    private inner class SpringCacheAgentCacheIndex(
        override val name: String,
    ) : AgentCacheIndex {

        override fun add(indexKey: String, memberKey: String) {
            mutate(indexKey) { it + memberKey }
        }

        override fun remove(indexKey: String, memberKey: String) {
            mutate(indexKey) { it - memberKey }
        }

        override fun members(indexKey: String): Set<String> =
            cache.get(entryKey(indexKey), IndexEntry::class.java)?.members ?: emptySet()

        private fun mutate(
            indexKey: String,
            change: (Set<String>) -> Set<String>,
        ) {
            val key = entryKey(indexKey)
            val lock = locks.computeIfAbsent(key) { ReentrantLock() }
            lock.lock()
            try {
                val updated = change(members(indexKey))
                if (updated.isEmpty()) {
                    cache.evict(key)
                } else {
                    cache.put(key, IndexEntry(updated))
                }
            } finally {
                lock.unlock()
            }
        }

        private fun entryKey(indexKey: String): String = "$INDEX_KEY_PREFIX$name:$indexKey"
    }

    internal data class IndexEntry(
        val members: Set<String>,
    )

    companion object {

        /**
         * Reserved key prefix for emulated index entries. Data keys must not use it.
         */
        const val INDEX_KEY_PREFIX = "embabel.idx:"
    }
}
