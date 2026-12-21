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
package com.embabel.agent.config.models.byok.placeholder
import com.embabel.agent.spi.PlaceholderEmbeddingService
import com.embabel.common.ai.model.EmbeddingService
import com.embabel.common.ai.model.PricingModel

/**
 * The placeholder as an [EmbeddingService], carrying the [PlaceholderEmbeddingService]
 * marker. Every member fails, dimensions included: a dimension is a schema commitment
 * and a placeholder that answered with a number would build the wrong vector index.
 * Messages and the exception factory are supplied by the parent package, keeping this
 * subpackage free of any dependency back on it.
 */
internal class SetupRequiredEmbeddingService(
    private val serviceName: String,
    private val serviceProvider: String,
    private val defaultMessage: String,
    private val unchosenMessageFor: (List<String>) -> String,
    private val exceptionFactory: (String) -> RuntimeException,
    private val availableRealServices: () -> List<String> = { emptyList() },
) : EmbeddingService, PlaceholderEmbeddingService {

    override val name: String = serviceName

    override val provider: String = serviceProvider

    override val pricingModel: PricingModel? = null

    private fun failure(): RuntimeException {
        val available = availableRealServices()
        return exceptionFactory(
            if (available.isEmpty()) defaultMessage else unchosenMessageFor(available),
        )
    }

    override fun embed(text: String): FloatArray = throw failure()

    override fun embed(texts: List<String>): List<FloatArray> = throw failure()

    override val dimensions: Int
        get() = throw failure()

    override val awaitingProviderKey: Boolean = true

    override fun toString(): String = "SetupRequiredEmbeddingService(name=$name)"
}
