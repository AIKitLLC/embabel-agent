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
package com.embabel.agent.cache.support.persistence

import com.embabel.agent.cache.CachedValue
import com.embabel.agent.core.AgentProcessStatusCode
import com.embabel.agent.core.persistence.AgentProcessPersistenceException
import com.embabel.agent.spi.persistence.SerializedAgentProcessSnapshot
import org.springframework.http.MediaType
import java.time.Instant

/**
 * Converts between [SerializedAgentProcessSnapshot] and opaque [CachedValue] entries.
 * The snapshot header travels in [CachedValue.metadata]; caller metadata is namespaced.
 */
internal object SnapshotCacheCodec {

    const val PARENT_ID = "embabel.snapshot.parentId"

    private const val PROCESS_ID = "embabel.snapshot.processId"
    private const val AGENT_NAME = "embabel.snapshot.agentName"
    private const val STATUS = "embabel.snapshot.status"
    private const val CREATED_AT = "embabel.snapshot.createdAt"
    private const val UPDATED_AT = "embabel.snapshot.updatedAt"
    private const val USER_PREFIX = "embabel.user."

    fun toCachedValue(snapshot: SerializedAgentProcessSnapshot): CachedValue =
        CachedValue(
            payload = snapshot.payload,
            version = snapshot.version,
            contentType = snapshot.contentType.toString(),
            metadata = buildMap {
                put(PROCESS_ID, snapshot.processId)
                snapshot.parentId?.let { put(PARENT_ID, it) }
                put(AGENT_NAME, snapshot.agentName)
                put(STATUS, snapshot.status.name)
                put(CREATED_AT, snapshot.createdAt.toString())
                put(UPDATED_AT, snapshot.updatedAt.toString())
                snapshot.metadata.forEach { (key, value) -> put("$USER_PREFIX$key", value) }
            },
        )

    fun toSnapshot(value: CachedValue, regionName: String): SerializedAgentProcessSnapshot =
        SerializedAgentProcessSnapshot(
            processId = value.require(PROCESS_ID, regionName),
            parentId = value.metadata[PARENT_ID],
            agentName = value.require(AGENT_NAME, regionName),
            status = AgentProcessStatusCode.valueOf(value.require(STATUS, regionName)),
            version = value.version,
            contentType = MediaType.parseMediaType(value.contentType),
            payload = value.payload,
            createdAt = Instant.parse(value.require(CREATED_AT, regionName)),
            updatedAt = Instant.parse(value.require(UPDATED_AT, regionName)),
            metadata = value.metadata
                .filterKeys { it.startsWith(USER_PREFIX) }
                .mapKeys { (key, _) -> key.removePrefix(USER_PREFIX) },
        )

    private fun CachedValue.require(key: String, regionName: String): String =
        metadata[key]
            ?: throw AgentProcessPersistenceException(
                "Snapshot in region [$regionName] is missing required metadata [$key]. " +
                        "The stored entry was not written by this store, or the payload format changed."
            )
}
