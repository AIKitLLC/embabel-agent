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
package com.embabel.agent.config.models.openai.responses.request

import org.springframework.ai.openai.OpenAiChatOptions

/** Options specific to models served through OpenAI's Responses API. */
object OpenAiResponsesOptions {
    /** Key used in [OpenAiChatOptions.extraBody] to continue a stored conversation. */
    const val PREVIOUS_RESPONSE_ID = "previous_response_id"

    /** Boolean key in [OpenAiChatOptions.extraBody] controlling response storage. */
    const val STORE = "store"

    /** String key in [OpenAiChatOptions.extraBody] controlling `prompt_cache_retention` (`in_memory` or `24h`). */
    const val PROMPT_CACHE_RETENTION = "prompt_cache_retention"
}
