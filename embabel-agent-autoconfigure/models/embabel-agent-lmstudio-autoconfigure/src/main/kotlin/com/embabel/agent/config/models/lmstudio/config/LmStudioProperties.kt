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
package com.embabel.agent.config.models.lmstudio.config

import com.embabel.agent.openai.OpenAiCompatibleClientProperties
import com.embabel.agent.spi.common.RetryProperties
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "embabel.agent.platform.models.lmstudio")
class LmStudioProperties : OpenAiCompatibleClientProperties(), RetryProperties {

    var baseUrl: String = DEFAULT_BASE_URL

    var apiVersion: String = "v1"

    var apiKey: String? = null

    override var maxAttempts: Int = 10

    override var backoffMillis: Long = 5000L

    override var backoffMultiplier: Double = 5.0

    override var backoffMaxInterval: Long = 180000L

    override val propertyPrefix: String = PREFIX

    companion object {
        const val PREFIX = "embabel.agent.platform.models.lmstudio"
        const val DEFAULT_HOST = "localhost"
        const val DEFAULT_PORT = 1234
        const val DEFAULT_BASE_URL = "http://$DEFAULT_HOST:$DEFAULT_PORT"
    }
}
