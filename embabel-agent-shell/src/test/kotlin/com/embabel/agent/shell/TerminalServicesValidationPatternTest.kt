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
package com.embabel.agent.shell

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies the cached validation pattern lookup used by [TerminalServices] form prompts:
 * each distinct pattern source string is compiled once and matched against the whole input.
 */
class TerminalServicesValidationPatternTest {

    @Test
    fun `compiled validation pattern is cached and reused for identical source strings`() {
        val first = TerminalServices.compiledValidationPattern("[A-Z]{3}-[0-9]{3}")
        val second = TerminalServices.compiledValidationPattern("[A-Z]{3}-[0-9]{3}")
        assertSame(first, second)
    }

    @Test
    fun `distinct source strings yield distinct cached patterns`() {
        val letters = TerminalServices.compiledValidationPattern("[A-Z]{3}-[0-9]{3}")
        val digits = TerminalServices.compiledValidationPattern("[0-9]{5}")
        assertNotSame(letters, digits)
        assertSame(digits, TerminalServices.compiledValidationPattern("[0-9]{5}"))
    }

    @Test
    fun `cached validation pattern matches the whole input`() {
        val pattern = TerminalServices.compiledValidationPattern("[A-Z]{3}-[0-9]{3}")
        assertTrue(pattern.matcher("ABC-123").matches())
        assertFalse(pattern.matcher("ABC-1234").matches())
        assertFalse(pattern.matcher("xABC-123").matches())
        assertFalse(pattern.matcher("abc-123").matches())
        assertFalse(pattern.matcher("").matches())
    }
}
