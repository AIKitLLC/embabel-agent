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
package com.embabel.agent.rag.model

typealias HierarchicalContentElement = com.embabel.agent.rag.model.document.hierarchy.HierarchicalContentElement
typealias ContentRoot = com.embabel.agent.rag.model.document.hierarchy.ContentRoot
typealias Section = com.embabel.agent.rag.model.document.hierarchy.Section
typealias NavigableSection = com.embabel.agent.rag.model.document.hierarchy.NavigableSection
typealias ContainerSection = com.embabel.agent.rag.model.document.hierarchy.ContainerSection
typealias LeafSection = com.embabel.agent.rag.model.document.hierarchy.LeafSection
typealias NavigableContainerSection = com.embabel.agent.rag.model.document.navigation.NavigableContainerSection
typealias SectionPlace = com.embabel.agent.rag.model.document.navigation.SectionPlace
typealias DefaultMaterializedContainerSection = com.embabel.agent.rag.model.document.navigation.DefaultMaterializedContainerSection
typealias NavigableDocument = com.embabel.agent.rag.model.document.navigation.NavigableDocument
typealias MaterializedDocument = com.embabel.agent.rag.model.document.navigation.MaterializedDocument
typealias ChunkStructure = com.embabel.agent.rag.model.document.ChunkStructure
typealias Chunk = com.embabel.agent.rag.model.document.chunk.Chunk
typealias Source = com.embabel.agent.rag.model.document.chunk.Source
typealias Fact = com.embabel.agent.rag.model.document.chunk.Fact
