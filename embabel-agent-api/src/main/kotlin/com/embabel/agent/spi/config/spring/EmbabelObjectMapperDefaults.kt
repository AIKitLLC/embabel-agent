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
package com.embabel.agent.spi.config.spring

import com.embabel.common.util.EmbabelObjectMapperHolder

/**
 * Shared access to the canonical default [EmbabelObjectMapperHolder].
 *
 * Deliberately kept outside the Spring configuration class so that bean resolution is a
 * plain property read and never performs Jackson mapper configuration work on a bean
 * creation/hot path. The holder wraps a single thread-safe mapper, so sharing it is safe.
 */
internal object EmbabelObjectMapperDefaults {

    val holder: EmbabelObjectMapperHolder = EmbabelObjectMapperHolder.createDefault()

}
