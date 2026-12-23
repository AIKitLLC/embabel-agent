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
package com.embabel.agent.config.models.lmstudio.discovery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LmStudioDiscoveryTest {

    @Test
    fun `model name normalization replaces separators and lowercases`() {
        assertEquals("qwen-qwen2_5-7b", normalizeLmStudioModelName("Qwen/Qwen2_5:7B"))
        assertEquals("my-model", normalizeLmStudioModelName("my\\model"))
        assertEquals("", normalizeLmStudioModelName(""))
        assertEquals("plain", normalizeLmStudioModelName("plain"))
    }

    @Test
    fun `models discovery url strips api suffixes and appends native path`() {
        val expected = "http://localhost:1234/api/v1/models"
        assertEquals(expected, LmStudioUrls.modelsDiscoveryUrl("http://localhost:1234"))
        assertEquals(expected, LmStudioUrls.modelsDiscoveryUrl("http://localhost:1234/"))
        assertEquals(expected, LmStudioUrls.modelsDiscoveryUrl("http://localhost:1234/api"))
        assertEquals(expected, LmStudioUrls.modelsDiscoveryUrl("http://localhost:1234/api/v0"))
        assertEquals(expected, LmStudioUrls.modelsDiscoveryUrl("http://localhost:1234/v1/"))
    }

    @Test
    fun `chat base url ignores native api suffix`() {
        val root = LmStudioUrls.chatBaseUrl("http://localhost:1234", "v1")
        assertEquals(root, LmStudioUrls.chatBaseUrl("http://localhost:1234/", "v1"))
        assertEquals(root, LmStudioUrls.chatBaseUrl("http://localhost:1234/api", "v1"))
        assertEquals(root, LmStudioUrls.chatBaseUrl("http://localhost:1234/api/v0", "v1"))
    }
}
