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
package com.embabel.agent.a2a.client.spi.http

import com.embabel.agent.a2a.client.spi.streaming.RestClientSseStreamer
import io.a2a.client.http.A2AHttpClient
import io.a2a.client.http.A2AHttpResponse
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

/**
 * Synchronous HTTP builders for the Spring [RestClient] A2A transport.
 *
 * Extracted from `SpringRestClientA2AHttpClient` so the synchronous
 * request/response concern lives apart from SSE streaming.
 */
internal abstract class BaseBuilderImpl<T : A2AHttpClient.Builder<T>> : A2AHttpClient.Builder<T> {
    protected var url: String = ""
    protected val headers = mutableMapOf<String, String>()

    @Suppress("UNCHECKED_CAST")
    override fun url(url: String): T = apply { this.url = url } as T

    @Suppress("UNCHECKED_CAST")
    override fun addHeaders(headers: Map<String, String>): T = apply {
        this.headers.putAll(headers)
    } as T

    @Suppress("UNCHECKED_CAST")
    override fun addHeader(name: String, value: String): T = apply {
        headers[name] = value
    } as T
}

internal class GetBuilderImpl(
    private val restClient: RestClient,
    private val sseStreamer: RestClientSseStreamer,
) : BaseBuilderImpl<A2AHttpClient.GetBuilder>(), A2AHttpClient.GetBuilder {
    override fun get(): A2AHttpResponse {
        val response = restClient.get().uri(url)
            .headers { h -> headers.forEach { (k, v) -> h.add(k, v) } }
            .retrieve()
            .toEntity(String::class.java)
        return RestClientResponse(response.statusCode.value(), response.statusCode.is2xxSuccessful, response.body ?: "")
    }

    override fun getAsyncSSE(
        onData: Consumer<String>,
        onError: Consumer<Throwable>,
        onComplete: Runnable,
    ): CompletableFuture<Void> = sseStreamer.streamGet(url, headers, onData, onError, onComplete)
}

internal class PostBuilderImpl(
    private val restClient: RestClient,
    private val sseStreamer: RestClientSseStreamer,
) : BaseBuilderImpl<A2AHttpClient.PostBuilder>(), A2AHttpClient.PostBuilder {
    private var body: String? = null

    override fun body(body: String): A2AHttpClient.PostBuilder = apply { this.body = body }

    override fun post(): A2AHttpResponse {
        val response = restClient.post().uri(url)
            .headers { h -> headers.forEach { (k, v) -> h.add(k, v) } }
            .contentType(MediaType.APPLICATION_JSON)
            .body(body ?: "")
            .retrieve()
            .toEntity(String::class.java)
        return RestClientResponse(response.statusCode.value(), response.statusCode.is2xxSuccessful, response.body ?: "")
    }

    override fun postAsyncSSE(
        onData: Consumer<String>,
        onError: Consumer<Throwable>,
        onComplete: Runnable,
    ): CompletableFuture<Void> = sseStreamer.streamPost(url, headers, body, onData, onError, onComplete)
}

internal class DeleteBuilderImpl(
    private val restClient: RestClient,
) : BaseBuilderImpl<A2AHttpClient.DeleteBuilder>(), A2AHttpClient.DeleteBuilder {
    override fun delete(): A2AHttpResponse {
        val response = restClient.delete().uri(url)
            .headers { h -> headers.forEach { (k, v) -> h.add(k, v) } }
            .retrieve()
            .toEntity(String::class.java)
        return RestClientResponse(response.statusCode.value(), response.statusCode.is2xxSuccessful, response.body ?: "")
    }
}
