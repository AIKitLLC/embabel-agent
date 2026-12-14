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
package com.embabel.agent.rag.service

import java.time.Duration

/**
 * Implemented by types that add hints to RAG requests.
 * There should be one hint type per class.
 * Examples include HyDE, result compression and DesiredMaxLatency
 */
@Deprecated("RAG pipeline is legacy. Use agentic RAG via ToolishRag.")
typealias RagHint = com.embabel.agent.rag.service.hint.RagHint
typealias ResultCompression = com.embabel.agent.rag.service.hint.ResultCompression
typealias DesiredMaxLatency = com.embabel.agent.rag.service.hint.DesiredMaxLatency
typealias HyDE = com.embabel.agent.rag.service.hint.HyDE
