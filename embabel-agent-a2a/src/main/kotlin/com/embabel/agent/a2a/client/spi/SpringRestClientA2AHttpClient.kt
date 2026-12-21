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
package com.embabel.agent.a2a.client.spi

import com.embabel.agent.a2a.client.spi.http.DeleteBuilderImpl
import com.embabel.agent.a2a.client.spi.http.GetBuilderImpl
import com.embabel.agent.a2a.client.spi.http.PostBuilderImpl
import com.embabel.agent.a2a.client.spi.streaming.RestClientSseStreamer
import com.embabel.agent.api.common.Asyncer
import io.a2a.client.http.A2AHttpClient
import org.springframework.web.client.RestClient

/**
 * [A2AHttpClient] backed by Spring [RestClient].
 *
 * Trace propagation and timeouts come from the [RestClient] passed in, not from this class.
 * The auto-configured `a2aRestClient` is built with the application's
 * [io.micrometer.observation.ObservationRegistry], so with a tracing bridge on the classpath every
 * call carries a W3C `traceparent` header, and it applies the A2A client connect and read timeouts.
 * A [RestClient] built without an observation registry sends no `traceparent`, unless the OTel
 * Java agent instruments it at runtime.
 *
 * Synchronous request/response builders live in
 * [com.embabel.agent.a2a.client.spi.http] and SSE streaming in
 * [com.embabel.agent.a2a.client.spi.streaming]; this class is the
 * stable entry point kept in `spi` for Java callers.
 */
class SpringRestClientA2AHttpClient(
    private val restClient: RestClient,
    private val asyncer: Asyncer,
) : A2AHttpClient {

    private val sseStreamer = RestClientSseStreamer(restClient, asyncer)

    override fun createGet(): A2AHttpClient.GetBuilder = GetBuilderImpl(restClient, sseStreamer)
    override fun createPost(): A2AHttpClient.PostBuilder = PostBuilderImpl(restClient, sseStreamer)
    override fun createDelete(): A2AHttpClient.DeleteBuilder = DeleteBuilderImpl(restClient)
}
