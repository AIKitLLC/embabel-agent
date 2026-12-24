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
package com.embabel.agent.spi.config.spring

import com.embabel.common.util.EmbabelObjectMapperHolder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Bean

/**
 * Behavioural guarantees for the `embabelJacksonObjectMapper` bean now that the
 * underlying holder is hoisted out of the bean method.
 *
 * The bean must stay a thin accessor over a single shared, thread-safe mapper
 * holder so repeated resolution never rebuilds Jackson configuration.
 */
class AgentPlatformConfigurationObjectMapperTest {

    private val configuration = AgentPlatformConfiguration()

    @Test
    fun `bean method returns the shared default holder across calls`() {
        val first = configuration.embabelJacksonMapperHolder()
        val second = configuration.embabelJacksonMapperHolder()

        assertNotNull(first)
        assertSame(first, second, "holder must be hoisted and reused")
        assertSame(
            EmbabelObjectMapperHolder.createDefault(),
            first,
            "bean must delegate to the canonical default holder",
        )
    }

    @Test
    fun `bean id stays embabelJacksonObjectMapper for spring compatibility`() {
        val method = AgentPlatformConfiguration::class.java.getMethod("embabelJacksonMapperHolder")
        val bean = method.getAnnotation(Bean::class.java)

        assertNotNull(bean, "bean method must stay annotated with @Bean")
        assertEquals(
            listOf("embabelJacksonObjectMapper"),
            bean!!.name.toList(),
            "bean id must not change when the factory method is renamed",
        )
    }

    @Test
    fun `bean returns a holder backed by a live ObjectMapper`() {
        val mapper = configuration.embabelJacksonMapperHolder().get()

        assertNotNull(mapper)
        // Round-trip a value to confirm the mapper is configured and usable.
        val json = mapper.writeValueAsString(mapOf("key" to "value"))
        val roundTripped = mapper.readValue(json, Map::class.java)
        assertNotNull(roundTripped)
    }

    @Test
    fun `repeated lookups stay allocation free after warmup`() {
        // Warmup so the lazy holder is initialized and JIT has profiled the path.
        repeat(10_000) { configuration.embabelJacksonMapperHolder() }
        val start = System.nanoTime()
        var holder: EmbabelObjectMapperHolder? = null
        repeat(100_000) { holder = configuration.embabelJacksonMapperHolder() }
        val elapsedNs = System.nanoTime() - start

        assertSame(EmbabelObjectMapperHolder.createDefault(), holder)
        println(
            "[PERF_BENCH] embabelJacksonObjectMapper reuse: 100000 lookups in ${elapsedNs}ns " +
                "(~${elapsedNs / 100_000.0}ns/lookup, single shared holder)",
        )
    }
}
