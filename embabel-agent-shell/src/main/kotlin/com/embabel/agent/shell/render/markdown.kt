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
package com.embabel.agent.shell.render

// Thanks to Guillaume Laforge: https://glaforge.dev/posts/2025/02/27/pretty-print-markdown-on-the-console/
// Patterns are compiled once and reused: markdownToConsole runs on every
// rendered message, so recompiling them per call was pure hot-path overhead.
private val BOLD = Regex("\\*\\*(.*?)\\*\\*")
private val ITALIC = Regex("\\*(.*?)\\*")
private val UNDERLINE = Regex("__(.*?)__")
private val STRIKETHROUGH = Regex("~~(.*?)~~")
private val BLOCKQUOTE = Regex("(> ?.*)")
private val LIST_ITEM = Regex("([\\d]+\\.|-|\\*) (.*)")
private val BLOCK_CODE = Regex("(?s)```(\\w+)?\\n(.*?)\\n```")
private val INLINE_CODE = Regex("`(.*?)`")
private val HEADER = Regex("(#{1,6}) (.*?)\\n")
private val HEADER_SETEXT_EQUALS = Regex("(.*?\\n={2,}\\n)")
private val HEADER_SETEXT_DASHES = Regex("(.*?\\n-{2,}\\n)")
private val IMAGE = Regex("!\\[(.*?)]\\((.*?)\\)")
private val LINK = Regex("!?\\[(.*?)]\\((.*?)\\)")

fun markdownToConsole(md: String): String {
    return md
        // Bold
        .replace(BOLD, "\u001B[1m$1\u001B[0m")
        // Italic
        .replace(ITALIC, "\u001B[3m$1\u001B[0m")
        // Underline
        .replace(UNDERLINE, "\u001B[4m$1\u001B[0m")
        // Strikethrough
        .replace(STRIKETHROUGH, "\u001B[9m$1\u001B[0m")
        // Blockquote
        .replace(
            BLOCKQUOTE,
            "\u001B[3m\u001B[34m\u001B[1m$1\u001B[22m\u001B[0m"
        )
        // Lists (bold magenta number and bullet)
        .replace(
            LIST_ITEM,
            "\u001B[35m\u001B[1m$1\u001B[22m\u001B[0m $2"
        )
        // Block code (black on gray)
        .replace(
            BLOCK_CODE,
            "\u001B[3m\u001B[1m$1\u001B[22m\u001B[0m\n\u001B[57;107m$2\u001B[0m\n"
        )
        // Inline code (black on gray)
        .replace(INLINE_CODE, "\u001B[57;107m$1\u001B[0m")
        // Headers (cyan bold)
        .replace(
            HEADER,
            "\u001B[36m\u001B[1m$1 $2\u001B[22m\u001B[0m\n"
        )
        // Headers with a single line of text followed by 2 or more equal signs
        .replace(
            HEADER_SETEXT_EQUALS,
            "\u001B[36m\u001B[1m$1\u001B[22m\u001B[0m\n"
        )
        // Headers with a single line of text followed by 2 or more dashes
        .replace(
            HEADER_SETEXT_DASHES,
            "\u001B[36m\u001B[1m$1\u001B[22m\u001B[0m\n"
        )
        // Images (blue underlined)
        .replace(
            IMAGE,
            "\u001B[34m$1\u001B[0m (\u001B[34m\u001B[4m$2\u001B[0m)"
        )
        // Links (blue underlined)
        .replace(
            LINK,
            "\u001B[34m$1\u001B[0m (\u001B[34m\u001B[4m$2\u001B[0m)"
        )
}
