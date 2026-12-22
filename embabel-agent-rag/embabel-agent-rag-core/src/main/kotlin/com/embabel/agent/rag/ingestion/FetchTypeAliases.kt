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
package com.embabel.agent.rag.ingestion

/**
 * Compatibility aliases for fetch types moved to
 * [com.embabel.agent.rag.ingestion.fetch].
 * Kotlin callers in this package (including downstream modules
 * sharing the `ingestion` package) continue to resolve the
 * original simple names.
 */
typealias FetchResult = com.embabel.agent.rag.ingestion.fetch.api.FetchResult
typealias ContentFetcher = com.embabel.agent.rag.ingestion.fetch.api.ContentFetcher
typealias ContentMapper = com.embabel.agent.rag.ingestion.fetch.api.ContentMapper
typealias FeedResolver = com.embabel.agent.rag.ingestion.fetch.FeedResolver
typealias HttpContentFetcher = com.embabel.agent.rag.ingestion.fetch.HttpContentFetcher
typealias RoutingContentFetcher = com.embabel.agent.rag.ingestion.fetch.RoutingContentFetcher
typealias RssContentFetcher = com.embabel.agent.rag.ingestion.fetch.RssContentFetcher
typealias RssArticleContentMapper = com.embabel.agent.rag.ingestion.fetch.RssArticleContentMapper
typealias FetchRoute = com.embabel.agent.rag.ingestion.fetch.FetchRoute
typealias FetchRouteType = com.embabel.agent.rag.ingestion.fetch.FetchRouteType
