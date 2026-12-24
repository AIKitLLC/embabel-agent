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
package com.embabel.agent.test.http

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class StubChatServerTest {

    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    private fun request(server: StubChatServer, timeout: Duration = Duration.ofSeconds(10)): HttpRequest =
        HttpRequest.newBuilder(URI.create("${server.baseUrl}/chat/completions"))
            .timeout(timeout)
            .GET()
            .build()

    private fun get(server: StubChatServer): HttpResponse<String> =
        client.send(request(server), HttpResponse.BodyHandlers.ofString())

    @Test
    fun `replyingWith serves canned body`() {
        StubChatServer.replyingWith("""{"ok":true}""").use { server ->
            val response = get(server)
            assertEquals(200, response.statusCode())
            assertEquals("""{"ok":true}""", response.body())
            assertEquals("application/json", response.headers().firstValue("Content-Type").orElse(""))
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `replyingInSequence walks script then repeats last`() {
        StubChatServer.replyingInSequence(
            StubChatServer.Reply(500, """{"error":"boom"}"""),
            StubChatServer.Reply(200, """{"ok":true}"""),
        ).use { server ->
            val first = get(server)
            val second = get(server)
            val third = get(server)
            assertEquals(500, first.statusCode())
            assertEquals("""{"error":"boom"}""", first.body())
            assertEquals(200, second.statusCode())
            assertEquals(200, third.statusCode())
            assertEquals("""{"ok":true}""", third.body())
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun `delayed replies run concurrently on virtual threads`() {
        val delay = Duration.ofMillis(200)
        val concurrency = 20
        StubChatServer.replyingAfter(delay, """{"ok":true}""").use { server ->
            val responses = (1..concurrency).map {
                client.sendAsync(request(server), HttpResponse.BodyHandlers.ofString())
            }
            CompletableFuture.allOf(*responses.toTypedArray()).join()
            val statuses = responses.map { it.get().statusCode() }
            assertEquals(List(concurrency) { 200 }, statuses)
            assertEquals(concurrency, server.requestCount)
            println("[JAVA_BENCH] StubChatServer virtual-thread executor: $concurrency concurrent delayed replies served")
        }
    }

    @Test
    fun `close interrupts in-flight delayed reply`() {
        val server = StubChatServer.replyingAfter(Duration.ofSeconds(30), """{"ok":true}""")
        val future = client.sendAsync(request(server, Duration.ofSeconds(30)), HttpResponse.BodyHandlers.ofString())
        Thread.sleep(300)
        server.close()
        val failed = try {
            future.get(5, TimeUnit.SECONDS)
            false
        } catch (_: ExecutionException) {
            true
        } catch (_: TimeoutException) {
            false
        }
        assertTrue(failed, "in-flight delayed reply should fail when server closes and interrupts its virtual thread")
    }
}
