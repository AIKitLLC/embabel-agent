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
package com.embabel.agent.api.reference

import com.embabel.agent.api.annotation.LlmTool
import com.embabel.agent.api.tool.Tool
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/**
 * Focused tests for [LlmReference.toolPrefix] sanitization and the tool conversion
 * paths that were converted from chained collection allocations to single-pass builds.
 */
class LlmReferenceToolPrefixTest {

    class SampleTools {
        @LlmTool(description = "Echo a value")
        fun echo(value: String): String = value
    }

    private fun reference(name: String) = LlmReference.of(
        name = name,
        description = "description",
        tools = emptyList(),
    )

    @Nested
    inner class ToolPrefixTests {

        @Test
        fun `toolPrefix lowercases and replaces spaces with underscores`() {
            assertThat(reference("My API Reference").toolPrefix()).isEqualTo("my_api_reference")
        }

        @Test
        fun `toolPrefix replaces punctuation digits and pre-existing underscores`() {
            assertThat(reference("docs.v2/beta").toolPrefix()).isEqualTo("docs_v2_beta")
            assertThat(reference("api-v1/2.3").toolPrefix()).isEqualTo("api_v1_2_3")
            assertThat(reference("Already_Ok-42").toolPrefix()).isEqualTo("already_ok_42")
        }

        @Test
        fun `toolPrefix handles leading trailing and repeated separators`() {
            assertThat(reference("  spaced  out  ").toolPrefix()).isEqualTo("__spaced__out__")
            assertThat(reference("!!!").toolPrefix()).isEqualTo("___")
        }

        @Test
        fun `toolPrefix handles empty and already clean names`() {
            assertThat(reference("").toolPrefix()).isEqualTo("")
            assertThat(reference("simplename").toolPrefix()).isEqualTo("simplename")
            assertThat(reference("abc123").toolPrefix()).isEqualTo("abc123")
        }

        @Test
        fun `toolPrefix replaces non ascii characters with underscores`() {
            assertThat(reference("Ünïcode Nâme").toolPrefix()).isEqualTo("_n_code_n_me")
        }

        @Test
        fun `toolPrefix is deterministic across repeated invocations`() {
            val reference = reference("My API Reference")
            val first = reference.toolPrefix()
            repeat(10) {
                assertThat(reference.toolPrefix()).isEqualTo(first)
            }
        }
    }

    @Nested
    inner class ToolConversionTests {

        @Test
        fun `fromToolInstances preserves order of plain tools and expands annotated objects`() {
            val first = Tool.of("first", "First") { Tool.Result.text("1") }
            val second = Tool.of("second", "Second") { Tool.Result.text("2") }

            val reference = LlmReference.fromToolInstances(
                name = "Mixed Ref",
                description = "Mixed instances",
                notes = "notes",
                first,
                SampleTools(),
                second,
            )

            assertThat(reference.tools().map { it.definition.name })
                .containsExactly("first", "echo", "second")
        }

        @Test
        fun `prefixedTools prefixes each tool name once and leaves originals untouched`() {
            val tool = Tool.of("search", "Search") { Tool.Result.text("ok") }
            val reference = LlmReference.of(
                name = "Docs API",
                description = "docs",
                tools = listOf(tool),
            )

            val prefixed = LlmReference.prefixedTools(reference)
            assertThat(prefixed.map { it.definition.name }).containsExactly("docs_api_search")
            assertThat(tool.definition.name).isEqualTo("search")
        }

        @Test
        fun `prefixedTools returns an empty list when the reference exposes no tools`() {
            assertThat(LlmReference.prefixedTools(reference("Empty"))).isEmpty()
        }

        @Test
        fun `deprecated toolInstances bridge is still honored by default tools implementation`() {
            val tool = Tool.of("bridged", "Bridged") { Tool.Result.text("ok") }
            val bridged = object : LlmReference {
                override val name: String = "Bridge"
                override val description: String = "Bridge reference"
                override fun notes(): String = ""

                @Suppress("DEPRECATION")
                override fun toolInstances(): List<Any> = listOf(tool)
            }

            assertThat(bridged.tools().map { it.definition.name }).containsExactly("bridged")
        }
    }

    @Test
    fun `toolPrefix hot path benchmark`() {
        val reference = reference("My API Reference")

        // Warm up before measuring so the JIT has compiled the hot path.
        var checksum = 0
        repeat(50_000) { checksum += reference.toolPrefix().length }

        val iterations = 200_000
        val start = System.nanoTime()
        repeat(iterations) { checksum += reference.toolPrefix().length }
        val elapsed = System.nanoTime() - start

        assertThat(reference.toolPrefix()).isEqualTo("my_api_reference")
        assertThat(checksum).isPositive()
        println(
            "[PERF_BENCH] LlmReference.toolPrefix (precompiled pattern, zero recompilation): " +
                "iterations=$iterations total_ns=$elapsed per_call_picos_ns=${elapsed * 1000 / iterations}"
        )
    }
}
