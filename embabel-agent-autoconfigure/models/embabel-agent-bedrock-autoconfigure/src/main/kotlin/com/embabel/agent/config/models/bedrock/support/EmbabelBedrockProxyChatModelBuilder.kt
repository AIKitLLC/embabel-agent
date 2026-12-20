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
package com.embabel.agent.config.models.bedrock.support

import io.micrometer.observation.ObservationRegistry
import org.springframework.ai.bedrock.converse.BedrockChatOptions
import org.springframework.ai.bedrock.converse.BedrockProxyChatModel
import org.springframework.ai.chat.observation.ChatModelObservationConvention
import org.springframework.ai.model.tool.ToolCallingManager
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeAsyncClient
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import java.time.Duration

/**
 * Custom builder for BedrockProxyChatModel to avoid AWS configuration warning logs.
 * Inspired by org.springframework.ai.bedrock.converse.BedrockProxyChatModel.Builder.
 */
class EmbabelBedrockProxyChatModelBuilder internal constructor() {
    private var credentialsProvider: AwsCredentialsProvider? = null
    private var region: Region? = Region.US_EAST_1
    private var timeout: Duration? = Duration.ofMinutes(10)
    private var toolCallingManager: ToolCallingManager? = null
    private var defaultOptions = BedrockChatOptions.builder().build()
    private var observationRegistry = ObservationRegistry.NOOP
    private var customObservationConvention: ChatModelObservationConvention? = null
    private var bedrockRuntimeClient: BedrockRuntimeClient? = null
    private var bedrockRuntimeAsyncClient: BedrockRuntimeAsyncClient? = null
    private val defaultToolCallingManager: ToolCallingManager = ToolCallingManager.builder().build()

    fun toolCallingManager(toolCallingManager: ToolCallingManager?): EmbabelBedrockProxyChatModelBuilder {
        this.toolCallingManager = toolCallingManager
        return this
    }

    fun credentialsProvider(credentialsProvider: AwsCredentialsProvider): EmbabelBedrockProxyChatModelBuilder {
        this.credentialsProvider = credentialsProvider
        return this
    }

    fun region(region: Region): EmbabelBedrockProxyChatModelBuilder {
        this.region = region
        return this
    }

    fun timeout(timeout: Duration): EmbabelBedrockProxyChatModelBuilder {
        this.timeout = timeout
        return this
    }

    fun defaultOptions(defaultOptions: BedrockChatOptions): EmbabelBedrockProxyChatModelBuilder {
        this.defaultOptions = defaultOptions
        return this
    }

    fun observationRegistry(observationRegistry: ObservationRegistry): EmbabelBedrockProxyChatModelBuilder {
        this.observationRegistry = observationRegistry
        return this
    }

    fun customObservationConvention(observationConvention: ChatModelObservationConvention): EmbabelBedrockProxyChatModelBuilder {
        this.customObservationConvention = observationConvention
        return this
    }

    fun bedrockRuntimeClient(bedrockRuntimeClient: BedrockRuntimeClient?): EmbabelBedrockProxyChatModelBuilder {
        this.bedrockRuntimeClient = bedrockRuntimeClient
        return this
    }

    fun bedrockRuntimeAsyncClient(bedrockRuntimeAsyncClient: BedrockRuntimeAsyncClient?): EmbabelBedrockProxyChatModelBuilder {
        this.bedrockRuntimeAsyncClient = bedrockRuntimeAsyncClient
        return this
    }

    fun build(): BedrockProxyChatModel {
        if (this.bedrockRuntimeClient == null) {
            this.bedrockRuntimeClient = BedrockRuntimeClient.builder()
                .region(this.region)
                .httpClientBuilder(null)
                .credentialsProvider(this.credentialsProvider)
                .overrideConfiguration { c -> c.apiCallTimeout(this.timeout) }
                .build()
        }

        if (this.bedrockRuntimeAsyncClient == null) {
            this.bedrockRuntimeAsyncClient = BedrockRuntimeAsyncClient.builder()
                .region(this.region)
                .httpClientBuilder(
                    NettyNioAsyncHttpClient.builder()
                        .tcpKeepAlive(true)
                        .connectionAcquisitionTimeout(Duration.ofSeconds(30))
                        .maxConcurrency(200)
                )
                .credentialsProvider(this.credentialsProvider)
                .overrideConfiguration { c -> c.apiCallTimeout(this.timeout) }
                .build()
        }

        return BedrockProxyChatModel(
            bedrockRuntimeClient,
            bedrockRuntimeAsyncClient,
            defaultOptions,
            observationRegistry,
            toolCallingManager ?: defaultToolCallingManager
        ).apply {
            if (customObservationConvention != null) {
                setObservationConvention(customObservationConvention)
            }
        }
    }
}
