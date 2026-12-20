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
package com.embabel.agent.config.models.docker.config

import com.embabel.agent.openai.OpenAiCompatibleClientProperties
import com.embabel.agent.spi.common.RetryProperties
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "embabel.agent.platform.models.docker")
class DockerRetryProperties : OpenAiCompatibleClientProperties(), RetryProperties {

    /**
     *  Maximum number of attempts.
     */
    override var maxAttempts: Int = 10

    /**
     * Initial backoff interval (in milliseconds).
     */
    override var backoffMillis: Long = 5000L

    /**
     * Backoff interval multiplier.
     */
    override var backoffMultiplier: Double = 5.0

    /**
     * Maximum backoff interval (in milliseconds).
     */
    override var backoffMaxInterval: Long = 180000L

    override val propertyPrefix: String = PREFIX
    companion object {
        const val PREFIX = "embabel.agent.platform.models.docker"
    }
}

@ConfigurationProperties(prefix = "embabel.agent.models.docker")
class DockerConnectionProperties {
    /**
     * Base URL for Docker model endpoint
     */
    var baseUrl: String = "http://localhost:12434/engines"

    /**
     * API version segment appended to [baseUrl] when it doesn't already end in one
     */
    var apiVersion: String = "v1"
}
