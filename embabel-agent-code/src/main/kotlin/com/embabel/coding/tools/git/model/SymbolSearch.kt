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
package com.embabel.coding.tools.git.model
import com.embabel.agent.api.common.Asyncer
import com.embabel.agent.tools.file.PatternSearch
import java.util.concurrent.ConcurrentHashMap

/**
 * Extends PatternSearch to provide specific methods for searching for symbols in code.
 */
interface SymbolSearch : PatternSearch {

    fun classPattern(className: String): Regex {
        if (CLASS_PATTERN_CACHE.size >= CLASS_PATTERN_CACHE_MAX_ENTRIES) {
            CLASS_PATTERN_CACHE.clear()
        }
        return CLASS_PATTERN_CACHE[className]
            ?: COMPILE_CLASS_PATTERN(className).also { CLASS_PATTERN_CACHE[className] = it }
    }

    fun findClassInProject(
        className: String,
        globPattern: String = "**/*.{kt,java}",
        asyncer: Asyncer? = null,
    ): List<PatternSearch.PatternMatch> {
        return findPatternInProject(
            pattern = classPattern(className),
            globPattern = globPattern,
            asyncer = asyncer,
        )
    }

    companion object {
        private const val CLASS_PATTERN_CACHE_MAX_ENTRIES = 256

        /**
         * Memoizes the compiled class pattern per class name so repeated
         * searches for the same class don't recompile the pattern.
         */
        private val CLASS_PATTERN_CACHE = ConcurrentHashMap<String, Regex>()

        private val COMPILE_CLASS_PATTERN: (String) -> Regex = { className ->
            Regex(
                "(^|\\s)(class|interface|object|enum\\s+class|data\\s+class|sealed\\s+class|abstract\\s+class)\\s+" +
                        className +  // The exact class name
                        "\\b" +         // Word boundary to ensure it doesn't match partial names
                        "([<(]|\\s|$)"  // Followed by generic parameters, constructor params, whitespace or line end
            )
        }
    }
}
