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
package com.embabel.agent.rag.store

/**
 * Compatibility aliases for the repository contracts that now live in the cohesive
 * subpackages [com.embabel.agent.rag.store.repository],
 * [com.embabel.agent.rag.store.chunking] and [com.embabel.agent.rag.store.embedding].
 *
 * They keep the historical `com.embabel.agent.rag.store` FQNs resolvable for downstream
 * modules while the canonical declarations live in the subpackages.
 */
typealias ContentElementRepositoryInfo = com.embabel.agent.rag.store.repository.ContentElementRepositoryInfo

typealias DocumentDeletionResult = com.embabel.agent.rag.store.repository.DocumentDeletionResult

typealias AbstractChunkingContentElementRepository = com.embabel.agent.rag.store.chunking.AbstractChunkingContentElementRepository

typealias EmbeddingIncompleteException = com.embabel.agent.rag.store.embedding.EmbeddingIncompleteException
