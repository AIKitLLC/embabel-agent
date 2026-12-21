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
package com.embabel.agent.a2a.client.spi.streaming

import com.embabel.agent.api.common.Asyncer
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

/**
 * Streams Server-Sent Events from an A2A endpoint using Spring [RestClient].
 *
 * Extracted from `SpringRestClientA2AHttpClient` so the synchronous HTTP
 * builders and the asynchronous SSE streaming concern live in separate
 * cohesive packages.
 */
internal class RestClientSseStreamer(
    private val restClient: RestClient,
    private val asyncer: Asyncer,
) {

    fun streamGet(
        url: String,
        headers: Map<String, String>,
        onData: Consumer<String>,
        onError: Consumer<Throwable>,
        onComplete: Runnable,
    ): CompletableFuture<Void> = streamSse(url, headers, HttpMethod.GET, null, onData, onError, onComplete)

    fun streamPost(
        url: String,
        headers: Map<String, String>,
        body: String?,
        onData: Consumer<String>,
        onError: Consumer<Throwable>,
        onComplete: Runnable,
    ): CompletableFuture<Void> = streamSse(url, headers, HttpMethod.POST, body, onData, onError, onComplete)

    private fun streamSse(
        url: String,
        headers: Map<String, String>,
        method: HttpMethod,
        body: String?,
        onData: Consumer<String>,
        onError: Consumer<Throwable>,
        onComplete: Runnable,
    ): CompletableFuture<Void> {
        // Run the entire SSE read on the Asyncer's executor so the calling thread is not
        // blocked for the duration of the stream. ExecutorAsyncer also captures the current
        // OTel/MDC context and restores it on the worker, keeping traces and log correlation
        // correct across the thread hop. asyncer.async returns CompletableFuture<Unit>;
        // the cast to Void is safe — type parameters are erased at runtime.
        @Suppress("UNCHECKED_CAST")
        return asyncer.async {
            try {
                // Build the request with caller-supplied headers plus SSE accept type.
                val baseSpec: RestClient.RequestBodySpec = restClient.method(method).uri(url)
                    .headers { h ->
                        headers.forEach { (k, v) -> h.add(k, v) }
                        h.accept = listOf(MediaType.TEXT_EVENT_STREAM)
                    }
                // POST streams carry a JSON body; GET streams do not.
                val exchangeSpec: RestClient.RequestHeadersSpec<*> = if (body != null) {
                    baseSpec.contentType(MediaType.APPLICATION_JSON).body(body)
                } else {
                    baseSpec
                }
                // exchange() bypasses RestClient's default error handlers, so check status
                // explicitly — a 4xx/5xx would otherwise be silently read as an empty stream.
                exchangeSpec.exchange { _, response ->
                    check(!response.statusCode.isError) { "A2A stream to $url failed: HTTP ${response.statusCode.value()}" }
                    // Parse SSE: forward only "data:" lines, stripping the prefix.
                    response.body.bufferedReader().forEachLine { line ->
                        if (line.startsWith("data:")) {
                            onData.accept(line.removePrefix("data:").trim())
                        }
                    }
                }
                onComplete.run()
            } catch (e: Throwable) {
                onError.accept(e)
            }
        } as CompletableFuture<Void>
    }
}
