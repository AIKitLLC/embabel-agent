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
package com.embabel.common.ai.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Tests portable [PromptCacheConfig] extension ergonomics and role merging on [LlmOptions]. */
class PromptCacheConfigTest {

    @Nested
    inner class PortableExtensionBuilders {

        @Test
        fun `default LlmOptions has no portable prompt cache config`() {
            val options = LlmOptions()
            assertNull(options.isPromptCachingEnabled())
            assertNull(options.getPromptCacheKey())
            assertNull(options.getPromptCacheRetention())
            assertNull(options.getPromptCache())
        }

        @Test
        fun `withPromptCaching enables and disables caching without mutating original`() {
            val base = LlmOptions()
            val enabled = base.withPromptCaching()
            val disabled = enabled.withPromptCaching(false)

            assertNull(base.getPromptCache())
            assertEquals(PromptCacheConfig(enabled = true), enabled.getPromptCache())
            assertEquals(PromptCacheConfig(enabled = false), disabled.getPromptCache())
            assertFalse(disabled.getPromptCache()!!.enabled)
        }

        @Test
        fun `withPromptCacheKey and withPromptCacheRetention compose cleanly`() {
            val options = LlmOptions()
                .withPromptCacheKey("agent-prefix-v1")
                .withPromptCacheRetention(PromptCacheRetention.EXTENDED)

            assertEquals("agent-prefix-v1", options.getPromptCacheKey())
            assertEquals(PromptCacheRetention.EXTENDED, options.getPromptCacheRetention())
            assertEquals(
                PromptCacheConfig(
                    enabled = true,
                    key = "agent-prefix-v1",
                    retention = PromptCacheRetention.EXTENDED,
                ),
                options.getPromptCache(),
            )
        }

        @Test
        fun `blank prompt cache key is rejected`() {
            assertThrows(IllegalArgumentException::class.java) {
                LlmOptions().withPromptCacheKey("   ")
            }
        }

        @Test
        fun `withPromptCache applies all fields`() {
            val options = LlmOptions().withPromptCache(
                PromptCacheConfig(
                    enabled = true,
                    key = "repo-review",
                    retention = PromptCacheRetention.IN_MEMORY,
                ),
            )
            assertEquals(
                PromptCacheConfig(
                    enabled = true,
                    key = "repo-review",
                    retention = PromptCacheRetention.IN_MEMORY,
                ),
                options.getPromptCache(),
            )
        }
    }

    @Nested
    inner class RoleDefaultMerging {

        @Test
        fun `withDefaultsFrom merges independent key and retention extensions`() {
            val roleDefaults = LlmOptions.withModel("test-model")
                .withPromptCacheKey("role-key")
                .withPromptCaching(true)
            val caller = LlmOptions()
                .withPromptCacheRetention(PromptCacheRetention.EXTENDED)

            val merged = caller.withDefaultsFrom(roleDefaults)
            assertEquals("role-key", merged.getPromptCacheKey())
            assertEquals(PromptCacheRetention.EXTENDED, merged.getPromptCacheRetention())
            assertTrue(merged.getPromptCache()!!.enabled)
        }

        @Test
        fun `caller disabling prompt caching overrides role default`() {
            val roleDefaults = LlmOptions.withModel("test-model")
                .withPromptCaching(true)
                .withPromptCacheKey("role-key")
            val caller = LlmOptions().withPromptCaching(false)

            val merged = caller.withDefaultsFrom(roleDefaults)
            assertFalse(merged.getPromptCache()!!.enabled)
        }
    }
}
