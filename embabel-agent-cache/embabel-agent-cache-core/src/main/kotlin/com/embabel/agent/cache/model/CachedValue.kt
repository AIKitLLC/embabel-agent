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
package com.embabel.agent.cache.model

/**
 * An opaque, versioned payload stored in a region.
 *
 * The cache layer never interprets payload. Callers that need to filter or
 * index without deserializing should promote the relevant fields into
 * metadata, which backends with native query support may index.
 *
 * @param payload serialized bytes
 * @param version monotonic version used for optimistic concurrency
 * @param contentType media type of payload, for example `application/json`
 * @param metadata small string-valued attributes describing the payload
 */
data class CachedValue(
    val payload: ByteArray,
    val version: Long,
    val contentType: String,
    val metadata: Map<String, String> = emptyMap(),
) {

    override fun equals(other: Any?): Boolean =
        this === other ||
                other is CachedValue &&
                version == other.version &&
                contentType == other.contentType &&
                payload.contentEquals(other.payload) &&
                metadata == other.metadata

    override fun hashCode(): Int {
        var result = payload.contentHashCode()
        result = 31 * result + version.hashCode()
        result = 31 * result + contentType.hashCode()
        result = 31 * result + metadata.hashCode()
        return result
    }
}
