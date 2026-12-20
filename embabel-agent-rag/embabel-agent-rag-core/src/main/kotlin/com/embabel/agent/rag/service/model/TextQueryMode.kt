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
package com.embabel.agent.rag.service.model

/**
 * How an implementation interprets the query string handed to text search.
 *
 * The two are mutually exclusive by design: a surface that escapes *some* of its input is
 * predictable to nobody, human or model. An implementation declares what it can serve via
 * supportedQueryModes, and which it is serving via queryMode.
 */
enum class TextQueryMode {

    /**
     * The query is **literal text**. The implementation escapes it, so no character can be mistaken
     * for an operator and no input can fail to parse — a pasted URL, file path or code fragment is
     * searched for rather than interpreted.
     *
     * The caller cannot express required terms, exclusions or phrases, so any precision beyond
     * ranking has to come from the implementation. What that means varies: an engine-backed store
     * may escape the text and then ENHANCE it — requiring identifier-shaped tokens on the caller's
     * behalf — while a substring-matching store simply matches. Both are honest [LITERAL]; the mode
     * describes how the caller's text is read, not how hard the implementation works afterwards.
     *
     * Prefer this for callers that cannot reliably compose an expression, notably small models, for
     * which a malformed expression is a likelier outcome than a useful one.
     */
    LITERAL,

    /**
     * The query is a **Lucene expression** the caller composes, passed through unaltered. The caller
     * owns precision, and owns escaping: an unbalanced `/` or a bare `:` is a parse failure, not a
     * search for those characters.
     */
    LUCENE_EXPRESSION,
}
